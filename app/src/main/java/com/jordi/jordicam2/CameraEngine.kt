package com.jordi.jordicam2

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.hardware.camera2.params.StreamConfigurationMap
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.roundToInt

enum class CamMode { VIDEO, PHOTO }
enum class FlashMode { OFF, AUTO, ON }

/** Pilihan resolusi video. mbps = bitrate dasar di 30 fps (dikali 1.5 untuk 60 fps). */
enum class Res(val label: String, val w: Int, val h: Int, val mbps: Int) {
    FHD("1080p", 1920, 1080, 16),
    QHD("2K", 2560, 1440, 28),
    UHD("4K", 3840, 2160, 50)
}

private const val LIVE_PRE_US = 2_000_000L   // 2 detik sebelum jepret
private const val LIVE_POST_MS = 2000L        // 2 detik sesudah jepret

/** Satu jepretan Live Photo yang menunggu foto + klip videonya selesai. */
private class LiveJob {
    var jpeg: ByteArray? = null
    var video: File? = null
    var tsUs = 0L
    var videoDone = false
    var finished = false
    var depth: DepthParams? = null
}

/**
 * Mesin kamera berbasis Camera2 + MediaRecorder.
 * Camera2 dipakai (bukan CameraX) supaya resolusi 2K dan fps 60 bisa dipilih bebas,
 * dan hanya ditampilkan kalau perangkat benar-benar mendukungnya.
 */
class CameraEngine(private val context: Context) {

    private val tag = "CameraEngine"
    private val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val thread = HandlerThread("camera").apply { start() }
    private val handler = Handler(thread.looper)
    private val executor = Executor { handler.post(it) }
    private val io = Executors.newSingleThreadExecutor()

    // ---------- State untuk UI (baca saja dari UI) ----------
    var mode by mutableStateOf(CamMode.PHOTO)
    var front by mutableStateOf(false)
    var flash by mutableStateOf(FlashMode.OFF)
    var hasFlash by mutableStateOf(false)
    var res by mutableStateOf(Res.FHD)
    var fps by mutableStateOf(30)
    var caps by mutableStateOf<Set<Pair<Res, Int>>>(emptySet())
    var zoom by mutableStateOf(1f)
    var zoomMin by mutableStateOf(1f)
    var zoomMax by mutableStateOf(1f)
    var recording by mutableStateOf(false)
    var recStartMs by mutableStateOf(0L)
    var thumb by mutableStateOf<Bitmap?>(null)
    var previewW by mutableStateOf(4)
    var previewH by mutableStateOf(3)
    var lastUri: Uri? = null
    var lastMime: String = "image/jpeg"

    // pengaturan foto (nilai default = tidak kuning di UI)
    var live by mutableStateOf(false)
    var timer by mutableStateOf(0)
    var aspect169 by mutableStateOf(false)
    var ev by mutableStateOf(0)
    var evMin by mutableStateOf(0)
    var evMax by mutableStateOf(0)
    var evStep by mutableStateOf(0f)
    var effects by mutableStateOf(listOf(CaptureRequest.CONTROL_EFFECT_MODE_OFF))
    var styleIdx by mutableStateOf(0)
    var night by mutableStateOf(false)
    var nightOk by mutableStateOf(false)
    var heic by mutableStateOf(false)
    var heicOk by mutableStateOf(false)
    var canFocus by mutableStateOf(false)
    var debugOn by mutableStateOf(false)
    var debugInfo by mutableStateOf("")

    // blur latar (portrait)
    var depth by mutableStateOf(false)
    var depthBlur by mutableStateOf(0.7f)
    var depthArea by mutableStateOf(0.5f)
    var subjectU by mutableStateOf(0.5f)
    var subjectV by mutableStateOf(0.45f)
    @Volatile private var manualSubjectMs = 0L

    // ---------- Internal ----------
    private var texture: SurfaceTexture? = null
    private var resumed = false
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var chars: CameraCharacteristics? = null
    private var previewSurface: Surface? = null
    private var imageReader: ImageReader? = null
    private var imageFmt = ImageFormat.JPEG
    private var recorder: MediaRecorder? = null
    private var tempFile: File? = null
    private var sensorOrientation = 90
    private var aeRanges: Array<Range<Int>> = emptyArray()
    private var gen = 0
    private var liveRec: LiveRecorder? = null
    @Volatile private var liveBusy = false
    private val jobs = ArrayList<LiveJob>()
    private val repeatFlag = AtomicBoolean(false)
    private var cameraId = ""
    private var focusRegion: MeteringRectangle? = null
    private var focusToken = 0
    private var lastDebugMs = 0L
    @Volatile private var lastAeState = -1
    @Volatile private var torchOn = false

    /** Hanya dipakai untuk info debug (tekan lama di preview). */
    private val repeatCb = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
            result.get(CaptureResult.CONTROL_AE_STATE)?.let { lastAeState = it }
            if (depth && mode == CamMode.PHOTO) trackFace(result)
            if (!debugOn) return
            val now = SystemClock.elapsedRealtime()
            if (now - lastDebugMs < 400) return
            lastDebugMs = now
            val iso = result.get(CaptureResult.SENSOR_SENSITIVITY)
            val exp = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
            val ae = result.get(CaptureResult.CONTROL_AE_STATE)
            val af = result.get(CaptureResult.CONTROL_AF_STATE)
            val fr = result.get(CaptureResult.CONTROL_AE_TARGET_FPS_RANGE)
            val shutter = if (exp != null && exp > 0) "1/${(1e9 / exp).roundToInt()}" else "?"
            debugInfo = "cam $cameraId  ISO $iso  $shutter  AE=$ae AF=$af  fps=$fr"
        }
    }

    // ================= API publik =================

    fun setTexture(st: SurfaceTexture?) {
        texture = st
        handler.post { if (st != null) openCamera() else closeCamera() }
    }

    fun resume() { resumed = true; handler.post { openCamera() } }
    fun pause() { resumed = false; handler.post { closeCamera() } }
    fun release() { handler.post { closeCamera(); thread.quitSafely() }; io.shutdown() }

    /** Banyak perubahan (zoom geser, dll.) digabung jadi satu update supaya tetap mulus. */
    private fun requestRepeat() {
        if (repeatFlag.compareAndSet(false, true)) {
            handler.post { repeatFlag.set(false); startRepeating() }
        }
    }

    private fun restartPhotoSession() = handler.post { if (mode == CamMode.PHOTO) startSession() }

    fun changeMode(m: CamMode) {
        if (recording || m == mode) return
        mode = m
        if (m == CamMode.VIDEO && flash == FlashMode.AUTO) flash = FlashMode.OFF
        handler.post { startSession() }
    }

    fun flip() {
        if (recording) return
        front = !front
        zoom = 1f
        handler.post { closeCamera(); openCamera() }
    }

    fun cycleFlash() {
        if (!hasFlash) return
        flash = if (mode == CamMode.VIDEO) {
            if (flash == FlashMode.ON) FlashMode.OFF else FlashMode.ON
        } else when (flash) {
            FlashMode.OFF -> FlashMode.AUTO
            FlashMode.AUTO -> FlashMode.ON
            FlashMode.ON -> FlashMode.OFF
        }
        requestRepeat()
    }

    fun changeZoom(z: Float) {
        zoom = z.coerceIn(zoomMin, zoomMax)
        requestRepeat()
    }

    fun changeRes(r: Res) {
        if (recording || caps.none { it.first == r }) return
        res = r
        if ((r to fps) !in caps) fps = 30
        handler.post { if (mode == CamMode.VIDEO) startSession() }
    }

    fun changeFps(f: Int) {
        if (recording || (res to f) !in caps) return
        fps = f
        handler.post { if (mode == CamMode.VIDEO) startSession() }
    }

    fun toggleLive() {
        live = !live
        if (live) heic = false
        restartPhotoSession()
    }

    fun toggleAspect() { aspect169 = !aspect169; restartPhotoSession() }

    fun toggleFormat() {
        if (!heicOk) return
        heic = !heic
        if (heic) live = false
        restartPhotoSession()
    }

    fun cycleTimer() { timer = when (timer) { 0 -> 3; 3 -> 10; else -> 0 } }

    fun changeEv(i: Int) { ev = i.coerceIn(evMin, evMax); requestRepeat() }

    fun cycleStyle() {
        if (effects.size < 2) return
        styleIdx = (styleIdx + 1) % effects.size
        requestRepeat()
    }

    fun toggleNight() {
        if (!nightOk) return
        night = !night
        requestRepeat()
    }

    /**
     * Fokus + exposure di titik yang disentuh. (u, v) = posisi 0..1 pada gambar yang terlihat (tegak).
     */
    fun focusAt(u: Float, v: Float) {
        handler.post {
            val c = chars ?: return@post
            val dev = device ?: return@post
            val s = session ?: return@post
            val ps = previewSurface ?: return@post
            val arr = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return@post
            // gambar tegak -> koordinat sensor (0..1), menurut orientasi sensor
            val xn: Float
            val yn: Float
            when (sensorOrientation) {
                90 -> { xn = v; yn = 1f - u }
                270 -> { xn = 1f - v; yn = u }
                180 -> { xn = 1f - u; yn = 1f - v }
                else -> { xn = u; yn = v }
            }
            // area yang terlihat setelah zoom = potongan tengah dari sensor
            val cw = arr.width() / zoom
            val ch = arr.height() / zoom
            val left = arr.left + (arr.width() - cw) / 2f
            val top = arr.top + (arr.height() - ch) / 2f
            val cx = (left + xn * cw).toInt()
            val cy = (top + yn * ch).toInt()
            val half = minOf(arr.width(), arr.height()) / 10
            val r = Rect(
                (cx - half).coerceAtLeast(arr.left), (cy - half).coerceAtLeast(arr.top),
                (cx + half).coerceAtMost(arr.right - 1), (cy + half).coerceAtMost(arr.bottom - 1)
            )
            focusRegion = MeteringRectangle(r, MeteringRectangle.METERING_WEIGHT_MAX - 1)
            val token = ++focusToken
            try {
                val video = mode == CamMode.VIDEO
                val b = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                b.addTarget(ps)
                applyCommon(b, video)
                b.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
                s.capture(b.build(), null, handler)
                startRepeating()
                // setelah fokus terkunci sebentar, kembali ke auto fokus kontinu
                handler.postDelayed({
                    if (focusToken == token) {
                        try {
                            val cb = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                            cb.addTarget(ps)
                            applyCommon(cb, mode == CamMode.VIDEO)
                            cb.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_CANCEL)
                            session?.capture(cb.build(), null, handler)
                        } catch (_: Exception) {}
                    }
                }, 2000)
                // area fokus dilepas otomatis setelah 6 detik
                handler.postDelayed({
                    if (focusToken == token) { focusRegion = null; requestRepeat() }
                }, 6000)
            } catch (e: Exception) {
                Log.e(tag, "focusAt", e)
            }
        }
    }

    /** Pilih subjek yang tetap tajam (sentuhan pengguna menang atas deteksi wajah selama 5 detik). */
    fun setSubject(u: Float, v: Float) {
        subjectU = u
        subjectV = v
        manualSubjectMs = SystemClock.elapsedRealtime()
    }

    /** Subjek otomatis: ikuti wajah terbesar yang terdeteksi. */
    private fun trackFace(result: TotalCaptureResult) {
        val faces = result.get(CaptureResult.STATISTICS_FACES) ?: return
        if (faces.isEmpty()) return
        if (SystemClock.elapsedRealtime() - manualSubjectMs < 5000) return
        val arr = chars?.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return
        val f = faces.maxByOrNull { it.bounds.width() * it.bounds.height() } ?: return
        val cw = arr.width() / zoom
        val ch = arr.height() / zoom
        val left = arr.left + (arr.width() - cw) / 2f
        val top = arr.top + (arr.height() - ch) / 2f
        val xn = ((f.bounds.centerX() - left) / cw).coerceIn(0f, 1f)
        val yn = ((f.bounds.centerY() - top) / ch).coerceIn(0f, 1f)
        val tu: Float
        val tv: Float
        when (sensorOrientation) {
            90 -> { tu = 1f - yn; tv = xn }
            270 -> { tu = yn; tv = 1f - xn }
            180 -> { tu = 1f - xn; tv = 1f - yn }
            else -> { tu = xn; tv = yn }
        }
        subjectU += (tu - subjectU) * 0.35f
        subjectV += (tv - subjectV) * 0.35f
    }

    private fun depthParams(): DepthParams? =
        if (depth && mode == CamMode.PHOTO && imageFmt == ImageFormat.JPEG)
            DepthParams(subjectU, subjectV, depthBlur, depthArea, sensorOrientation)
        else null

    private fun processDepth(bytes: ByteArray, p: DepthParams?): ByteArray {
        if (p == null) return bytes
        return try {
            Bokeh.apply(bytes, p) ?: bytes
        } catch (e: Throwable) {
            Log.e(tag, "bokeh", e)
            bytes
        }
    }

    fun toggleRecord() = handler.post { if (recording) stopRecording(true) else startRecording() }

    private fun nowUs() = SystemClock.elapsedRealtimeNanos() / 1000

    fun takePhoto() = handler.post {
        if (device == null || session == null || imageReader == null) return@post
        val rec = liveRec
        if (rec != null && liveBusy) return@post
        // Live Photo + flash: senter dinyalakan selama perekaman klip supaya video ikut terang
        val torch = rec != null && hasFlash &&
            (flash == FlashMode.ON || (flash == FlashMode.AUTO && lastAeState == CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED))
        if (rec != null) liveBusy = true
        if (torch) {
            torchOn = true
            startRepeating()
            handler.postDelayed({ doStill(rec, true) }, 450) // beri waktu exposure menyesuaikan
        } else {
            doStill(rec, false)
        }
    }

    private fun doStill(rec: LiveRecorder?, torch: Boolean) {
        val dev = device
        val s = session
        val ir = imageReader
        if (dev == null || s == null || ir == null) {
            liveBusy = false
            if (torchOn) { torchOn = false; startRepeating() }
            return
        }
        try {
            val b = dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
            b.addTarget(ir.surface)
            applyCommon(b, false, still = true)
            if (!torch) {
                when (flash) {
                    FlashMode.ON -> b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH)
                    FlashMode.AUTO -> b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH)
                    FlashMode.OFF -> b.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
                }
            }
            b.set(CaptureRequest.JPEG_ORIENTATION, sensorOrientation) // layar dikunci portrait
            b.set(CaptureRequest.JPEG_QUALITY, 95.toByte())

            if (rec != null) {
                val job = LiveJob().also { it.depth = depthParams() }
                val shutterUs = nowUs()
                synchronized(jobs) { jobs.add(job) }
                s.capture(b.build(), null, handler)
                handler.postDelayed({ finishLive(rec, job, shutterUs) }, LIVE_POST_MS + 250)
                // senter mati 1 detik setelah jepret, jadi kedip flash (nyala lalu mati) ikut terekam di klip
                if (torch) handler.postDelayed({ if (torchOn) { torchOn = false; startRepeating() } }, 1000)
            } else {
                s.capture(b.build(), null, handler)
            }
        } catch (e: Exception) {
            liveBusy = false
            if (torchOn) { torchOn = false; startRepeating() }
            Log.e(tag, "takePhoto", e)
        }
    }

    // ================= Buka / tutup kamera =================

    @SuppressLint("MissingPermission")
    private fun openCamera() {
        if (!resumed || device != null || texture == null) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        val wanted = if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        val id = manager.cameraIdList.firstOrNull {
            manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == wanted
        } ?: return
        val c = manager.getCameraCharacteristics(id)
        chars = c
        sensorOrientation = c.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        cameraId = id
        focusRegion = null
        canFocus = (c.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0) > 0 ||
            (c.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0) > 0
        hasFlash = c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        if (!hasFlash) flash = FlashMode.OFF
        val zr = c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
        zoomMin = zr?.lower ?: 1f
        zoomMax = minOf(zr?.upper ?: 1f, 10f)
        zoom = zoom.coerceIn(zoomMin, zoomMax)
        aeRanges = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) ?: emptyArray()

        // kemampuan pengaturan foto
        val evr = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
        evMin = evr?.lower ?: 0
        evMax = evr?.upper ?: 0
        evStep = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0f
        ev = ev.coerceIn(evMin, evMax)
        val avail = c.get(CameraCharacteristics.CONTROL_AVAILABLE_EFFECTS) ?: IntArray(0)
        effects = listOf(CaptureRequest.CONTROL_EFFECT_MODE_OFF) +
            listOf(CaptureRequest.CONTROL_EFFECT_MODE_MONO, CaptureRequest.CONTROL_EFFECT_MODE_SEPIA)
                .filter { it in avail }
        styleIdx = styleIdx.coerceIn(0, effects.size - 1)
        nightOk = c.get(CameraCharacteristics.CONTROL_AVAILABLE_SCENE_MODES)
            ?.contains(CaptureRequest.CONTROL_SCENE_MODE_NIGHT) == true
        if (!nightOk) night = false
        val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        heicOk = map?.getOutputSizes(ImageFormat.HEIC)?.isNotEmpty() == true
        if (!heicOk) heic = false
        computeCaps(c)

        try {
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    if (!resumed) { d.close(); return }
                    device = d
                    startSession()
                }
                override fun onDisconnected(d: CameraDevice) { d.close(); device = null }
                override fun onError(d: CameraDevice, error: Int) {
                    Log.e(tag, "camera error $error"); d.close(); device = null
                }
            }, handler)
        } catch (e: Exception) {
            Log.e(tag, "openCamera", e)
        }
    }

    private fun closeCamera() {
        torchOn = false
        if (recording) stopRecording(false)
        closeSession()
        releaseRecorder()
        tempFile?.delete(); tempFile = null
        device?.close(); device = null
    }

    private fun closeSession() {
        gen++
        try { session?.close() } catch (_: Exception) {}
        session = null
        liveRec?.stop(); liveRec = null
        previewSurface?.release(); previewSurface = null
        imageReader?.close(); imageReader = null
    }

    // ================= Kemampuan perangkat =================

    private fun computeCaps(c: CameraCharacteristics) {
        val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return
        val sizes = map.getOutputSizes(MediaRecorder::class.java) ?: return
        val out = mutableSetOf<Pair<Res, Int>>()
        for (r in Res.values()) {
            val size = sizes.firstOrNull { it.width == r.w && it.height == r.h } ?: continue
            for (f in listOf(30, 60)) {
                if (fpsRange(f) == null) continue
                val minDur = map.getOutputMinFrameDuration(MediaRecorder::class.java, size)
                if (minDur > 0 && minDur > 1_000_000_000L / f * 102 / 100) continue
                if (pickCodec(r, f) == null) continue
                out += (r to f)
            }
        }
        caps = out
        if (out.isNotEmpty() && (res to fps) !in out) {
            val fallback = if ((Res.FHD to 30) in out) (Res.FHD to 30) else out.first()
            res = fallback.first; fps = fallback.second
        }
    }

    private fun fpsRange(f: Int): Range<Int>? =
        aeRanges.firstOrNull { it.lower == f && it.upper == f }
            ?: aeRanges.filter { it.upper == f }.minByOrNull { it.lower }

    /** Rentang fps selebar mungkin (min 15) supaya exposure bisa lebih lama di tempat gelap. */
    private fun lowLightRange(f: Int): Range<Int>? =
        aeRanges.filter { it.upper == f && it.lower >= (if (front) 8 else 15) }.minByOrNull { it.lower } ?: fpsRange(f)

    /** Live Photo: minimal 24 fps supaya gerakannya mulus (tidak patah-patah). */
    private fun liveRange(): Range<Int>? =
        aeRanges.filter { it.upper == 30 && it.lower >= 24 }.minByOrNull { it.lower } ?: fpsRange(30)

    private fun previewRange(): Range<Int>? =
        aeRanges.filter { it.upper == 30 }.minByOrNull { it.lower }

    private fun pickCodec(r: Res, f: Int): String? {
        val infos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        for (mime in listOf(MediaFormat.MIMETYPE_VIDEO_HEVC, MediaFormat.MIMETYPE_VIDEO_AVC)) {
            for (info in infos) {
                if (!info.isEncoder || mime !in info.supportedTypes) continue
                val vc = try { info.getCapabilitiesForType(mime).videoCapabilities } catch (_: Exception) { null } ?: continue
                if (vc.areSizeAndRateSupported(r.w, r.h, f.toDouble())) return mime
            }
        }
        return null
    }

    // ================= Session =================

    private fun pickSize(all: Array<Size>, ratio: Float, maxW: Int): Size =
        all.filter { abs(it.width.toFloat() / it.height - ratio) < 0.02f && it.width <= maxW }
            .maxByOrNull { it.width * it.height }
            ?: all.minByOrNull { it.width * it.height }!!

    private fun pickPreview(map: StreamConfigurationMap, ratio: Float, maxW: Int): Size =
        pickSize(map.getOutputSizes(SurfaceTexture::class.java), ratio, maxW)

    private fun startSession() {
        val dev = device ?: return
        val st = texture ?: return
        val c = chars ?: return
        val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return
        closeSession()
        val myGen = gen

        val pSize: Size
        var liveSurface: Surface? = null
        if (mode == CamMode.VIDEO) {
            pSize = pickPreview(map, 16f / 9f, 1920)
            try { prepareRecorder() } catch (e: Exception) {
                Log.e(tag, "prepareRecorder gagal", e); releaseRecorder(); return
            }
        } else {
            val ratio = if (aspect169) 16f / 9f else 4f / 3f
            imageFmt = if (heic && heicOk) ImageFormat.HEIC else ImageFormat.JPEG
            val stills = map.getOutputSizes(imageFmt)
            val pick = stills.filter { abs(it.width.toFloat() / it.height - ratio) < 0.02f }
                .maxByOrNull { it.width.toLong() * it.height }
                ?: stills.maxByOrNull { it.width.toLong() * it.height }!!
            imageReader = ImageReader.newInstance(pick.width, pick.height, imageFmt, 2).apply {
                setOnImageAvailableListener({ saveImage(it) }, handler)
            }
            pSize = pickPreview(map, ratio, if (aspect169) 1920 else 1440)

            if (live && imageFmt == ImageFormat.JPEG) {
                try {
                    val codecSizes = map.getOutputSizes(MediaCodec::class.java) ?: map.getOutputSizes(SurfaceTexture::class.java)
                    val ls = pickSize(codecSizes, ratio, 1440)
                    val audio = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    val realtime = c.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) ==
                        CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
                    val rec = LiveRecorder(ls.width, ls.height, audio, realtime)
                    rec.start()
                    liveRec = rec
                    liveSurface = rec.surface
                } catch (e: Exception) {
                    Log.e(tag, "Live recorder gagal", e)
                    liveRec?.stop(); liveRec = null
                    live = false
                }
            }
        }

        st.setDefaultBufferSize(pSize.width, pSize.height)
        previewW = pSize.width; previewH = pSize.height
        val ps = Surface(st)
        previewSurface = ps

        val outs = ArrayList<OutputConfiguration>()
        outs += OutputConfiguration(ps)
        outs += OutputConfiguration(if (mode == CamMode.VIDEO) recorder!!.surface else imageReader!!.surface)
        liveSurface?.let { outs += OutputConfiguration(it) }
        try {
            dev.createCaptureSession(SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR, outs, executor,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(s: CameraCaptureSession) {
                        if (myGen != gen) { s.close(); return }
                        session = s
                        startRepeating()
                    }
                    override fun onConfigureFailed(s: CameraCaptureSession) {
                        Log.e(tag, "Konfigurasi session gagal")
                        if (myGen == gen && mode == CamMode.PHOTO && liveRec != null) {
                            live = false   // perangkat tidak mendukung 3 stream sekaligus
                            startSession()
                        }
                    }
                }
            ))
        } catch (e: Exception) {
            Log.e(tag, "createCaptureSession", e)
        }
    }

    /** Kamera depan diberi bias +0,67 EV (tidak tampil di UI) karena sensornya kecil dan cenderung gelap. */
    private fun baseBias(video: Boolean): Int =
        if (front && evStep > 0f) ((if (video) 1.33f else 0.67f) / evStep).roundToInt() else 0

    private fun applyCommon(b: CaptureRequest.Builder, video: Boolean, still: Boolean = false) {
        val c = chars
        // Auto fokus: pakai mode kontinu yang tersedia, kalau tidak ada pakai AUTO
        val modes = c?.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: IntArray(0)
        val prefs = if (video) {
            listOf(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE, CaptureRequest.CONTROL_AF_MODE_AUTO)
        } else {
            listOf(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO, CaptureRequest.CONTROL_AF_MODE_AUTO)
        }
        prefs.firstOrNull { it in modes }?.let { b.set(CaptureRequest.CONTROL_AF_MODE, it) }

        // titik fokus & exposure dari tap
        focusRegion?.let { r ->
            if ((c?.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0) > 0) b.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(r))
            if ((c?.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0) > 0) b.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(r))
        }

        b.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom)
        b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, (ev + baseBias(video)).coerceIn(evMin, evMax))
        effects.getOrNull(styleIdx)?.let { b.set(CaptureRequest.CONTROL_EFFECT_MODE, it) }
        if (night && nightOk && !video) {
            b.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_USE_SCENE_MODE)
            b.set(CaptureRequest.CONTROL_SCENE_MODE, CaptureRequest.CONTROL_SCENE_MODE_NIGHT)
        }
        b.set(
            CaptureRequest.FLASH_MODE,
            if ((video && flash == FlashMode.ON) || torchOn) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF
        )

        // deteksi wajah supaya subjek blur mengikuti wajah secara otomatis
        if (depth && !video && !still) {
            val fm = c?.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES) ?: IntArray(0)
            val want = when {
                CaptureRequest.STATISTICS_FACE_DETECT_MODE_SIMPLE in fm -> CaptureRequest.STATISTICS_FACE_DETECT_MODE_SIMPLE
                CaptureRequest.STATISTICS_FACE_DETECT_MODE_FULL in fm -> CaptureRequest.STATISTICS_FACE_DETECT_MODE_FULL
                else -> -1
            }
            if (want >= 0) b.set(CaptureRequest.STATISTICS_FACE_DETECT_MODE, want)
        }

        // Kurangi noise (bintik-bintik): kualitas tinggi untuk foto, dan untuk video selain 60 fps
        val nrModes = c?.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES) ?: IntArray(0)
        val nr = if (still || (video && fps <= 30)) CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY
        else CaptureRequest.NOISE_REDUCTION_MODE_FAST
        if (nr in nrModes) b.set(CaptureRequest.NOISE_REDUCTION_MODE, nr)
    }

    private fun startRepeating() {
        val dev = device ?: return
        val s = session ?: return
        val ps = previewSurface ?: return
        try {
            val video = mode == CamMode.VIDEO
            val b = dev.createCaptureRequest(if (video) CameraDevice.TEMPLATE_RECORD else CameraDevice.TEMPLATE_PREVIEW)
            b.addTarget(ps)
            if (video) recorder?.surface?.let { b.addTarget(it) }
            else liveRec?.surface?.let { b.addTarget(it) }
            applyCommon(b, video)
            val range = when {
                video -> lowLightRange(fps)
                liveRec != null -> liveRange()
                else -> previewRange()
            }
            range?.let { b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
            // flash AUTO: AE harus melaporkan "perlu flash" supaya Live Photo tahu kapan senter dinyalakan
            if (!video && flash == FlashMode.AUTO && hasFlash) {
                b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH)
            }
            // Low Light Boost (Android 15+, hanya di perangkat yang mendukung; nilai 6)
            if (flash == FlashMode.OFF &&
                chars?.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES)?.contains(6) == true
            ) {
                b.set(CaptureRequest.CONTROL_AE_MODE, 6)
            }
            s.setRepeatingRequest(b.build(), repeatCb, handler)
        } catch (e: Exception) {
            Log.e(tag, "startRepeating", e)
        }
    }

    // ================= Rekam video =================

    private fun prepareRecorder() {
        releaseRecorder()
        tempFile?.delete()
        val f = File(context.cacheDir, "rec_${System.currentTimeMillis()}.mp4")
        tempFile = f
        val hevc = pickCodec(res, fps) == MediaFormat.MIMETYPE_VIDEO_HEVC
        val audio = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val bitrate = (res.mbps * 1_000_000L * (if (fps >= 60) 3 else 2) / 2).toInt()

        @Suppress("DEPRECATION")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
        if (audio) r.setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
        r.setVideoSource(MediaRecorder.VideoSource.SURFACE)
        r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        r.setOutputFile(f.absolutePath)
        r.setVideoEncodingBitRate(bitrate)
        r.setVideoFrameRate(fps)
        r.setVideoSize(res.w, res.h)
        r.setVideoEncoder(if (hevc) MediaRecorder.VideoEncoder.HEVC else MediaRecorder.VideoEncoder.H264)
        if (audio) {
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(192_000)
            r.setAudioSamplingRate(48_000)
        }
        r.setOrientationHint(sensorOrientation) // layar dikunci portrait
        r.prepare()
        recorder = r
    }

    private fun releaseRecorder() {
        try { recorder?.reset(); recorder?.release() } catch (_: Exception) {}
        recorder = null
    }

    private fun startRecording() {
        val r = recorder ?: return
        try {
            r.start()
            recStartMs = SystemClock.elapsedRealtime()
            recording = true
        } catch (e: Exception) {
            Log.e(tag, "start rekam gagal", e)
        }
    }

    private fun stopRecording(restart: Boolean) {
        val f = tempFile
        var ok = true
        recording = false
        try { session?.stopRepeating(); session?.abortCaptures() } catch (_: Exception) {}
        try { recorder?.stop() } catch (_: RuntimeException) { ok = false } // terlalu singkat
        releaseRecorder()
        tempFile = null
        if (ok && f != null) io.execute { saveVideo(f) } else f?.delete()
        if (restart) startSession()
    }

    // ================= Live Photo =================

    private fun finishLive(rec: LiveRecorder, job: LiveJob, shutterUs: Long) {
        io.execute {
            val f = File(context.cacheDir, "live_${System.currentTimeMillis()}.mp4")
            val ts = try {
                rec.buildClip(shutterUs, LIVE_PRE_US, sensorOrientation, f)
            } catch (e: Exception) {
                Log.e(tag, "buildClip", e); null
            }
            synchronized(job) {
                job.video = if (ts != null) f else null
                job.tsUs = ts ?: 0L
                job.videoDone = true
            }
            if (ts == null) f.delete()
            tryFinish(job)
            liveBusy = false
            handler.post { if (torchOn) { torchOn = false; startRepeating() } } // matikan senter
        }
    }

    private fun tryFinish(job: LiveJob) {
        val go = synchronized(job) {
            if (!job.finished && job.jpeg != null && job.videoDone) { job.finished = true; true } else false
        }
        if (!go) return
        io.execute {
            val jpeg = processDepth(job.jpeg ?: return@execute, job.depth)
            val v = job.video
            if (v != null) {
                try {
                    val bytes = MotionPhoto.build(jpeg, v.readBytes(), job.tsUs)
                    saveBytes(bytes, "image/jpeg", "${stamp()}_MP.jpg")
                } catch (e: Exception) {
                    Log.e(tag, "motion photo", e)
                    saveBytes(jpeg, "image/jpeg", "${stamp()}.jpg")
                }
                v.delete()
            } else {
                saveBytes(jpeg, "image/jpeg", "${stamp()}.jpg")
            }
        }
    }

    // ================= Simpan ke galeri =================

    private fun stamp() = "JC_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    private fun saveImage(reader: ImageReader) {
        val image = try { reader.acquireNextImage() } catch (_: Exception) { return }
        val buf = image.planes[0].buffer
        val bytes = ByteArray(buf.remaining()).also { buf.get(it) }
        image.close()
        val isHeic = imageFmt == ImageFormat.HEIC
        val job = if (isHeic) null else synchronized(jobs) { if (jobs.isEmpty()) null else jobs.removeAt(0) }
        if (job != null) {
            synchronized(job) { job.jpeg = bytes }
            tryFinish(job)
        } else {
            val dp = depthParams()
            io.execute {
                if (isHeic) saveBytes(bytes, "image/heic", "${stamp()}.heic")
                else saveBytes(processDepth(bytes, dp), "image/jpeg", "${stamp()}.jpg")
            }
        }
    }

    private fun saveBytes(bytes: ByteArray, mime: String, name: String) {
        val cv = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/JordiCam")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv) ?: return
        resolver.openOutputStream(uri)?.use { it.write(bytes) }
        cv.clear(); cv.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(uri, cv, null, null)
        publish(uri, mime)
    }

    private fun saveVideo(f: File) {
        val cv = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "${stamp()}.mp4")
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/JordiCam")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv)
        if (uri == null) { f.delete(); return }
        resolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } }
        cv.clear(); cv.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(uri, cv, null, null)
        f.delete()
        publish(uri, "video/mp4")
    }

    private fun publish(uri: Uri, mime: String) {
        lastUri = uri
        lastMime = mime
        val bmp = try { context.contentResolver.loadThumbnail(uri, Size(240, 240), null) } catch (_: Exception) { null }
        if (bmp != null) thumb = bmp
    }
}
   val xn: Float
            val yn: Float
            when (sensorOrientation) {
                90 -> { xn = v; yn = 1f - u }
                270 -> { xn = 1f - v; yn = u }
                180 -> { xn = 1f - u; yn = 1f - v }
                else -> { xn = u; yn = v }
            }
            // area yang terlihat setelah zoom = potongan tengah dari sensor
            val cw = arr.width() / zoom
            val ch = arr.height() / zoom
            val left = arr.left + (arr.width() - cw) / 2f
            val top = arr.top + (arr.height() - ch) / 2f
            val cx = (left + xn * cw).toInt()
            val cy = (top + yn * ch).toInt()
            val half = minOf(arr.width(), arr.height()) / 10
            val r = Rect(
                (cx - half).coerceAtLeast(arr.left), (cy - half).coerceAtLeast(arr.top),
                (cx + half).coerceAtMost(arr.right - 1), (cy + half).coerceAtMost(arr.bottom - 1)
            )
            focusRegion = MeteringRectangle(r, MeteringRectangle.METERING_WEIGHT_MAX - 1)
            val token = ++focusToken
            try {
                val video = mode == CamMode.VIDEO
                val b = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                b.addTarget(ps)
                applyCommon(b, video)
                b.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
                s.capture(b.build(), null, handler)
                startRepeating()
                // setelah fokus terkunci sebentar, kembali ke auto fokus kontinu
                handler.postDelayed({
                    if (focusToken == token) {
                        try {
                            val cb = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                            cb.addTarget(ps)
                            applyCommon(cb, mode == CamMode.VIDEO)
                            cb.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_CANCEL)
                            session?.capture(cb.build(), null, handler)
                        } catch (_: Exception) {}
                    }
                }, 2000)
                // area fokus dilepas otomatis setelah 6 detik
                handler.postDelayed({
                    if (focusToken == token) { focusRegion = null; requestRepeat() }
                }, 6000)
            } catch (e: Exception) {
                Log.e(tag, "focusAt", e)
            }
        }
    }

    fun toggleRecord() = handler.post { if (recording) stopRecording(true) else startRecording() }

    private fun nowUs() = SystemClock.elapsedRealtimeNanos() / 1000

    fun takePhoto() = handler.post {
        if (device == null || session == null || imageReader == null) return@post
        val rec = liveRec
        if (rec != null && liveBusy) return@post
        // Live Photo + flash: senter dinyalakan selama perekaman klip supaya video ikut terang
        val torch = rec != null && hasFlash &&
            (flash == FlashMode.ON || (flash == FlashMode.AUTO && lastAeState == CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED))
        if (rec != null) liveBusy = true
        if (torch) {
            torchOn = true
            startRepeating()
            handler.postDelayed({ doStill(rec, true) }, 450) // beri waktu exposure menyesuaikan
        } else {
            doStill(rec, false)
        }
    }

    private fun doStill(rec: LiveRecorder?, torch: Boolean) {
        val dev = device
        val s = session
        val ir = imageReader
        if (dev == null || s == null || ir == null) {
            liveBusy = false
            if (torchOn) { torchOn = false; startRepeating() }
            return
        }
        try {
            val b = dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
            b.addTarget(ir.surface)
            applyCommon(b, false, still = true)
            if (!torch) {
                when (flash) {
                    FlashMode.ON -> b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH)
                    FlashMode.AUTO -> b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH)
                    FlashMode.OFF -> b.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
                }
            }
            b.set(CaptureRequest.JPEG_ORIENTATION, sensorOrientation) // layar dikunci portrait
            b.set(CaptureRequest.JPEG_QUALITY, 95.toByte())

            if (rec != null) {
                val job = LiveJob()
                val shutterUs = nowUs()
                synchronized(jobs) { jobs.add(job) }
                s.capture(b.build(), null, handler)
                handler.postDelayed({ finishLive(rec, job, shutterUs) }, LIVE_POST_MS + 250)
            } else {
                s.capture(b.build(), null, handler)
            }
        } catch (e: Exception) {
            liveBusy = false
            if (torchOn) { torchOn = false; startRepeating() }
            Log.e(tag, "takePhoto", e)
        }
    }

    // ================= Buka / tutup kamera =================

    @SuppressLint("MissingPermission")
    private fun openCamera() {
        if (!resumed || device != null || texture == null) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        val wanted = if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        val id = manager.cameraIdList.firstOrNull {
            manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == wanted
        } ?: return
        val c = manager.getCameraCharacteristics(id)
        chars = c
        sensorOrientation = c.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        cameraId = id
        focusRegion = null
        canFocus = (c.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0) > 0 ||
            (c.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0) > 0
        hasFlash = c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        if (!hasFlash) flash = FlashMode.OFF
        val zr = c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
        zoomMin = zr?.lower ?: 1f
        zoomMax = minOf(zr?.upper ?: 1f, 10f)
        zoom = zoom.coerceIn(zoomMin, zoomMax)
        aeRanges = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) ?: emptyArray()

        // kemampuan pengaturan foto
        val evr = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
        evMin = evr?.lower ?: 0
        evMax = evr?.upper ?: 0
        evStep = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0f
        ev = ev.coerceIn(evMin, evMax)
        val avail = c.get(CameraCharacteristics.CONTROL_AVAILABLE_EFFECTS) ?: IntArray(0)
        effects = listOf(CaptureRequest.CONTROL_EFFECT_MODE_OFF) +
            listOf(CaptureRequest.CONTROL_EFFECT_MODE_MONO, CaptureRequest.CONTROL_EFFECT_MODE_SEPIA)
                .filter { it in avail }
        styleIdx = styleIdx.coerceIn(0, effects.size - 1)
        nightOk = c.get(CameraCharacteristics.CONTROL_AVAILABLE_SCENE_MODES)
            ?.contains(CaptureRequest.CONTROL_SCENE_MODE_NIGHT) == true
        if (!nightOk) night = false
        val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        heicOk = map?.getOutputSizes(ImageFormat.HEIC)?.isNotEmpty() == true
        if (!heicOk) heic = false
        computeCaps(c)

        try {
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    if (!resumed) { d.close(); return }
                    device = d
                    startSession()
                }
                override fun onDisconnected(d: CameraDevice) { d.close(); device = null }
                override fun onError(d: CameraDevice, error: Int) {
                    Log.e(tag, "camera error $error"); d.close(); device = null
                }
            }, handler)
        } catch (e: Exception) {
            Log.e(tag, "openCamera", e)
        }
    }

    private fun closeCamera() {
        torchOn = false
        if (recording) stopRecording(false)
        closeSession()
        releaseRecorder()
        tempFile?.delete(); tempFile = null
        device?.close(); device = null
    }

    private fun closeSession() {
        gen++
        try { session?.close() } catch (_: Exception) {}
        session = null
        liveRec?.stop(); liveRec = null
        previewSurface?.release(); previewSurface = null
        imageReader?.close(); imageReader = null
    }

    // ================= Kemampuan perangkat =================

    private fun computeCaps(c: CameraCharacteristics) {
        val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return
        val sizes = map.getOutputSizes(MediaRecorder::class.java) ?: return
        val out = mutableSetOf<Pair<Res, Int>>()
        for (r in Res.values()) {
            val size = sizes.firstOrNull { it.width == r.w && it.height == r.h } ?: continue
            for (f in listOf(30, 60)) {
                if (fpsRange(f) == null) continue
                val minDur = map.getOutputMinFrameDuration(MediaRecorder::class.java, size)
                if (minDur > 0 && minDur > 1_000_000_000L / f * 102 / 100) continue
                if (pickCodec(r, f) == null) continue
                out += (r to f)
            }
        }
        caps = out
        if (out.isNotEmpty() && (res to fps) !in out) {
            val fallback = if ((Res.FHD to 30) in out) (Res.FHD to 30) else out.first()
            res = fallback.first; fps = fallback.second
        }
    }

    private fun fpsRange(f: Int): Range<Int>? =
        aeRanges.firstOrNull { it.lower == f && it.upper == f }
            ?: aeRanges.filter { it.upper == f }.minByOrNull { it.lower }

    /** Rentang fps selebar mungkin (min 15) supaya exposure bisa lebih lama di tempat gelap. */
    private fun lowLightRange(f: Int): Range<Int>? =
        aeRanges.filter { it.upper == f && it.lower >= (if (front) 8 else 15) }.minByOrNull { it.lower } ?: fpsRange(f)

    /** Live Photo: minimal 24 fps supaya gerakannya mulus (tidak patah-patah). */
    private fun liveRange(): Range<Int>? =
        aeRanges.filter { it.upper == 30 && it.lower >= 24 }.minByOrNull { it.lower } ?: fpsRange(30)

    private fun previewRange(): Range<Int>? =
        aeRanges.filter { it.upper == 30 }.minByOrNull { it.lower }

    private fun pickCodec(r: Res, f: Int): String? {
        val infos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        for (mime in listOf(MediaFormat.MIMETYPE_VIDEO_HEVC, MediaFormat.MIMETYPE_VIDEO_AVC)) {
            for (info in infos) {
                if (!info.isEncoder || mime !in info.supportedTypes) continue
                val vc = try { info.getCapabilitiesForType(mime).videoCapabilities } catch (_: Exception) { null } ?: continue
                if (vc.areSizeAndRateSupported(r.w, r.h, f.toDouble())) return mime
            }
        }
        return null
    }

    // ================= Session =================

    private fun pickSize(all: Array<Size>, ratio: Float, maxW: Int): Size =
        all.filter { abs(it.width.toFloat() / it.height - ratio) < 0.02f && it.width <= maxW }
            .maxByOrNull { it.width * it.height }
            ?: all.minByOrNull { it.width * it.height }!!

    private fun pickPreview(map: StreamConfigurationMap, ratio: Float, maxW: Int): Size =
        pickSize(map.getOutputSizes(SurfaceTexture::class.java), ratio, maxW)

    private fun startSession() {
        val dev = device ?: return
        val st = texture ?: return
        val c = chars ?: return
        val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return
        closeSession()
        val myGen = gen

        val pSize: Size
        var liveSurface: Surface? = null
        if (mode == CamMode.VIDEO) {
            pSize = pickPreview(map, 16f / 9f, 1920)
            try { prepareRecorder() } catch (e: Exception) {
                Log.e(tag, "prepareRecorder gagal", e); releaseRecorder(); return
            }
        } else {
            val ratio = if (aspect169) 16f / 9f else 4f / 3f
            imageFmt = if (heic && heicOk) ImageFormat.HEIC else ImageFormat.JPEG
            val stills = map.getOutputSizes(imageFmt)
            val pick = stills.filter { abs(it.width.toFloat() / it.height - ratio) < 0.02f }
                .maxByOrNull { it.width.toLong() * it.height }
                ?: stills.maxByOrNull { it.width.toLong() * it.height }!!
            imageReader = ImageReader.newInstance(pick.width, pick.height, imageFmt, 2).apply {
                setOnImageAvailableListener({ saveImage(it) }, handler)
            }
            pSize = pickPreview(map, ratio, if (aspect169) 1920 else 1440)

            if (live && imageFmt == ImageFormat.JPEG) {
                try {
                    val codecSizes = map.getOutputSizes(MediaCodec::class.java) ?: map.getOutputSizes(SurfaceTexture::class.java)
                    val ls = pickSize(codecSizes, ratio, 1440)
                    val audio = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    val realtime = c.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) ==
                        CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
                    val rec = LiveRecorder(ls.width, ls.height, audio, realtime)
                    rec.start()
                    liveRec = rec
                    liveSurface = rec.surface
                } catch (e: Exception) {
                    Log.e(tag, "Live recorder gagal", e)
                    liveRec?.stop(); liveRec = null
                    live = false
                }
            }
        }

        st.setDefaultBufferSize(pSize.width, pSize.height)
        previewW = pSize.width; previewH = pSize.height
        val ps = Surface(st)
        previewSurface = ps

        val outs = ArrayList<OutputConfiguration>()
        outs += OutputConfiguration(ps)
        outs += OutputConfiguration(if (mode == CamMode.VIDEO) recorder!!.surface else imageReader!!.surface)
        liveSurface?.let { outs += OutputConfiguration(it) }
        try {
            dev.createCaptureSession(SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR, outs, executor,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(s: CameraCaptureSession) {
                        if (myGen != gen) { s.close(); return }
                        session = s
                        startRepeating()
                    }
                    override fun onConfigureFailed(s: CameraCaptureSession) {
                        Log.e(tag, "Konfigurasi session gagal")
                        if (myGen == gen && mode == CamMode.PHOTO && liveRec != null) {
                            live = false   // perangkat tidak mendukung 3 stream sekaligus
                            startSession()
                        }
                    }
                }
            ))
        } catch (e: Exception) {
            Log.e(tag, "createCaptureSession", e)
        }
    }

    /** Kamera depan diberi bias +0,67 EV (tidak tampil di UI) karena sensornya kecil dan cenderung gelap. */
    private fun baseBias(video: Boolean): Int =
        if (front && evStep > 0f) ((if (video) 1.33f else 0.67f) / evStep).roundToInt() else 0

    private fun applyCommon(b: CaptureRequest.Builder, video: Boolean, still: Boolean = false) {
        val c = chars
        // Auto fokus: pakai mode kontinu yang tersedia, kalau tidak ada pakai AUTO
        val modes = c?.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: IntArray(0)
        val prefs = if (video) {
            listOf(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE, CaptureRequest.CONTROL_AF_MODE_AUTO)
        } else {
            listOf(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO, CaptureRequest.CONTROL_AF_MODE_AUTO)
        }
        prefs.firstOrNull { it in modes }?.let { b.set(CaptureRequest.CONTROL_AF_MODE, it) }

        // titik fokus & exposure dari tap
        focusRegion?.let { r ->
            if ((c?.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0) > 0) b.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(r))
            if ((c?.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0) > 0) b.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(r))
        }

        b.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom)
        b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, (ev + baseBias(video)).coerceIn(evMin, evMax))
        effects.getOrNull(styleIdx)?.let { b.set(CaptureRequest.CONTROL_EFFECT_MODE, it) }
        if (night && nightOk && !video) {
            b.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_USE_SCENE_MODE)
            b.set(CaptureRequest.CONTROL_SCENE_MODE, CaptureRequest.CONTROL_SCENE_MODE_NIGHT)
        }
        b.set(
            CaptureRequest.FLASH_MODE,
            if ((video && flash == FlashMode.ON) || torchOn) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF
        )

        // Kurangi noise (bintik-bintik): kualitas tinggi untuk foto, dan untuk video selain 60 fps
        val nrModes = c?.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES) ?: IntArray(0)
        val nr = if (still || (video && fps <= 30)) CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY
        else CaptureRequest.NOISE_REDUCTION_MODE_FAST
        if (nr in nrModes) b.set(CaptureRequest.NOISE_REDUCTION_MODE, nr)
    }

    private fun startRepeating() {
        val dev = device ?: return
        val s = session ?: return
        val ps = previewSurface ?: return
        try {
            val video = mode == CamMode.VIDEO
            val b = dev.createCaptureRequest(if (video) CameraDevice.TEMPLATE_RECORD else CameraDevice.TEMPLATE_PREVIEW)
            b.addTarget(ps)
            if (video) recorder?.surface?.let { b.addTarget(it) }
            else liveRec?.surface?.let { b.addTarget(it) }
            applyCommon(b, video)
            val range = when {
                video -> lowLightRange(fps)
                liveRec != null -> liveRange()
                else -> previewRange()
            }
            range?.let { b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
            // flash AUTO: AE harus melaporkan "perlu flash" supaya Live Photo tahu kapan senter dinyalakan
            if (!video && flash == FlashMode.AUTO && hasFlash) {
                b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH)
            }
            // Low Light Boost (Android 15+, hanya di perangkat yang mendukung; nilai 6)
            if (flash == FlashMode.OFF &&
                chars?.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES)?.contains(6) == true
            ) {
                b.set(CaptureRequest.CONTROL_AE_MODE, 6)
            }
            s.setRepeatingRequest(b.build(), repeatCb, handler)
        } catch (e: Exception) {
            Log.e(tag, "startRepeating", e)
        }
    }

    // ================= Rekam video =================

    private fun prepareRecorder() {
        releaseRecorder()
        tempFile?.delete()
        val f = File(context.cacheDir, "rec_${System.currentTimeMillis()}.mp4")
        tempFile = f
        val hevc = pickCodec(res, fps) == MediaFormat.MIMETYPE_VIDEO_HEVC
        val audio = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val bitrate = (res.mbps * 1_000_000L * (if (fps >= 60) 3 else 2) / 2).toInt()

        @Suppress("DEPRECATION")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
        if (audio) r.setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
        r.setVideoSource(MediaRecorder.VideoSource.SURFACE)
        r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        r.setOutputFile(f.absolutePath)
        r.setVideoEncodingBitRate(bitrate)
        r.setVideoFrameRate(fps)
        r.setVideoSize(res.w, res.h)
        r.setVideoEncoder(if (hevc) MediaRecorder.VideoEncoder.HEVC else MediaRecorder.VideoEncoder.H264)
        if (audio) {
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(192_000)
            r.setAudioSamplingRate(48_000)
        }
        r.setOrientationHint(sensorOrientation) // layar dikunci portrait
        r.prepare()
        recorder = r
    }

    private fun releaseRecorder() {
        try { recorder?.reset(); recorder?.release() } catch (_: Exception) {}
        recorder = null
    }

    private fun startRecording() {
        val r = recorder ?: return
        try {
            r.start()
            recStartMs = SystemClock.elapsedRealtime()
            recording = true
        } catch (e: Exception) {
            Log.e(tag, "start rekam gagal", e)
        }
    }

    private fun stopRecording(restart: Boolean) {
        val f = tempFile
        var ok = true
        recording = false
        try { session?.stopRepeating(); session?.abortCaptures() } catch (_: Exception) {}
        try { recorder?.stop() } catch (_: RuntimeException) { ok = false } // terlalu singkat
        releaseRecorder()
        tempFile = null
        if (ok && f != null) io.execute { saveVideo(f) } else f?.delete()
        if (restart) startSession()
    }

    // ================= Live Photo =================

    private fun finishLive(rec: LiveRecorder, job: LiveJob, shutterUs: Long) {
        io.execute {
            val f = File(context.cacheDir, "live_${System.currentTimeMillis()}.mp4")
            val ts = try {
                rec.buildClip(shutterUs, LIVE_PRE_US, sensorOrientation, f)
            } catch (e: Exception) {
                Log.e(tag, "buildClip", e); null
            }
            synchronized(job) {
                job.video = if (ts != null) f else null
                job.tsUs = ts ?: 0L
                job.videoDone = true
            }
            if (ts == null) f.delete()
            tryFinish(job)
            liveBusy = false
            handler.post { if (torchOn) { torchOn = false; startRepeating() } } // matikan senter
        }
    }

    private fun tryFinish(job: LiveJob) {
        val go = synchronized(job) {
            if (!job.finished && job.jpeg != null && job.videoDone) { job.finished = true; true } else false
        }
        if (!go) return
        io.execute {
            val jpeg = job.jpeg ?: return@execute
            val v = job.video
            if (v != null) {
                try {
                    val bytes = MotionPhoto.build(jpeg, v.readBytes(), job.tsUs)
                    saveBytes(bytes, "image/jpeg", "${stamp()}_MP.jpg")
                } catch (e: Exception) {
                    Log.e(tag, "motion photo", e)
                    saveBytes(jpeg, "image/jpeg", "${stamp()}.jpg")
                }
                v.delete()
            } else {
                saveBytes(jpeg, "image/jpeg", "${stamp()}.jpg")
            }
        }
    }

    // ================= Simpan ke galeri =================

    private fun stamp() = "JC_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    private fun saveImage(reader: ImageReader) {
        val image = try { reader.acquireNextImage() } catch (_: Exception) { return }
        val buf = image.planes[0].buffer
        val bytes = ByteArray(buf.remaining()).also { buf.get(it) }
        image.close()
        val isHeic = imageFmt == ImageFormat.HEIC
        val job = if (isHeic) null else synchronized(jobs) { if (jobs.isEmpty()) null else jobs.removeAt(0) }
        if (job != null) {
            synchronized(job) { job.jpeg = bytes }
            tryFinish(job)
        } else {
            io.execute {
                if (isHeic) saveBytes(bytes, "image/heic", "${stamp()}.heic")
                else saveBytes(bytes, "image/jpeg", "${stamp()}.jpg")
            }
        }
    }

    private fun saveBytes(bytes: ByteArray, mime: String, name: String) {
        val cv = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/JordiCam")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv) ?: return
        resolver.openOutputStream(uri)?.use { it.write(bytes) }
        cv.clear(); cv.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(uri, cv, null, null)
        publish(uri, mime)
    }

    private fun saveVideo(f: File) {
        val cv = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "${stamp()}.mp4")
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/JordiCam")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv)
        if (uri == null) { f.delete(); return }
        resolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } }
        cv.clear(); cv.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(uri, cv, null, null)
        f.delete()
        publish(uri, "video/mp4")
    }

    private fun publish(uri: Uri, mime: String) {
        lastUri = uri
        lastMime = mime
        val bmp = try { context.contentResolver.loadThumbnail(uri, Size(240, 240), null) } catch (_: Exception) { null }
        if (bmp != null) thumb = bmp
    }
}
