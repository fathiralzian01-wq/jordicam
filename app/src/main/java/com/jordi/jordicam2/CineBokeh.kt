package com.jordi.jordicam2

import android.graphics.Bitmap
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.os.Build
import android.util.Log
import android.view.Surface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.SegmentationMask
import com.google.mlkit.vision.segmentation.Segmenter
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenter
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Bokeh untuk VIDEO Sinematik (dipanggil SETELAH rekaman selesai).
 *
 * Kenapa perlu: bokeh di preview hanya RenderEffect pada TextureView, sedangkan MediaRecorder
 * menerima frame mentah dari Camera2. Jadi file video harus diproses ulang:
 *
 *   MediaExtractor -> MediaCodec (decoder) -> YUV->RGB + putar tegak
 *     -> ML Kit Selfie Segmentation (STREAM_MODE, tiap SEG_EVERY frame, dihaluskan antar-frame)
 *     -> blur latar bermasker (warna orang tidak bocor)
 *     -> OpenGL: campur frame tajam + frame blur memakai topeng
 *     -> MediaCodec (encoder, input Surface, timestamp asli) -> MediaMuxer (+ audio disalin mentah)
 *
 * Hasil: video tegak (tanpa orientation hint), maksimal MAX_LONG_SIDE di sisi panjang.
 * Kalau gagal di tahap mana pun, [process] mengembalikan null -> pakai video asli.
 *
 * Perlu API 23+ (KEY_ROTATION). Tidak butuh dependency tambahan.
 */
object CineBokeh {
    private const val TAG = "CineBokeh"

    /** Alasan kegagalan terakhir (ditampilkan di toast oleh CameraEngine). */
    @Volatile var lastError: String = ""

    /** Info singkat hasil proses (berapa frame yang berhasil dideteksi AI). */
    @Volatile var lastInfo: String = ""

    /** Sisi panjang maksimal video hasil. 1920 = 1080p. Naikkan (mis. 2560) kalau HP kuat, tapi proses makin lama. */
    internal const val MAX_LONG_SIDE = 1280
    /** Lebar gambar kecil untuk blur + topeng. Makin besar makin halus tepinya, tapi makin lambat. */
    internal const val BLUR_W = 480
    /** Lebar gambar yang dikirim ke ML Kit. */
    internal const val SEG_W = 256
    /** Segmentasi dijalankan tiap N frame. */
    internal const val SEG_EVERY = 4
    /** Kehalusan topeng antar-segmentasi (0..1, kecil = lebih halus tapi sedikit tertinggal). */
    internal const val MASK_EMA = 0.5f
    internal const val TIMEOUT_US = 10_000L

    /**
     * @param src video hasil rekam (belum diberi bokeh)
     * @param p   pengaturan bokeh (u, v, blur, area, orientation dipakai; watermark diabaikan)
     * @return file mp4 baru di folder yang sama dengan [src], atau null kalau gagal / dibatalkan.
     *         Pemanggil yang menghapus [src].
     *
     * Blocking dan berat: panggil dari thread background (io executor).
     */
    fun process(
        src: File,
        p: DepthParams,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): File? {
        lastError = ""
        lastInfo = ""
        if (Build.VERSION.SDK_INT < 23) {
            lastError = "Android < 6"
            return null
        }
        val out = File(src.parentFile, "cine_${System.currentTimeMillis()}.mp4")
        val ok = try {
            Pipeline(src, out, p, isCancelled, onProgress).run()
        } catch (t: Throwable) {
            Log.e(TAG, "process gagal", t)
            lastError = t.javaClass.simpleName + ": " + (t.message ?: "")
            false
        }
        if (!ok) {
            out.delete()
            if (lastError.isEmpty()) lastError = "dibatalkan (timeout) atau track video tidak ada"
        }
        return if (ok) out else null
    }

    // =====================================================================================
    //  Pipeline
    // =====================================================================================

    private class Pipeline(
        val src: File,
        val out: File,
        val p: DepthParams,
        val isCancelled: () -> Boolean,
        val onProgress: (Float) -> Unit
    ) {
        private var rot = 0
        private var W = 0           // lebar output (tegak)
        private var H = 0
        private var bw = 0          // lebar gambar kecil untuk blur
        private var bh = 0
        private var segH = 0
        private var blurR = 1
        private var durationUs = 0L

        private var sharp = IntArray(0)      // frame penuh, ARGB
        private var small = IntArray(0)      // frame kecil, ARGB
        private var segPx = IntArray(0)
        private var blurOut = IntArray(0)    // rgb = latar diburamkan, alpha = seberapa "latar" (255 = latar)
        private var fg = FloatArray(0)       // 1 = orang, 0 = latar
        private var maskEma = FloatArray(0)
        private var ellipse = FloatArray(0)
        private var cr = FloatArray(0)
        private var cg = FloatArray(0)
        private var cb = FloatArray(0)
        private var cw = FloatArray(0)
        private var haveMask = false
        private var frameIdx = 0

        private var yArr = ByteArray(0)
        private var uArr = ByteArray(0)
        private var vArr = ByteArray(0)
        private var colU = IntArray(0)
        private var rowU = IntArray(0)
        private var mapped = false

        private var seg: Segmenter? = null
        private var subj: SubjectSegmenter? = null
        private var subjFails = 0
        private var aiHits = 0
        private var aiTotal = 0
        private var gl: GlOut? = null

        fun run(): Boolean {
            val ex = MediaExtractor()
            val exA = MediaExtractor()
            var decoder: MediaCodec? = null
            var encoder: MediaCodec? = null
            var muxer: MediaMuxer? = null
            var muxStarted = false
            try {
                ex.setDataSource(src.absolutePath)
                exA.setDataSource(src.absolutePath)
                var vT = -1
                var aT = -1
                for (i in 0 until ex.trackCount) {
                    val m = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                    if (vT < 0 && m.startsWith("video/")) vT = i
                    else if (aT < 0 && m.startsWith("audio/")) aT = i
                }
                if (vT < 0) return false
                val vf = ex.getTrackFormat(vT)
                ex.selectTrack(vT)

                val mime = vf.getString(MediaFormat.KEY_MIME) ?: return false
                val inW = vf.getInteger(MediaFormat.KEY_WIDTH)
                val inH = vf.getInteger(MediaFormat.KEY_HEIGHT)
                rot = if (vf.containsKey(MediaFormat.KEY_ROTATION)) vf.getInteger(MediaFormat.KEY_ROTATION) else p.orientation
                rot = ((rot % 360) + 360) % 360
                durationUs = if (vf.containsKey(MediaFormat.KEY_DURATION)) vf.getLong(MediaFormat.KEY_DURATION) else 0L
                val fps = try { vf.getInteger(MediaFormat.KEY_FRAME_RATE) } catch (_: Exception) { 30 }
                val srcBitrate = try { vf.getInteger(MediaFormat.KEY_BIT_RATE) } catch (_: Exception) { 12_000_000 }

                val upW = if (rot == 90 || rot == 270) inH else inW
                val upH = if (rot == 90 || rot == 270) inW else inH
                val scale = min(1f, MAX_LONG_SIDE.toFloat() / max(upW, upH))
                W = (((upW * scale).roundToInt()) / 2 * 2).coerceAtLeast(2)
                H = (((upH * scale).roundToInt()) / 2 * 2).coerceAtLeast(2)
                bw = min(BLUR_W, W)
                bh = (H * bw / W.toFloat()).roundToInt().coerceAtLeast(1)
                segH = (SEG_W * H / W.toFloat()).roundToInt().coerceAtLeast(1)
                blurR = max(1, (p.blur * 0.03f * bw).roundToInt())
                allocate()

                // ---- encoder (input lewat Surface) ----
                val bitrate = srcBitrate.coerceIn(6_000_000, 40_000_000)
                val ef = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, W, H).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                    setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                }
                val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                encoder = enc
                enc.configure(ef, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                val inSurface = enc.createInputSurface()
                enc.start()
                gl = GlOut(inSurface, W, H, bw, bh)

                // ---- decoder (output ByteBuffer/Image YUV) ----
                val dec = MediaCodec.createDecoderByType(mime)
                decoder = dec
                dec.configure(vf, null, null, 0)
                dec.start()

                // ---- segmenter ----
                seg = try {
                    Segmentation.getClient(
                        SelfieSegmenterOptions.Builder()
                            .setDetectorMode(SelfieSegmenterOptions.STREAM_MODE)
                            .build()
                    )
                } catch (_: Throwable) { null }

                subj = try {
                    SubjectSegmentation.getClient(
                        SubjectSegmenterOptions.Builder().enableForegroundConfidenceMask().build()
                    )
                } catch (_: Throwable) { null }

                val mux = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                muxer = mux
                mux.setOrientationHint(0)       // frame sudah kita putar tegak

                var vIdx = -1
                var aIdx = -1
                val einfo = MediaCodec.BufferInfo()

                /** Ambil hasil encoder ke muxer. true kalau sudah EOS. */
                fun drain(wait: Boolean): Boolean {
                    while (true) {
                        val i = enc.dequeueOutputBuffer(einfo, if (wait) TIMEOUT_US else 0L)
                        when {
                            i == MediaCodec.INFO_TRY_AGAIN_LATER -> return false
                            i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                vIdx = mux.addTrack(enc.outputFormat)
                                if (aT >= 0) aIdx = mux.addTrack(exA.getTrackFormat(aT))
                                mux.start()
                                muxStarted = true
                            }
                            i >= 0 -> {
                                val buf = enc.getOutputBuffer(i)
                                if (einfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) einfo.size = 0
                                if (buf != null && einfo.size > 0 && muxStarted) {
                                    buf.position(einfo.offset)
                                    buf.limit(einfo.offset + einfo.size)
                                    mux.writeSampleData(vIdx, buf, einfo)
                                }
                                enc.releaseOutputBuffer(i, false)
                                if (einfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return true
                            }
                        }
                    }
                }

                // ---- loop utama ----
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var decDone = false
                var encDone = false
                while (!encDone) {
                    if (isCancelled()) return false

                    if (!inputDone) {
                        val ii = dec.dequeueInputBuffer(TIMEOUT_US)
                        if (ii >= 0) {
                            val ib = dec.getInputBuffer(ii)!!
                            val n = ex.readSampleData(ib, 0)
                            if (n < 0) {
                                dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                dec.queueInputBuffer(ii, 0, n, ex.sampleTime, 0)
                                ex.advance()
                            }
                        }
                    }

                    if (!decDone) {
                        val oi = dec.dequeueOutputBuffer(info, TIMEOUT_US)
                        if (oi >= 0) {
                            if (info.size > 0) {
                                val img = dec.getOutputImage(oi)
                                if (img != null) {
                                    try { renderFrame(img, info.presentationTimeUs) } finally { img.close() }
                                }
                            }
                            dec.releaseOutputBuffer(oi, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                                decDone = true
                                enc.signalEndOfInputStream()
                            }
                        }
                    }

                    encDone = drain(decDone)
                }

                if (!muxStarted) return false

                // ---- audio: salin mentah, tanpa re-encode ----
                if (aT >= 0 && aIdx >= 0) {
                    exA.selectTrack(aT)
                    val ab = ByteBuffer.allocate(1 shl 20)
                    val ai = MediaCodec.BufferInfo()
                    while (true) {
                        val n = exA.readSampleData(ab, 0)
                        if (n < 0) break
                        ai.set(0, n, exA.sampleTime, exA.sampleFlags)
                        mux.writeSampleData(aIdx, ab, ai)
                        exA.advance()
                    }
                }

                mux.stop()
                muxStarted = false
                onProgress(1f)
                lastInfo = "AI " + aiHits + "/" + aiTotal
                return true
            } finally {
                try { decoder?.stop() } catch (_: Throwable) {}
                try { decoder?.release() } catch (_: Throwable) {}
                try { encoder?.stop() } catch (_: Throwable) {}
                try { encoder?.release() } catch (_: Throwable) {}
                try { gl?.release() } catch (_: Throwable) {}
                try { if (muxStarted) muxer?.stop() } catch (_: Throwable) {}
                try { muxer?.release() } catch (_: Throwable) {}
                try { seg?.close() } catch (_: Throwable) {}
                try { subj?.close() } catch (_: Throwable) {}
                try { ex.release() } catch (_: Throwable) {}
                try { exA.release() } catch (_: Throwable) {}
            }
        }

        private fun allocate() {
            sharp = IntArray(W * H)
            small = IntArray(bw * bh)
            segPx = IntArray(SEG_W * segH)
            blurOut = IntArray(bw * bh)
            fg = FloatArray(bw * bh)
            maskEma = FloatArray(bw * bh)
            ellipse = FloatArray(bw * bh)
            cr = FloatArray(bw * bh)
            cg = FloatArray(bw * bh)
            cb = FloatArray(bw * bh)
            cw = FloatArray(bw * bh)
            buildEllipse()
        }

        /** Cadangan kalau AI tidak menemukan orang: elips tajam di sekitar titik pilihan (sama seperti foto). */
        private fun buildEllipse() {
            val cx = p.u * bw
            val cy = p.v * bh
            val rx = bw * (0.10f + 0.25f * p.area) * 1.5f
            val ry = rx * 1.25f
            for (y in 0 until bh) {
                val dy = (y - cy) / ry
                for (x in 0 until bw) {
                    val dx = (x - cx) / rx
                    val t = sqrt(dx * dx + dy * dy)
                    ellipse[y * bw + x] = 1f - smooth(t, 0.62f, 1f)
                }
            }
        }

        // ---------------------------------------------------------------------------------
        //  Satu frame
        // ---------------------------------------------------------------------------------

        private fun renderFrame(img: Image, ptsUs: Long) {
            yuvToArgb(img)

            sample(sharp, W, H, small, bw, bh)

            if (frameIdx % SEG_EVERY == 0) updateMask()
            frameIdx++

            maskedBlur()
            gl!!.draw(sharp, blurOut, ptsUs * 1000L)

            if (durationUs > 0) onProgress((ptsUs.toFloat() / durationUs).coerceIn(0f, 0.99f))
        }

        /** Decoder YUV420 -> ARGB di ukuran output (W x H), sekalian diputar tegak dan diperkecil. */
        private fun yuvToArgb(img: Image) {
            val crop = img.cropRect
            val srcW = crop.width()
            val srcH = crop.height()
            if (!mapped) buildMap(srcW, srcH)

            val pl = img.planes
            yArr = fill(yArr, pl[0].buffer)
            uArr = fill(uArr, pl[1].buffer)
            vArr = fill(vArr, pl[2].buffer)
            val yRs = pl[0].rowStride; val yPs = pl[0].pixelStride
            val uRs = pl[1].rowStride; val uPs = pl[1].pixelStride
            val vRs = pl[2].rowStride; val vPs = pl[2].pixelStride
            val ox = crop.left
            val oy = crop.top

            var o = 0
            for (y in 0 until H) {
                val yu = rowU[y]
                for (x in 0 until W) {
                    val xu = colU[x]
                    val sx = when (rot) { 0 -> xu; 90 -> yu; 180 -> srcW - 1 - xu; else -> srcW - 1 - yu }
                    val sy = when (rot) { 0 -> yu; 90 -> srcH - 1 - xu; 180 -> srcH - 1 - yu; else -> xu }
                    val cx = sx + ox
                    val cy = sy + oy
                    val yy = (yArr[cy * yRs + cx * yPs].toInt() and 0xFF) - 16
                    val u = (uArr[(cy shr 1) * uRs + (cx shr 1) * uPs].toInt() and 0xFF) - 128
                    val v = (vArr[(cy shr 1) * vRs + (cx shr 1) * vPs].toInt() and 0xFF) - 128
                    // BT.709 limited range
                    val c = 298 * yy + 128
                    var r = (c + 459 * v) shr 8
                    var g = (c - 55 * u - 136 * v) shr 8
                    var b = (c + 541 * u) shr 8
                    if (r < 0) r = 0 else if (r > 255) r = 255
                    if (g < 0) g = 0 else if (g > 255) g = 255
                    if (b < 0) b = 0 else if (b > 255) b = 255
                    sharp[o++] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
        }

        private fun buildMap(srcW: Int, srcH: Int) {
            val upW = if (rot == 90 || rot == 270) srcH else srcW
            val upH = if (rot == 90 || rot == 270) srcW else srcH
            colU = IntArray(W) { (((it + 0.5f) * upW / W).toInt()).coerceIn(0, upW - 1) }
            rowU = IntArray(H) { (((it + 0.5f) * upH / H).toInt()).coerceIn(0, upH - 1) }
            mapped = true
        }

        private fun fill(arr: ByteArray, b: ByteBuffer): ByteArray {
            val n = b.remaining()
            val a = if (arr.size >= n) arr else ByteArray(n)
            b.get(a, 0, n)
            return a
        }

        /** Ambil sampel (nearest) dari src ke dst yang lebih kecil. */
        private fun sample(s: IntArray, sw: Int, sh: Int, d: IntArray, dw: Int, dh: Int) {
            for (y in 0 until dh) {
                val row = min(sh - 1, (y * 2 + 1) * sh / (dh * 2)) * sw
                val o = y * dw
                for (x in 0 until dw) {
                    d[o + x] = s[row + min(sw - 1, (x * 2 + 1) * sw / (dw * 2))]
                }
            }
        }

        // ---------------------------------------------------------------------------------
        //  Topeng orang (AI) + penghalusan antar-frame
        // ---------------------------------------------------------------------------------

        private fun updateMask() {
            sample(sharp, W, H, segPx, SEG_W, segH)
            val bmp = Bitmap.createBitmap(segPx, SEG_W, segH, Bitmap.Config.ARGB_8888)
            val raw = try { segment(bmp) } finally { bmp.recycle() }
            aiTotal++
            if (raw != null) aiHits++
            val target = raw ?: ellipse
            if (!haveMask) {
                System.arraycopy(target, 0, maskEma, 0, maskEma.size)
                haveMask = true
            } else {
                for (i in maskEma.indices) maskEma[i] += (target[i] - maskEma[i]) * MASK_EMA
            }
            for (i in fg.indices) fg[i] = smooth(maskEma[i], 0.3f, 0.7f)
            Bokeh.boxBlurF(fg, bw, bh, 1)
        }

        /** Hasil ML Kit dalam ukuran bw x bh, atau null kalau tidak ada orang yang jelas. */
        private fun segment(bmp: Bitmap): FloatArray? = segmentSubject(bmp) ?: segmentSelfie(bmp)

        /** AI 1: Subject Segmentation (objek apa pun, sama seperti foto). */
        private fun segmentSubject(bmp: Bitmap): FloatArray? {
            val s = subj ?: return null
            return try {
                val ref = AtomicReference<FloatBuffer?>(null)
                val latch = CountDownLatch(1)
                s.process(InputImage.fromBitmap(bmp, 0))
                    .addOnSuccessListener { r -> ref.set(r.foregroundConfidenceMask); latch.countDown() }
                    .addOnFailureListener { latch.countDown() }
                val done = latch.await(5, TimeUnit.SECONDS)
                val buf = ref.get()
                if (!done || buf == null) {
                    subjFails++
                    if (subjFails >= 3) subj = null     // model tidak tersedia -> berhenti mencoba
                    return null
                }
                buf.rewind()
                val n = SEG_W * segH
                if (buf.remaining() != n) return null
                val raw = FloatArray(n)
                buf.get(raw)
                var cover = 0
                for (c in raw) if (c > 0.5f) cover++
                if (cover < n * 0.02f || cover > n * 0.97f) return null
                resize(raw, SEG_W, segH, bw, bh)
            } catch (_: Throwable) {
                null
            }
        }

        /** AI 2 (cadangan): Selfie Segmentation, khusus orang. */
        private fun segmentSelfie(bmp: Bitmap): FloatArray? {
            val s = seg ?: return null
            return try {
                val ref = AtomicReference<SegmentationMask?>(null)
                val latch = CountDownLatch(1)
                s.process(InputImage.fromBitmap(bmp, 0))
                    .addOnSuccessListener { ref.set(it); latch.countDown() }
                    .addOnFailureListener { latch.countDown() }
                if (!latch.await(5, TimeUnit.SECONDS)) return null
                val m = ref.get() ?: return null
                val mw = m.width
                val mh = m.height
                val n = mw * mh
                val b = m.buffer
                b.rewind()
                if (b.remaining() < n * 4) return null
                val raw = FloatArray(n)
                var cover = 0
                for (i in 0 until n) {
                    val c = b.getFloat()
                    raw[i] = c
                    if (c > 0.5f) cover++
                }
                if (cover < n * 0.02f || cover > n * 0.97f) return null
                if (mw == bw && mh == bh) raw else resize(raw, mw, mh, bw, bh)
            } catch (_: Throwable) {
                null
            }
        }

        // ---------------------------------------------------------------------------------
        //  Blur latar bermasker: hanya warna latar yang ikut diburamkan (tidak ada halo)
        // ---------------------------------------------------------------------------------

        private fun maskedBlur() {
            val n = bw * bh
            for (i in 0 until n) {
                val wt = 0.02f + 0.98f * (1f - fg[i])
                val c = small[i]
                cr[i] = ((c shr 16) and 0xFF) * wt
                cg[i] = ((c shr 8) and 0xFF) * wt
                cb[i] = (c and 0xFF) * wt
                cw[i] = wt
            }
            Bokeh.boxBlurF(cr, bw, bh, blurR)
            Bokeh.boxBlurF(cg, bw, bh, blurR)
            Bokeh.boxBlurF(cb, bw, bh, blurR)
            Bokeh.boxBlurF(cw, bw, bh, blurR)
            for (i in 0 until n) {
                val d = cw[i]
                val rr = (cr[i] / d).roundToInt().coerceIn(0, 255)
                val gg = (cg[i] / d).roundToInt().coerceIn(0, 255)
                val bb = (cb[i] / d).roundToInt().coerceIn(0, 255)
                val a = ((1f - fg[i]) * 255f).roundToInt().coerceIn(0, 255)   // 255 = latar
                blurOut[i] = (a shl 24) or (rr shl 16) or (gg shl 8) or bb
            }
        }
    }

    // =====================================================================================
    //  OpenGL: gambar frame tajam + frame blur (alpha = topeng latar) ke Surface encoder,
    //  dengan timestamp presentasi sendiri (supaya durasi/sinkron audio tetap benar).
    // =====================================================================================

    private class GlOut(surface: Surface, private val w: Int, private val h: Int, private val bw: Int, private val bh: Int) {
        private var dpy: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var ctx: EGLContext = EGL14.EGL_NO_CONTEXT
        private var surf: EGLSurface = EGL14.EGL_NO_SURFACE
        private var prog = 0
        private var aPos = 0
        private var aTex = 0
        private val tex = IntArray(2)
        private val vbuf: FloatBuffer
        private val sharpBytes: ByteBuffer = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        private val blurBytes: ByteBuffer = ByteBuffer.allocateDirect(bw * bh * 4).order(ByteOrder.nativeOrder())
        private val sharpInts: IntBuffer = sharpBytes.asIntBuffer()
        private val blurInts: IntBuffer = blurBytes.asIntBuffer()

        init {
            // x, y, u, v  (baris pertama gambar = atas layar)
            val quad = floatArrayOf(
                -1f, -1f, 0f, 1f,
                1f, -1f, 1f, 1f,
                -1f, 1f, 0f, 0f,
                1f, 1f, 1f, 0f
            )
            vbuf = ByteBuffer.allocateDirect(quad.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                put(quad); position(0)
            }

            dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val ver = IntArray(2)
            check(EGL14.eglInitialize(dpy, ver, 0, ver, 1)) { "eglInitialize" }
            val attribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGLExt.EGL_RECORDABLE_ANDROID, 1,
                EGL14.EGL_NONE
            )
            val cfgs = arrayOfNulls<EGLConfig>(1)
            val num = IntArray(1)
            check(EGL14.eglChooseConfig(dpy, attribs, 0, cfgs, 0, 1, num, 0) && num[0] > 0) { "eglChooseConfig" }
            ctx = EGL14.eglCreateContext(
                dpy, cfgs[0], EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0
            )
            surf = EGL14.eglCreateWindowSurface(dpy, cfgs[0], surface, intArrayOf(EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(dpy, surf, surf, ctx)) { "eglMakeCurrent" }

            val vs = """
                attribute vec4 aPos;
                attribute vec2 aTex;
                varying vec2 vTex;
                void main() { gl_Position = aPos; vTex = aTex; }
            """.trimIndent()
            // data diunggah sebagai ARGB int little-endian -> byte B,G,R,A -> swizzle .bgra
            val fs = """
                precision mediump float;
                varying vec2 vTex;
                uniform sampler2D uSharp;
                uniform sampler2D uBlur;
                void main() {
                    vec3 s = texture2D(uSharp, vTex).bgr;
                    vec4 b = texture2D(uBlur, vTex).bgra;
                    gl_FragColor = vec4(mix(s, b.rgb, b.a), 1.0);
                }
            """.trimIndent()
            val v = compile(GLES20.GL_VERTEX_SHADER, vs)
            val f = compile(GLES20.GL_FRAGMENT_SHADER, fs)
            prog = GLES20.glCreateProgram()
            GLES20.glAttachShader(prog, v)
            GLES20.glAttachShader(prog, f)
            GLES20.glLinkProgram(prog)
            val st = IntArray(1)
            GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, st, 0)
            check(st[0] != 0) { "link: " + GLES20.glGetProgramInfoLog(prog) }
            aPos = GLES20.glGetAttribLocation(prog, "aPos")
            aTex = GLES20.glGetAttribLocation(prog, "aTex")
            GLES20.glUseProgram(prog)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(prog, "uSharp"), 0)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(prog, "uBlur"), 1)

            GLES20.glGenTextures(2, tex, 0)
            for (i in 0..1) {
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + i)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[i])
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                val tw = if (i == 0) w else bw
                val th = if (i == 0) h else bh
                GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, tw, th, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            }
        }

        private fun compile(type: Int, code: String): Int {
            val s = GLES20.glCreateShader(type)
            GLES20.glShaderSource(s, code)
            GLES20.glCompileShader(s)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) {
                val log = GLES20.glGetShaderInfoLog(s)
                GLES20.glDeleteShader(s)
                throw RuntimeException("shader: $log")
            }
            return s
        }

        fun draw(sharp: IntArray, blur: IntArray, ptsNs: Long) {
            GLES20.glViewport(0, 0, w, h)
            GLES20.glUseProgram(prog)

            sharpInts.clear(); sharpInts.put(sharp)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
            GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, sharpBytes)

            blurInts.clear(); blurInts.put(blur)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[1])
            GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, bw, bh, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, blurBytes)

            vbuf.position(0)
            GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, vbuf)
            GLES20.glEnableVertexAttribArray(aPos)
            vbuf.position(2)
            GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 16, vbuf)
            GLES20.glEnableVertexAttribArray(aTex)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            EGLExt.eglPresentationTimeANDROID(dpy, surf, ptsNs)
            EGL14.eglSwapBuffers(dpy, surf)
        }

        fun release() {
            if (dpy != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (surf != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(dpy, surf)
                if (ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(dpy, ctx)
                EGL14.eglReleaseThread()
                EGL14.eglTerminate(dpy)
            }
            dpy = EGL14.EGL_NO_DISPLAY
            ctx = EGL14.EGL_NO_CONTEXT
            surf = EGL14.EGL_NO_SURFACE
        }
    }

    // =====================================================================================
    //  Util
    // =====================================================================================

    private fun smooth(x: Float, e0: Float, e1: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun resize(src: FloatArray, sw: Int, sh: Int, dw: Int, dh: Int): FloatArray {
        val out = FloatArray(dw * dh)
        for (y in 0 until dh) {
            val fy = ((y + 0.5f) * sh / dh - 0.5f).coerceIn(0f, sh - 1f)
            val y0 = fy.toInt()
            val y1 = min(y0 + 1, sh - 1)
            val ty = fy - y0
            for (x in 0 until dw) {
                val fx = ((x + 0.5f) * sw / dw - 0.5f).coerceIn(0f, sw - 1f)
                val x0 = fx.toInt()
                val x1 = min(x0 + 1, sw - 1)
                val tx = fx - x0
                val top = src[y0 * sw + x0] * (1f - tx) + src[y0 * sw + x1] * tx
                val bot = src[y1 * sw + x0] * (1f - tx) + src[y1 * sw + x1] * tx
                out[y * dw + x] = top * (1f - ty) + bot * ty
            }
        }
        return out
    }
}
