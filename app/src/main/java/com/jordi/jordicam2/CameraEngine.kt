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
import android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession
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
import android.widget.Toast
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
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty
import kotlin.math.roundToInt

enum class CamMode { VIDEO, PHOTO }
enum class FlashMode { OFF, AUTO, ON }
enum class VideoKind { NORMAL, CINEMATIC, SLOMO, TIMELAPSE }

/** Rasio video yang bisa dipilih (selama ukurannya didukung kamera). */
enum class VideoRatio(val label: String, val rw: Int, val rh: Int) {
    R169("16:9", 16, 9), R43("4:3", 4, 3), R11("1:1", 1, 1)
}

/** Pilihan white balance untuk mode Pro. */
val WB_LABELS = listOf("AUTO", "DAY", "CLOUD", "TUNG", "FL")
val WB_MODES = listOf(
    CaptureRequest.CONTROL_AWB_MODE_AUTO, CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT,
    CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT, CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT,
    CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT
)

/** Pilihan resolusi video. mbps = bitrate dasar di 30 fps (dikali 1.5 untuk 60 fps). */
enum class Res(val label: String, val w: Int, val h: Int, val mbps: Int) {
    FHD("1080p", 1920, 1080, 16),
    QHD("2K", 2560, 1440, 28),
    UHD("4K", 3840, 2160, 50)
}

private const val LIVE_PRE_US = 1_500_000L   // 1,5 detik sebelum jepret (seperti iPhone)
private const val LIVE_POST_MS = 1500L        // 1,5 detik sesudah jepret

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
    /** Khusus pemrosesan bokeh video yang lama, supaya penyimpanan foto di [io] tidak ikut menunggu. */
    private val cineIo = Executors.newSingleThreadExecutor()
    private var cineJobs = 0
    private val prefs = context.getSharedPreferences("jordicam", Context.MODE_PRIVATE)

    // ---------- Pengaturan yang disimpan permanen (tetap ada setelah aplikasi ditutup) ----------
    private inner class PBool(private val key: String, def: Boolean) : ReadWriteProperty<Any?, Boolean> {
        private var state by mutableStateOf(prefs.getBoolean(key, def))
        override fun getValue(thisRef: Any?, property: KProperty<*>): Boolean = state
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Boolean) {
            state = value
            prefs.edit().putBoolean(key, value).apply()
        }
    }

    private inner class PInt(private val key: String, def: Int) : ReadWriteProperty<Any?, Int> {
        private var state by mutableStateOf(prefs.getInt(key, def))
        override fun getValue(thisRef: Any?, property: KProperty<*>): Int = state
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Int) {
            state = value
            prefs.edit().putInt(key, value).apply()
        }
    }

    private inner class PFloat(private val key: String, def: Float) : ReadWriteProperty<Any?, Float> {
        private var state by mutableStateOf(prefs.getFloat(key, def))
        override fun getValue(thisRef: Any?, property: KProperty<*>): Float = state
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Float) {
            state = value
            prefs.edit().putFloat(key, value).apply()
        }
    }

    private inner class PEnum<T : Enum<T>>(
        private val key: String, def: T, private val values: Array<T>
    ) : ReadWriteProperty<Any?, T> {
        private var state by mutableStateOf(values.firstOrNull { it.name == prefs.getString(key, def.name) } ?: def)
        override fun getValue(thisRef: Any?, property: KProperty<*>): T = state
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            state = value
            prefs.edit().putString(key, value.name).apply()
        }
    }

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
    /** true selama video Sinematik sedang diberi bokeh (setelah rekaman berhenti). */
    var cineBusy by mutableStateOf(false)
    /** Persen proses bokeh video (0..100), -1 kalau tidak ada yang diproses. */
    var cineProgress by mutableStateOf(-1)
    var recStartMs by mutableStateOf(0L)
    var thumb by mutableStateOf<Bitmap?>(null)
    var previewW by mutableStateOf(4)
    var previewH by mutableStateOf(3)
    var lastUri: Uri? = null
    var lastMime: String = "image/jpeg"

    // pengaturan foto (nilai default = tidak kuning di UI)
    var live by PBool("live", false)
    var timer by PInt("timer", 0)
    var aspect169 by PBool("aspect169", false)
    var ev by mutableStateOf(0)
    var evMin by mutableStateOf(0)
    var evMax by mutableStateOf(0)
    var evStep by mutableStateOf(0f)
    var effects by mutableStateOf(listOf(CaptureRequest.CONTROL_EFFECT_MODE_OFF))
    var styleIdx by mutableStateOf(0)
    var night by PBool("night", false)
    var nightOk by mutableStateOf(false)
    var heic by PBool("heic", false)
    var heicOk by mutableStateOf(false)
    var canFocus by mutableStateOf(false)
    var debugOn by mutableStateOf(false)
    var debugInfo by mutableStateOf("")
    /** Ringkasan ukuran stream session terakhir (tampil di info debug). */
    @Volatile private var sessionInfo = ""

    // blur latar (portrait)
    var depth by mutableStateOf(false)   // tidak disimpan: mengikuti mode (POTRET menyalakan, mode lain mematikan)
    var depthBlur by PFloat("depth_blur", 0.7f)
    var depthArea by PFloat("depth_area", 0.5f)
    var subjectU by mutableStateOf(0.5f)
    var subjectV by mutableStateOf(0.45f)
    @Volatile private var manualSubjectMs = 0L

    // alat bantu layar & fitur foto tambahan
    var grid by PBool("grid", false)
    var fibo by PInt("fibo", 0)   // 0 = mati, 1..4 = arah putar spiral Fibonacci
    var level by PBool("level", false)
    var histo by PBool("histo", false)
    var watermark by PBool("watermark", false)
    var hdr by PBool("hdr", false)
    var stab by PBool("stab", false)

    // Pro manual
    var pro by mutableStateOf(false)
    var proOk by mutableStateOf(false)
    var isoMin by mutableStateOf(100)
    var isoMax by mutableStateOf(800)
    var expMinNs by mutableStateOf(1_000_000L)
    var expMaxNs by mutableStateOf(500_000_000L)
    var proIso by mutableStateOf(200)
    var proShutterNs by mutableStateOf(16_666_666L)
    var proMf by mutableStateOf(false)
    var proFocus by mutableStateOf(0f)
    var minFocusDist by mutableStateOf(0f)
    var proWb by mutableStateOf(0)
    var wbAvail by mutableStateOf<List<Int>>(emptyList())

    // mode video
    var vkind by mutableStateOf(VideoKind.NORMAL)
    var slomoOptions by mutableStateOf<List<Int>>(emptyList())
    var slomoFps by mutableStateOf(120)
    var lapseSpeed by PInt("lapse_speed", 10)
    var vratio by PEnum("vratio", VideoRatio.R169, VideoRatio.values())
    val vratioEff: VideoRatio get() = if (vkind == VideoKind.SLOMO) VideoRatio.R169 else vratio

    // kamera ultra-wide untuk zoom 0,5x (hanya kalau ponsel mengizinkan aplikasi membukanya)
    var ultraOk by mutableStateOf(false)

    // nama di watermark (disimpan permanen)
    var watermarkName by mutableStateOf(prefs.getString("wm_name", "") ?: "")
    var wmStyle by mutableStateOf(runCatching { WmStyle.valueOf(prefs.getString("wm_style", "FRAME") ?: "FRAME") }.getOrDefault(WmStyle.FRAME))
    var wmCustom by mutableStateOf(prefs.getBoolean("wm_custom", false))     // false = otomatis (model + tanggal)
    var wmHeight by mutableStateOf(prefs.getFloat("wm_h", 0.5f))
    var wmWidth by mutableStateOf(prefs.getFloat("wm_w", 0.8f))
    var wmRound by mutableStateOf(prefs.getFloat("wm_r", 0.5f))
    fun saveWm() {
        prefs.edit().putString("wm_style", wmStyle.name).putBoolean("wm_custom", wmCustom)
            .putFloat("wm_h", wmHeight).putFloat("wm_w", wmWidth).putFloat("wm_r", wmRound).apply()
    }
    fun resetWm() { wmHeight = 0.5f; wmWidth = 0.8f; wmRound = 0.5f; saveWm() }

    // filter ala iPhone (preview + foto yang disimpan)
    var filter by mutableStateOf(FilterFx.NONE)

    // tampilan (disimpan permanen): seberapa "liquid" kacanya (0..1) dan seberapa hitam latar di luar preview (0 = abu, 1 = hitam pekat)
    var glassLiquid by mutableStateOf(prefs.getFloat("glass_liquid", 0.6f))
    var backdropDark by mutableStateOf(prefs.getFloat("backdrop_dark", 1f))
    var glassDark by mutableStateOf(prefs.getFloat("glass_dark", 0.35f))   // seberapa hitam isi kaca (0 = bening, 1 = hampir hitam)
    fun saveLook() {
        prefs.edit().putFloat("glass_liquid", glassLiquid).putFloat("backdrop_dark", backdropDark)
            .putFloat("glass_dark", glassDark).apply()
    }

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
    /** true = fokus (dan exposure) sedang dikunci oleh pengguna (tekan lama) atau oleh mode Sinematik. */
    var focusLocked by mutableStateOf(false)
    /** true = area fokus sedang mengikuti objek yang diketuk (digerakkan lewat trackFocus). */
    var trackOn by mutableStateOf(false)
    @Volatile private var aeLockOn = false
    @Volatile private var aeHold = true

    /** Bersihkan titik fokus / kunci supaya tidak terbawa ke mode lain (penyebab foto jadi gelap setelah dari video). */
    private fun resetFocusState() {
        focusToken++
        focusRegion = null
        focusLocked = false
        trackOn = false
        aeLockOn = false
        aeHold = true
    }

    /** Lepas kunci fokus & exposure, kembali ke autofokus kontinu. */
    fun unlockFocus() {
        handler.post {
            resetFocusState()
            try {
                val dev = device
                val ps = previewSurface
                val s = session
                if (dev != null && ps != null && s != null && s !is CameraConstrainedHighSpeedCaptureSession) {
                    val cb = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                    cb.addTarget(ps)
                    applyCommon(cb, mode == CamMode.VIDEO)
                    cb.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_CANCEL)
                    s.capture(cb.build(), null, handler)
                }
            } catch (_: Exception) {}
            requestRepeat()
        }
    }
    private var lastDebugMs = 0L
    @Volatile private var lastAeState = -1
    @Volatile private var torchOn = false
    private var hsMap: Map<Int, Pair<Size, Range<Int>>> = emptyMap()
    private var hsRange: Range<Int>? = null
    private var mainId = ""
    private var ultraId: String? = null
    @Volatile private var ultraActive = false
    /** true = ultra-wide adalah kamera FISIK di dalam kamera logis utama (tidak bisa dibuka langsung, harus lewat physicalCameraId). */
    @Volatile private var ultraViaLogical = false
    private var ultraPhysIds: Set<String> = emptySet()
    private val usePhysical: Boolean get() = ultraActive && ultraViaLogical && !front && ultraId != null && Build.VERSION.SDK_INT >= 28
    private var camZoomMin = 1f
    private var camZoomMax = 1f
    private var vSizes: Set<Pair<Int, Int>> = emptySet()
    private val hdrFrames = ArrayList<ByteArray>()
    @Volatile private var hdrActive = false
    private var hdrToken = 0
    private val proActive: Boolean get() = pro && proOk && mode == CamMode.PHOTO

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
            debugInfo = "cam $cameraId  ISO $iso  $shutter  AE=$ae AF=$af  fps=$fr\n$sessionInfo\n$camReport"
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
        handler.post { resetFocusState(); startSession() }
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

    /** Zoom yang dikirim ke kamera. Kamera ultra-wide: tampilan 0,5x = rasio 1x di kamera itu. */
    private fun camZoom(): Float = (if (ultraActive) zoom * 2f else zoom).coerceIn(camZoomMin, camZoomMax)

    /**
     * Dipanggil setelah animasi ganti mode / rasio selesai. Membangun ulang session SEKALI supaya stream preview
     * dikonfigurasi saat ukuran layout sudah stabil (mengatasi preview gepeng/"penyok" setelah pindah video <-> foto).
     */
    fun settleSession() {
        handler.post {
            if (!recording && device != null && texture != null && session != null) startSession()
        }
    }

    fun changeZoom(z: Float) {
        if (ultraOk && !front) {
            // saat merekam, kamera tidak boleh ditukar
            val lo = if (recording && !ultraActive) 1f else zoomMin
            val hi = if (recording && ultraActive) 0.995f else zoomMax
            zoom = z.coerceIn(lo, hi)
            val wantUltra = zoom < 0.995f
            if (wantUltra != ultraActive) {
                ultraActive = wantUltra
                handler.post { closeCamera(); openCamera() }
                return
            }
        } else {
            zoom = z.coerceIn(zoomMin, zoomMax)
        }
        requestRepeat()
    }

    fun changeRes(r: Res) {
        if (recording || caps.none { it.first == r }) return
        res = r
        if ((r to fps) !in caps) fps = 30
        if (!ratioAvailable(vratio)) vratio = VideoRatio.R169
        handler.post { if (mode == CamMode.VIDEO) startSession() }
    }

    fun changeFps(f: Int) {
        if (recording || (res to f) !in caps) return
        fps = f
        handler.post { if (mode == CamMode.VIDEO) startSession() }
    }

    fun toggleLive() {
        live = !live
        if (live) { heic = false; hdr = false }
        restartPhotoSession()
    }

    fun toggleAspect() { aspect169 = !aspect169; restartPhotoSession() }

    // ---- rasio video ----
    fun videoSize(r: Res, vr: VideoRatio): Pair<Int, Int> = (r.h * vr.rw / vr.rh) to r.h
    fun ratioAvailable(vr: VideoRatio): Boolean = vr == VideoRatio.R169 || videoSize(res, vr) in vSizes
    fun changeRatio(vr: VideoRatio) {
        if (recording || !ratioAvailable(vr)) return
        vratio = vr
        handler.post { if (mode == CamMode.VIDEO) startSession() }
    }
    fun cycleRatio() {
        val all = VideoRatio.values().filter { ratioAvailable(it) }
        if (all.size < 2) return
        changeRatio(all[(all.indexOf(vratio) + 1) % all.size])
    }

    /** Pilih mode video (VIDEO atau CINEMATIC) dalam satu langkah. */
    fun selectVideo(cinematic: Boolean) {
        if (recording) return
        val newKind = if (cinematic) VideoKind.CINEMATIC
            else if (vkind == VideoKind.CINEMATIC) VideoKind.NORMAL else vkind
        val changed = newKind != vkind
        vkind = newKind
        if (mode != CamMode.VIDEO) changeMode(CamMode.VIDEO)
        else if (changed) handler.post { startSession() }
    }

    /** Pilih jenis video (VIDEO / SINEMATIK / SLO-MO / LAPSE). false kalau tidak didukung ponsel. */
    fun selectKind(k: VideoKind): Boolean {
        if (recording) return true
        if (k == VideoKind.SLOMO && slomoOptions.isEmpty()) return false
        val changed = k != vkind
        vkind = k
        if (mode != CamMode.VIDEO) changeMode(CamMode.VIDEO)
        else if (changed) handler.post { startSession() }
        return true
    }

    fun updateWatermarkName(n: String) {
        watermarkName = n.trim().take(40)
        prefs.edit().putString("wm_name", watermarkName).apply()
    }

    fun toggleHdr() {
        hdr = !hdr
        if (hdr) { live = false; heic = false }
        restartPhotoSession()
    }

    fun toggleStab() { stab = !stab; requestRepeat() }

    fun togglePro() { if (!proOk) return; pro = !pro; requestRepeat() }
    fun updateProIso(v: Int) { proIso = v.coerceIn(isoMin, isoMax); requestRepeat() }
    fun updateProShutter(ns: Long) { proShutterNs = ns.coerceIn(expMinNs, expMaxNs); requestRepeat() }
    fun updateProMf(on: Boolean) { proMf = on && minFocusDist > 0f; requestRepeat() }
    fun updateProFocus(d: Float) { proFocus = d.coerceIn(0f, minFocusDist); requestRepeat() }
    fun updateProWb(i: Int) { proWb = i; requestRepeat() }

    fun changeKind(k: VideoKind) {
        if (recording || k == vkind) return
        if (k == VideoKind.SLOMO && slomoOptions.isEmpty()) return
        vkind = k
        handler.post { if (mode == CamMode.VIDEO) startSession() }
    }

    fun changeSlomo(f: Int) {
        if (recording || f !in slomoOptions) return
        slomoFps = f
        handler.post { if (mode == CamMode.VIDEO && vkind == VideoKind.SLOMO) startSession() }
    }

    fun changeLapse(s: Int) {
        if (recording) return
        lapseSpeed = s
        handler.post { if (mode == CamMode.VIDEO && vkind == VideoKind.TIMELAPSE) startSession() }
    }

    fun toggleFormat() {
        if (!heicOk) return
        heic = !heic
        if (heic) { live = false; hdr = false }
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
    fun focusAt(u: Float, v: Float, lock: Boolean = false, track: Boolean = false) {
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
            val cw = arr.width() / camZoom()
            val ch = arr.height() / camZoom()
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
            val video = mode == CamMode.VIDEO
            val cine = video && vkind == VideoKind.CINEMATIC
            // lock = kunci AF + AE (tekan lama). follow = area fokus terus mengikuti objek (ketuk; Sinematik selalu)
            val follow = !lock && (track || cine)
            focusLocked = lock
            trackOn = follow
            aeLockOn = false
            aeHold = true
            try {
                val b = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                b.addTarget(ps)
                applyCommon(b, video)
                b.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
                s.capture(b.build(), null, handler)
                startRepeating()
                // setelah fokus terkunci sebentar, kembali ke auto fokus kontinu
                handler.postDelayed({
                    if (focusToken == token && !lock) {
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
                    if (focusToken == token && !lock && !follow) { focusRegion = null; requestRepeat() }
                }, 6000)
                if (lock) {
                    // kunci manual: exposure dikunci setelah AE sempat menyesuaikan ke titik itu
                    handler.postDelayed({
                        if (focusToken == token) { aeLockOn = true; requestRepeat() }
                    }, 800L)
                } else if (cine) {
                    // Sinematik: area exposure dilepas supaya terang-gelap tetap mengikuti seluruh adegan
                    handler.postDelayed({
                        if (focusToken == token) { aeHold = false; requestRepeat() }
                    }, 2000L)
                }
            } catch (e: Exception) {
                Log.e(tag, "focusAt", e)
            }
        }
    }

    /** Gerakkan area fokus mengikuti objek. Koordinat gambar tegak 0..1 (kiri-atas ke kanan-bawah). */
    fun trackFocus(u0: Float, v0: Float, u1: Float, v1: Float) {
        handler.post {
            if (!trackOn) return@post
            val c = chars ?: return@post
            val arr = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return@post
            fun toSensor(u: Float, v: Float): Pair<Float, Float> = when (sensorOrientation) {
                90 -> v to (1f - u)
                270 -> (1f - v) to u
                180 -> (1f - u) to (1f - v)
                else -> u to v
            }
            val a = toSensor(u0, v0)
            val b = toSensor(u1, v1)
            val xn0 = minOf(a.first, b.first)
            val xn1 = maxOf(a.first, b.first)
            val yn0 = minOf(a.second, b.second)
            val yn1 = maxOf(a.second, b.second)
            val cw = arr.width() / camZoom()
            val ch = arr.height() / camZoom()
            val left = arr.left + (arr.width() - cw) / 2f
            val top = arr.top + (arr.height() - ch) / 2f
            val r = Rect(
                (left + xn0 * cw).toInt().coerceAtLeast(arr.left),
                (top + yn0 * ch).toInt().coerceAtLeast(arr.top),
                (left + xn1 * cw).toInt().coerceAtMost(arr.right - 1),
                (top + yn1 * ch).toInt().coerceAtMost(arr.bottom - 1)
            )
            if (r.width() < 16 || r.height() < 16) return@post
            focusRegion = MeteringRectangle(r, MeteringRectangle.METERING_WEIGHT_MAX - 1)
            requestRepeat()
        }
    }

    /** Berhenti mengikuti objek (objek hilang dari layar); area terakhir dilepas setelah 3 detik. */
    fun stopTracking() {
        handler.post {
            if (!trackOn) return@post
            trackOn = false
            if (focusLocked) return@post
            val token = focusToken
            handler.postDelayed({
                if (focusToken == token && !focusLocked && !trackOn) {
                    focusRegion = null
                    aeHold = true
                    requestRepeat()
                }
            }, 3000)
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
        val cw = arr.width() / camZoom()
        val ch = arr.height() / camZoom()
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
            DepthParams(subjectU, subjectV, depthBlur, depthArea, sensorOrientation, wmText())
        else null

    /** Parameter bokeh untuk video Sinematik (null kalau bokeh mati / bukan mode Sinematik). */
    private fun videoDepthParams(): DepthParams? =
        if (depth && vkind == VideoKind.CINEMATIC && Build.VERSION.SDK_INT >= 33)
            DepthParams(subjectU, subjectV, depthBlur, depthArea, sensorOrientation, null)
        else null

    private fun toast(msg: String) = handler.post { Toast.makeText(context, msg, Toast.LENGTH_LONG).show() }

    private fun processDepth(bytes: ByteArray, p: DepthParams?): ByteArray {
        if (p == null) {
            // tanpa bokeh: tetap bersihkan bintik warna
            return stamped(try { Denoise.jpeg(bytes, wmText()) ?: bytes } catch (t: Throwable) { bytes })
        }
        return stamped(try {
            Bokeh.apply(bytes, p) ?: bytes
        } catch (e: Throwable) {
            Log.e(tag, "bokeh", e)
            bytes
        })
    }

    fun toggleRecord() = handler.post { if (recording) stopRecording(true) else startRecording() }

    /** Watermark lama di Denoise/Bokeh/Hdr dimatikan; watermark + filter sekarang digambar PostFx di satu tempat. */
    private fun wmText(): String? = null

    private fun wmLabel(): String =
        if (wmCustom && watermarkName.isNotBlank()) watermarkName
        else Build.MODEL + "  •  " + SimpleDateFormat("d MMM yyyy  HH:mm", Locale.getDefault()).format(Date())

    /** Terapkan filter iPhone + watermark ke JPEG (kalau diaktifkan). */
    private fun stamped(bytes: ByteArray): ByteArray {
        val wm = if (watermark) WmConfig(wmStyle, wmLabel(), wmHeight, wmWidth, wmRound) else null
        if (filter == FilterFx.NONE && wm == null) return bytes
        return PostFx.apply(bytes, filter, wm, wmLabel()) ?: bytes
    }

    /** HDR 3 foto: jepret gelap-normal-terang berurutan, lalu digabung. */
    private fun doHdr(dev: CameraDevice, s: CameraCaptureSession, ir: ImageReader) {
        try {
            synchronized(hdrFrames) { hdrFrames.clear() }
            val reqs = ArrayList<CaptureRequest>()
            for (stops in floatArrayOf(-2f, 0f, 2f)) {
                val b = dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
                b.addTarget(ir.surface)
                applyCommon(b, false, still = true)
                val delta = if (evStep > 0f) (stops / evStep).roundToInt() else 0
                b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, (ev + baseBias(false) + delta).coerceIn(evMin, evMax))
                b.set(CaptureRequest.JPEG_ORIENTATION, sensorOrientation)
                b.set(CaptureRequest.JPEG_QUALITY, 95.toByte())
                reqs += b.build()
            }
            val tok = ++hdrToken
            hdrActive = true
            s.captureBurst(reqs, null, handler)
            handler.postDelayed({
                if (hdrActive && hdrToken == tok) {
                    val left = synchronized(hdrFrames) {
                        val c = ArrayList(hdrFrames); hdrFrames.clear(); hdrActive = false; c
                    }
                    if (left.isNotEmpty()) io.execute { finishHdr(left) }
                }
            }, 7000)
        } catch (e: Exception) {
            hdrActive = false
            Log.e(tag, "doHdr", e)
        }
    }

    private fun finishHdr(frames: List<ByteArray>) {
        val out = try { Hdr.merge(frames, wmText()) } catch (t: Throwable) { Log.e(tag, "hdr merge", t); null }
        saveBytes(stamped(out ?: frames.getOrElse(1) { frames[0] }), "image/jpeg", stamp() + "_HDR.jpg")
    }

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
        if (hdr && rec == null && !torch && imageFmt == ImageFormat.JPEG && !proActive) {
            doHdr(dev, s, ir)
            return
        }
        try {
            val b = dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
            b.addTarget(ir.surface)
            applyCommon(b, false, still = true)
            if (!torch && !proActive) {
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
                // flash dua kali: senter sudah menyala 450 ms sebelum jepret (foto utama terang), mati 400 ms sesudahnya;
                // jeda 0,5 detik, lalu kedipan kedua yang cepat (200 ms). Semuanya masih di dalam klip Live (1,5 detik sesudah jepret)
                if (torch) {
                    handler.postDelayed({ if (torchOn) { torchOn = false; startRepeating() } }, 400)    // kedipan 1 mati
                    handler.postDelayed({ torchOn = true; startRepeating() }, 900)                      // jeda 500 ms, kedipan 2 nyala
                    handler.postDelayed({ torchOn = false; startRepeating() }, 1100)                    // kedipan 2 mati (cepat)
                }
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
        if (front) ultraActive = false
        val mainPick = manager.cameraIdList.firstOrNull {
            manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == wanted
        } ?: return
        if (!front && mainId != mainPick) { mainId = mainPick; detectUltra(mainPick) }
        // ultra-wide fisik: buka kamera logis utama, ultra-wide diambil lewat physicalCameraId di session
        val id = if (!front && ultraActive && !ultraViaLogical) (ultraId ?: mainPick) else mainPick
        val c = manager.getCameraCharacteristics(id)
        chars = c
        sensorOrientation = c.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        cameraId = id
        resetFocusState()
        canFocus = (c.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0) > 0 ||
            (c.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0) > 0
        hasFlash = c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        if (!hasFlash) flash = FlashMode.OFF
        val zr = c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
        camZoomMin = zr?.lower ?: 1f
        camZoomMax = zr?.upper ?: 1f
        if (id == mainPick) {
            if (camZoomMin < 0.99f) ultraId = null   // kamera utama sudah punya 0,5x sendiri
            ultraOk = !front && ultraId != null
            zoomMax = minOf(camZoomMax, 10f)
            zoomMin = if (ultraOk) 0.5f else camZoomMin
            zoom = zoom.coerceIn(zoomMin, zoomMax)
        }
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
        computeSlomo(c)

        // Pro manual
        val capList = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
        val isoR = c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val expR = c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        proOk = CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in capList && isoR != null && expR != null
        if (isoR != null && expR != null) {
            isoMin = isoR.lower; isoMax = minOf(isoR.upper, 6400)
            expMinNs = expR.lower; expMaxNs = minOf(expR.upper, 1_000_000_000L)
            proIso = proIso.coerceIn(isoMin, isoMax)
            proShutterNs = proShutterNs.coerceIn(expMinNs, expMaxNs)
        }
        minFocusDist = c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        wbAvail = (c.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES) ?: IntArray(0)).toList()
        if (!proOk) pro = false
        if (minFocusDist <= 0f) proMf = false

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
                    if (id != mainPick) onUltraOpenFailed()
                }
            }, handler)
        } catch (e: Exception) {
            Log.e(tag, "openCamera", e)
            if (id != mainPick) onUltraOpenFailed()
        }
    }

    /** Panjang fokus setara 35mm (supaya kamera berbeda sensor bisa dibandingkan). */
    private fun eqFocal(c: CameraCharacteristics): Float? {
        val f = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: return null
        val sz = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return null
        val diag = Math.hypot(sz.width.toDouble(), sz.height.toDouble()).toFloat()
        if (diag <= 0f) return null
        return f * 43.27f / diag
    }

    /** Cari kamera ultra-wide di belakang (jauh lebih lebar dari kamera utama). */
    @Volatile private var camReport = ""

    /** Daftar semua kamera yang terlihat oleh aplikasi (untuk diagnosa 0,5×). Tampil di info debug. */
    private fun buildCamReport(): String = try {
        (manager.cameraIdList.toList() + (2..9).map { it.toString() }.filter { it !in manager.cameraIdList }.filter {
            try { manager.getCameraCharacteristics(it); true } catch (_: Exception) { false }
        }).joinToString("\n") { id ->
            val c = manager.getCameraCharacteristics(id)
            val face = if (c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK) "B" else "F"
            val eq = eqFocal(c)?.let { String.format(java.util.Locale.US, "%.0fmm", it) } ?: "?"
            val zr = c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.let { "${it.lower}-${it.upper}" } ?: "-"
            val phys = if (Build.VERSION.SDK_INT >= 28) c.physicalCameraIds.joinToString(",") else ""
            val bc = CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE in
                (c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0))
            val mp = (c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(ImageFormat.JPEG)
                ?.maxOfOrNull { it.width.toLong() * it.height } ?: 0L) / 1_000_000L
            "id$id $face eq=$eq zoom=$zr phys=[$phys] bc=$bc ${mp}MP"
        }
    } catch (e: Exception) { "report error: ${e.message}" }

    private fun detectUltra(mainPick: String) {
        ultraId = null
        ultraViaLogical = false
        ultraPhysIds = emptySet()
        camReport = buildCamReport()
        try {
            val mainChars = manager.getCameraCharacteristics(mainPick)
            val physIds: Set<String> = if (Build.VERSION.SDK_INT >= 28) mainChars.physicalCameraIds else emptySet()
            ultraPhysIds = physIds
            val listed = manager.cameraIdList.toSet()

            // panjang fokus acuan = kamera utama. Kamera logis bisa mencantumkan beberapa lensa,
            // jadi ambil lensa fisik yang paling dekat ke ~26mm setara (kamera utama biasanya begitu).
            val physEq = physIds.mapNotNull { pid ->
                val cc = try { manager.getCameraCharacteristics(pid) } catch (_: Exception) { null }
                cc?.let { eqFocal(it) }?.let { pid to it }
            }.toMap()
            val mainEq = (if (physEq.isNotEmpty()) physEq.values.minByOrNull { abs(it - 26f) } else null)
                ?: eqFocal(mainChars) ?: return

            var best: String? = null
            var bestEq = mainEq * 0.75f
            val cands = LinkedHashSet<String>()
            cands.addAll(listed)
            cands.addAll(physIds)
            for (n in 2..9) cands.add(n.toString())   // coba ID tersembunyi (sebagian ponsel masih mengizinkan)
            for (cid in cands) {
                if (cid == mainPick) continue
                val cc = try { manager.getCameraCharacteristics(cid) } catch (_: Exception) { continue }
                if (cc.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK) continue
                // kamera fisik di dalam kamera logis tidak perlu lolos pemeriksaan kemampuan (ia hanya jadi sumber stream)
                if (cid !in physIds) {
                    val cl = cc.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
                    if (CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE !in cl) continue
                    val jpeg = cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(ImageFormat.JPEG)
                    if (jpeg == null || jpeg.none { it.width.toLong() * it.height >= 4_000_000L }) continue
                }
                val eq = physEq[cid] ?: eqFocal(cc) ?: continue
                if (eq < bestEq) { bestEq = eq; best = cid }
            }
            ultraId = best
            // tidak ada di daftar kamera yang boleh dibuka aplikasi, tapi ada sebagai kamera fisik -> lewat kamera logis
            ultraViaLogical = best != null && best !in listed && best in physIds && Build.VERSION.SDK_INT >= 28
            camReport += "\nultra=$best viaLogical=$ultraViaLogical (utama ${"%.0f".format(Locale.US, mainEq)}mm)"
            Log.i(tag, "ultra-wide: $best viaLogical=$ultraViaLogical (utama ${mainEq}mm)")
        } catch (e: Exception) {
            Log.e(tag, "detectUltra", e)
        }
    }

    /** Ultra-wide gagal dibuka langsung: coba lewat kamera logis (physicalCameraId), kalau sudah dicoba matikan 0,5x. */
    private fun onUltraOpenFailed() {
        val u = ultraId
        if (u != null && !ultraViaLogical && u in ultraPhysIds && Build.VERSION.SDK_INT >= 28) {
            ultraViaLogical = true
            handler.post { closeCamera(); openCamera() }
        } else {
            fallbackFromUltra()
        }
    }

    /** Kamera ultra-wide gagal dibuka: matikan 0,5x dan kembali ke kamera utama. */
    private fun fallbackFromUltra() {
        ultraId = null
        ultraViaLogical = false
        ultraOk = false
        ultraActive = false
        zoomMin = 1f
        zoom = 1f
        handler.post { closeCamera(); openCamera() }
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
        vSizes = sizes.map { it.width to it.height }.toSet()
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

    /** Slo-Mo: cari ukuran + rentang fps high-speed yang didukung kamera (120 / 240). */
    private fun computeSlomo(c: CameraCharacteristics) {
        val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val capList = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
        val out = HashMap<Int, Pair<Size, Range<Int>>>()
        if (map != null && CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO in capList) {
            try {
                val sizes = map.highSpeedVideoSizes.filter { it.width <= 1920 }.sortedByDescending { it.width * it.height }
                for (f in listOf(120, 240)) {
                    for (sz in sizes) {
                        val ranges = map.getHighSpeedVideoFpsRangesFor(sz)
                        val r = ranges.firstOrNull { it.lower == f && it.upper == f } ?: ranges.firstOrNull { it.upper == f }
                        if (r != null) { out[f] = sz to r; break }
                    }
                }
            } catch (e: Exception) { Log.e(tag, "slomo caps", e) }
        }
        hsMap = out
        slomoOptions = out.keys.sorted()
        if (slomoOptions.isNotEmpty() && slomoFps !in slomoOptions) slomoFps = slomoOptions.first()
        if (slomoOptions.isEmpty() && vkind == VideoKind.SLOMO) vkind = VideoKind.NORMAL
    }

    private fun cineRange(): Range<Int>? = aeRanges.firstOrNull { it.lower == 24 && it.upper == 24 }
    private fun cineFps(): Int = if (cineRange() != null) 24 else 30

    private fun fpsRange(f: Int): Range<Int>? =
        aeRanges.firstOrNull { it.lower == f && it.upper == f }
            ?: aeRanges.filter { it.upper == f }.minByOrNull { it.lower }

    /** Rentang fps selebar mungkin (min 10) supaya exposure bisa lebih lama di tempat gelap. */
    private fun lowLightRange(f: Int): Range<Int>? =
        aeRanges.filter { it.upper == f && it.lower >= (if (front) 8 else 10) }.minByOrNull { it.lower } ?: fpsRange(f)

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

    private fun pickVideoPreview(map: StreamConfigurationMap): Size {
        val rf = vratioEff.rw.toFloat() / vratioEff.rh
        return map.getOutputSizes(SurfaceTexture::class.java)
            .filter { it.width <= 1920 }
            .sortedWith(compareBy<Size>({ (abs(it.width.toFloat() / it.height - rf) / 0.02f).toInt() }, { -(it.width.toLong() * it.height) }))
            .firstOrNull() ?: pickPreview(map, 16f / 9f, 1920)
    }

    private fun startSession() {
        val dev = device ?: return
        val st = texture ?: return
        val c = chars ?: return
        // ultra-wide lewat kamera logis: ukuran stream harus dari kamera FISIK-nya (ukuran logis bisa tidak cocok -> gambar di-scale/kurang bersih)
        val physMap = if (usePhysical) try {
            manager.getCameraCharacteristics(ultraId!!).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        } catch (_: Exception) { null } else null
        val map = physMap ?: c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return
        closeSession()
        resetFocusState()
        val myGen = gen

        val pSize: Size
        var liveSurface: Surface? = null
        var hs: Pair<Size, Range<Int>>? = null
        if (mode == CamMode.VIDEO) {
            hs = if (vkind == VideoKind.SLOMO) hsMap[slomoFps] else null
            hsRange = hs?.second
            pSize = hs?.first ?: pickVideoPreview(map)
            try { prepareRecorder() } catch (e: Exception) {
                Log.e(tag, "prepareRecorder gagal", e); releaseRecorder(); return
            }
        } else {
            val ratio = if (aspect169) 16f / 9f else 4f / 3f
            imageFmt = if (heic && heicOk) ImageFormat.HEIC else ImageFormat.JPEG
            val allStills = map.getOutputSizes(imageFmt)
            // ultra-wide: sensornya kecil, jadi batasi ke <= 16 MP (mode binning) supaya tidak berbintik
            val stills = if (ultraActive && !front)
                allStills.filter { it.width.toLong() * it.height <= 16_000_000L }.ifEmpty { allStills.toList() }.toTypedArray()
            else allStills
            val pick = stills.filter { abs(it.width.toFloat() / it.height - ratio) < 0.02f }
                .maxByOrNull { it.width.toLong() * it.height }
                ?: stills.maxByOrNull { it.width.toLong() * it.height }!!
            imageReader = ImageReader.newInstance(pick.width, pick.height, imageFmt, 3).apply {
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
        sessionInfo = "mode=$mode  preview ${pSize.width}x${pSize.height}  " +
            (if (mode == CamMode.PHOTO) "foto ${imageReader?.width}x${imageReader?.height}" + (if (liveRec != null) "  live" else "") + (if (aspect169) "  16:9" else "  4:3") else "video") +
            "  front=$front"
        val ps = Surface(st)
        previewSurface = ps
        if (hs != null) { startHighSpeedSession(dev, ps, recorder!!.surface, myGen); return }

        val phys = usePhysical
        fun cfg(sf: Surface) = OutputConfiguration(sf).also { if (phys) it.setPhysicalCameraId(ultraId) }
        val outs = ArrayList<OutputConfiguration>()
        outs += cfg(ps)
        outs += cfg(if (mode == CamMode.VIDEO) recorder!!.surface else imageReader!!.surface)
        liveSurface?.let { outs += cfg(it) }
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
                        if (myGen == gen && phys && liveRec == null) { fallbackFromUltra(); return }   // ponsel tidak mengizinkan stream ultra-wide fisik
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

    private fun startHighSpeedSession(dev: CameraDevice, ps: Surface, rs: Surface, myGen: Int) {
        try {
            dev.createConstrainedHighSpeedCaptureSession(listOf(ps, rs), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    if (myGen != gen) { s.close(); return }
                    session = s
                    startRepeating()
                }
                override fun onConfigureFailed(s: CameraCaptureSession) {
                    Log.e(tag, "Slo-mo tidak didukung perangkat")
                    if (myGen == gen) { vkind = VideoKind.NORMAL; startSession() }
                }
            }, handler)
        } catch (e: Exception) {
            Log.e(tag, "slomo session", e)
            vkind = VideoKind.NORMAL
            startSession()
        }
    }

    private fun startRepeatingHs(dev: CameraDevice, s: CameraConstrainedHighSpeedCaptureSession, ps: Surface) {
        try {
            val b = dev.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
            b.addTarget(ps)
            recorder?.surface?.let { b.addTarget(it) }
            hsRange?.let { b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
            val afModes = chars?.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: IntArray(0)
            if (CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO in afModes) {
                b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
            }
            b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, ev.coerceIn(evMin, evMax))
            s.setRepeatingBurst(s.createHighSpeedRequestList(b.build()), null, handler)
        } catch (e: Exception) {
            Log.e(tag, "startRepeatingHs", e)
        }
    }

    /** Kamera depan diberi bias +0,67 EV (tidak tampil di UI) karena sensornya kecil dan cenderung gelap. */
    private fun baseBias(video: Boolean): Int = when {
        evStep <= 0f -> 0
        front -> ((if (video) 1.33f else 0.67f) / evStep).roundToInt()
        video -> (0.67f / evStep).roundToInt()      // video kamera belakang: +0,67 EV supaya tidak segelap foto
        else -> 0
    }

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
            if (aeHold && (c?.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0) > 0) b.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(r))
        }
        if (aeLockOn && c?.get(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE) == true) {
            b.set(CaptureRequest.CONTROL_AE_LOCK, true)
        }

        b.set(CaptureRequest.CONTROL_ZOOM_RATIO, camZoom())
        // koreksi distorsi lensa (garis lengkung di tepi gambar, terutama lensa lebar); hanya kalau perangkat mendukung
        val dcModes = c?.get(CameraCharacteristics.DISTORTION_CORRECTION_AVAILABLE_MODES) ?: IntArray(0)
        val dcWant = if (still) CaptureRequest.DISTORTION_CORRECTION_MODE_HIGH_QUALITY else CaptureRequest.DISTORTION_CORRECTION_MODE_FAST
        when {
            dcWant in dcModes -> b.set(CaptureRequest.DISTORTION_CORRECTION_MODE, dcWant)
            CaptureRequest.DISTORTION_CORRECTION_MODE_FAST in dcModes -> b.set(CaptureRequest.DISTORTION_CORRECTION_MODE, CaptureRequest.DISTORTION_CORRECTION_MODE_FAST)
        }
        b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, (ev + baseBias(video)).coerceIn(evMin, evMax))
        effects.getOrNull(styleIdx)?.let { b.set(CaptureRequest.CONTROL_EFFECT_MODE, it) }
        if (night && nightOk && !video && !proActive) {
            b.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_USE_SCENE_MODE)
            b.set(CaptureRequest.CONTROL_SCENE_MODE, CaptureRequest.CONTROL_SCENE_MODE_NIGHT)
        }
        b.set(
            CaptureRequest.FLASH_MODE,
            if ((video && flash == FlashMode.ON) || torchOn) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF
        )

        // deteksi wajah supaya subjek blur mengikuti wajah secara otomatis
        if (!still) {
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

        if (still) {
            // buang piksel panas (titik terang acak) dan kurangi penajaman berlebih yang memperkuat bintik
            val hp = c?.get(CameraCharacteristics.HOT_PIXEL_AVAILABLE_HOT_PIXEL_MODES) ?: IntArray(0)
            if (CaptureRequest.HOT_PIXEL_MODE_HIGH_QUALITY in hp) {
                b.set(CaptureRequest.HOT_PIXEL_MODE, CaptureRequest.HOT_PIXEL_MODE_HIGH_QUALITY)
            }
            val em = c?.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES) ?: IntArray(0)
            val wide = ultraActive && !front
            if (wide && CaptureRequest.EDGE_MODE_OFF in em) {
                // ultra-wide: penajaman memperkuat bintik, matikan
                b.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_OFF)
            } else if (CaptureRequest.EDGE_MODE_FAST in em) {
                b.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_FAST)
            }
            // ultra-wide: izinkan exposure lebih lama (fps minimum rendah) supaya ISO tidak setinggi itu
            if (wide && !proActive) previewRange()?.let { b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
        }

        // Pro manual: ISO, shutter, fokus, white balance dikunci manual
        if (proActive && !video) {
            b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            b.set(CaptureRequest.SENSOR_SENSITIVITY, proIso.coerceIn(isoMin, isoMax))
            b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, proShutterNs.coerceIn(expMinNs, expMaxNs))
            if (proMf && minFocusDist > 0f) {
                b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                b.set(CaptureRequest.LENS_FOCUS_DISTANCE, proFocus.coerceIn(0f, minFocusDist))
            }
            WB_MODES.getOrNull(proWb)?.let { m ->
                if (m in wbAvail) b.set(CaptureRequest.CONTROL_AWB_MODE, m)
            }
        }

        // Stabilisasi: video pakai EIS kalau ada, selain itu OIS; foto pakai OIS
        // Sinematik: STABIL mati = OIS saja (frame tidak dipotong); STABIL nyala = EIS (lebih stabil tapi frame terpotong/zoom)
        val cine = video && vkind == VideoKind.CINEMATIC
        if (stab || cine) {
            val vs = c?.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES) ?: IntArray(0)
            val os = c?.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION) ?: IntArray(0)
            if (video && stab && CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON in vs) {
                b.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON)
            } else if (CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON in os) {
                b.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON)
            }
        }
    }

    private fun startRepeating() {
        val dev = device ?: return
        val s = session ?: return
        val ps = previewSurface ?: return
        if (s is CameraConstrainedHighSpeedCaptureSession) { startRepeatingHs(dev, s, ps); return }
        try {
            val video = mode == CamMode.VIDEO
            val b = dev.createCaptureRequest(if (video) CameraDevice.TEMPLATE_RECORD else CameraDevice.TEMPLATE_PREVIEW)
            b.addTarget(ps)
            if (video) recorder?.surface?.let { b.addTarget(it) }
            else liveRec?.surface?.let { b.addTarget(it) }
            applyCommon(b, video)
            val range = when {
                video && vkind == VideoKind.CINEMATIC -> cineRange() ?: lowLightRange(30)
                video -> if (fps == 30) (previewRange() ?: lowLightRange(fps)) else lowLightRange(fps)
                liveRec != null -> liveRange()
                else -> previewRange()
            }
            range?.let { b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
            // flash AUTO: AE harus melaporkan "perlu flash" supaya Live Photo tahu kapan senter dinyalakan
            if (!video && flash == FlashMode.AUTO && hasFlash && !proActive && !torchOn) {
                b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH)
            }
            // senter (torch) diabaikan kalau AE sedang AUTO_FLASH / ALWAYS_FLASH, jadi saat torch dipakai paksa AE biasa
            if (!video && torchOn && !proActive) {
                b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            }
            // Low Light Boost (Android 15+, hanya di perangkat yang mendukung; nilai 6)
            if (flash == FlashMode.OFF && !proActive &&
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
        val timeFx = vkind == VideoKind.SLOMO || vkind == VideoKind.TIMELAPSE
        val effFps = if (vkind == VideoKind.CINEMATIC) cineFps() else fps
        val hsPick = if (vkind == VideoKind.SLOMO) hsMap[slomoFps] else null
        val vsz = videoSize(res, vratioEff)
        val vw = hsPick?.first?.width ?: vsz.first
        val vh = hsPick?.first?.height ?: vsz.second
        val hevc = !timeFx && pickCodec(res, effFps) == MediaFormat.MIMETYPE_VIDEO_HEVC
        // slo-mo & time-lapse tidak merekam suara
        val audio = !timeFx && ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val bitrate = when {
            hsPick != null -> if (vw * vh > 1280 * 720) 40_000_000 else 24_000_000
            vkind == VideoKind.TIMELAPSE -> (res.mbps * 1_000_000L).toInt()
            else -> (res.mbps * 1_000_000L * (if (effFps >= 60) 3 else 2) / 2).toInt()
        }

        @Suppress("DEPRECATION")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
        if (audio) r.setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
        r.setVideoSource(MediaRecorder.VideoSource.SURFACE)
        r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        r.setOutputFile(f.absolutePath)
        r.setVideoEncodingBitRate(bitrate)
        r.setVideoFrameRate(if (timeFx) 30 else effFps)
        if (hsPick != null) r.setCaptureRate(slomoFps.toDouble())
        else if (vkind == VideoKind.TIMELAPSE) r.setCaptureRate(30.0 / lapseSpeed)
        r.setVideoSize(vw, vh)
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
        // ambil parameter bokeh SEKARANG (sebelum sesi di-restart / mode berubah)
        val cine = if (ok && f != null) videoDepthParams() else null
        if (ok && f != null && cine == null && vkind == VideoKind.CINEMATIC) {
            toast("Bokeh video TIDAK diproses: bokeh=" + (if (depth) "ON" else "OFF") + ", Android=" + Build.VERSION.SDK_INT + " (butuh 33+)")
        }
        if (ok && f != null) io.execute { if (cine != null) saveCinematic(f, cine) else saveVideo(f) } else f?.delete()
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
        if (hdrActive) {
            var toMerge: List<ByteArray>? = null
            synchronized(hdrFrames) {
                hdrFrames.add(bytes)
                if (hdrFrames.size >= 3) { toMerge = ArrayList(hdrFrames); hdrFrames.clear(); hdrActive = false }
            }
            toMerge?.let { frames -> io.execute { finishHdr(frames) } }
            return
        }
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

    /**
     * Video Sinematik: video asli LANGSUNG disimpan ke galeri (supaya tidak pernah hilang),
     * lalu bokeh diproses di thread terpisah. Kalau berhasil, versi bokeh disimpan dan yang asli dihapus.
     */
    private fun saveCinematic(f: File, p: DepthParams) {
        val orig = saveVideo(f, keep = true)
        cineIo.execute {
            synchronized(this) { cineJobs++; cineBusy = true }
            toast("Memproses bokeh sinematik… jangan tutup aplikasi")
            cineProgress = 0
            // jaga CPU tetap hidup selama proses (perlu izin WAKE_LOCK di AndroidManifest; kalau tidak ada, dilewati)
            val wl = try {
                (context.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager)
                    .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "jordicam:cine")
                    .apply { acquire(20 * 60_000L) }
            } catch (t: Throwable) { null }
            val deadline = SystemClock.elapsedRealtime() + 15 * 60_000L   // batas waktu 15 menit
            val out = try {
                CineBokeh.process(
                    f, p,
                    isCancelled = { SystemClock.elapsedRealtime() > deadline },
                    onProgress = { fr -> cineProgress = (fr * 100f).toInt().coerceIn(0, 100) }
                )
            } catch (t: Throwable) {
                Log.e(tag, "cinebokeh", t); null
            }
            if (out != null) {
                toast("Bokeh sinematik selesai (" + CineBokeh.lastInfo + ")")
                val uri = saveVideo(out)
                if (uri != null && orig != null) {
                    try { context.contentResolver.delete(orig, null, null) } catch (t: Throwable) { Log.e(tag, "hapus asli", t) }
                }
            } else {
                Log.e(tag, "cinebokeh gagal: " + CineBokeh.lastError)
                toast("Bokeh video gagal: " + CineBokeh.lastError)
            }
            f.delete()
            try { wl?.release() } catch (_: Throwable) {}
            synchronized(this) { cineJobs--; cineBusy = cineJobs > 0; if (cineJobs <= 0) cineProgress = -1 }
        }
    }

    private fun saveVideo(f: File, keep: Boolean = false): Uri? {
        val cv = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "${stamp()}.mp4")
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/JordiCam")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv)
        if (uri == null) { if (!keep) f.delete(); return null }
        resolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } }
        cv.clear(); cv.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(uri, cv, null, null)
        if (!keep) f.delete()
        publish(uri, "video/mp4")
        return uri
    }

    private fun publish(uri: Uri, mime: String) {
        lastUri = uri
        lastMime = mime
        val bmp = try { context.contentResolver.loadThumbnail(uri, Size(240, 240), null) } catch (_: Exception) { null }
        if (bmp != null) thumb = bmp
    }
}
