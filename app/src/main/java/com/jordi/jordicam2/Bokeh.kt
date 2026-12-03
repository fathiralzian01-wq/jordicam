package com.jordi.jordicam2

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.SegmentationMask
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import java.io.ByteArrayOutputStream
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

/** Pengaturan blur latar. (u, v) = posisi subjek 0..1 pada gambar tegak. */
class DepthParams(
    val u: Float,
    val v: Float,
    val blur: Float,   // 0..1
    val area: Float,   // 0..1 (ukuran area tajam, dipakai kalau AI tidak menemukan orang)
    val orientation: Int,
    val watermark: String? = null
)

/**
 * Blur latar belakang.
 * 1) AI Subject Segmentation: mendeteksi objek apa pun (orang, benda, makanan, hewan) lalu hanya latar diburamkan.
 * 2) Cadangan: Selfie Segmentation (khusus orang, offline).
 * 3) Kalau keduanya gagal, dipakai elips di sekitar titik yang dipilih.
 */
object Bokeh {

    fun apply(jpeg: ByteArray, p: DepthParams): ByteArray? {
        val opts = BitmapFactory.Options().apply { inMutable = true }
        var base = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, opts) ?: return null

        // putar sampai tegak sesuai orientasi sensor
        val rotDeg = Denoise.exifRotation(jpeg)   // ikuti EXIF asli foto, bukan tebakan
        if (rotDeg != 0) {
            val m = Matrix().apply { postRotate(rotDeg.toFloat()) }
            val rot = Bitmap.createBitmap(base, 0, 0, base.width, base.height, m, true)
            if (rot !== base) base.recycle()
            base = rot
        }
        if (!base.isMutable) {
            val copy = base.copy(Bitmap.Config.ARGB_8888, true)
            base.recycle()
            base = copy
        }
        val w = base.width
        val h = base.height

        // bersihkan bintik warna dulu, supaya AI dan blur bekerja di gambar yang bersih
        try { Denoise.chroma(base) } catch (e: Throwable) { }

        // salinan kecil: dipakai untuk blur DAN untuk AI
        val sw = minOf(800, w)
        val sh = (h * sw.toFloat() / w).roundToInt().coerceAtLeast(1)
        val small = Bitmap.createScaledBitmap(base, sw, sh, true)
        val px = IntArray(sw * sh)
        small.getPixels(px, 0, sw, 0, 0, sw, sh)
        val fg = foreground(small, sw, sh, p.u, p.v)      // 1 = objek/orang, 0 = latar; null kalau tidak ada
        if (small !== base) small.recycle()

        val r = maxOf(1, (p.blur * 0.03f * sw).roundToInt())
        val blurSmall: Bitmap
        if (fg != null) {
            blurSmall = maskedBlur(px, fg, sw, sh, r)   // blur latar saja, warna objek tidak ikut bocor
        } else {
            boxBlur(px, sw, sh, r)
            blurSmall = Bitmap.createBitmap(px, sw, sh, Bitmap.Config.ARGB_8888)
        }
        val blurred = Bitmap.createScaledBitmap(blurSmall, w, h, true)
        if (blurred !== blurSmall) blurSmall.recycle()

        val canvas = Canvas(base)
        val layer = canvas.saveLayer(0f, 0f, w.toFloat(), h.toFloat(), null)
        canvas.drawBitmap(blurred, 0f, 0f, null)

        if (fg != null) {
            val mpx = IntArray(sw * sh)
            for (i in mpx.indices) mpx[i] = ((1f - fg[i]) * 255f).roundToInt().coerceIn(0, 255) shl 24
            val aiMask = Bitmap.createBitmap(mpx, sw, sh, Bitmap.Config.ARGB_8888)
            // alpha topeng: 255 di latar (buram dipertahankan), 0 di orang (kembali tajam)
            val paint = Paint().apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                isFilterBitmap = true
            }
            canvas.drawBitmap(aiMask, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), paint)
            aiMask.recycle()
        } else {
            // cadangan: elips tajam di sekitar subjek
            val cx = p.u * w
            val cy = p.v * h
            val rx = w * (0.15f + 0.35f * p.area)
            val grad = RadialGradient(
                cx, cy, rx * 1.5f,
                intArrayOf(0x00000000, 0x00000000, 0xFF000000.toInt()),
                floatArrayOf(0f, 0.62f, 1f),
                Shader.TileMode.CLAMP
            )
            grad.setLocalMatrix(Matrix().apply { setScale(1f, 1.25f, cx, cy) })
            val paint = Paint().apply {
                shader = grad
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            }
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        }
        canvas.restoreToCount(layer)
        blurred.recycle()

        val out = ByteArrayOutputStream(jpeg.size)
        p.watermark?.let { Watermark.draw(base, it) }
        base.compress(Bitmap.CompressFormat.JPEG, 95, out)
        base.recycle()
        return out.toByteArray()
    }

    // ---------- AI: pisahkan orang dari latar ----------

    private fun smooth(x: Float, e0: Float, e1: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** Peta objek (0..1) seukuran sw x sh. Coba objek umum dulu, lalu orang, kalau gagal null. */
    private fun foreground(src: Bitmap, sw: Int, sh: Int, u: Float, v: Float): FloatArray? {
        val conf = subjectConf(src, sw, sh) ?: selfieConf(src, sw, sh) ?: return null
        // gaya iPhone: hanya objek yang dipilih (diketuk) yang tajam; kalau titiknya jauh dari objek mana pun, semua objek dipakai
        val pick = SubjectPick.component(conf, sw, sh, u, v, 0.01f, 0.97f)
        return refine(pick?.mask ?: conf, sw, sh)
    }

    private fun coverageOk(c: FloatArray): Boolean {
        var k = 0
        for (v in c) if (v > 0.5f) k++
        return k >= c.size * 0.02f && k <= c.size * 0.97f
    }

    /** AI 1: Subject Segmentation (objek apa pun: orang, botol, bunga, makanan, hewan...). */
    private fun subjectConf(src: Bitmap, sw: Int, sh: Int): FloatArray? {
        val seg = try {
            SubjectSegmentation.getClient(
                SubjectSegmenterOptions.Builder().enableForegroundConfidenceMask().build()
            )
        } catch (e: Throwable) {
            return null
        }
        try {
            val ref = AtomicReference<FloatBuffer?>(null)
            val latch = CountDownLatch(1)
            seg.process(InputImage.fromBitmap(src, 0))
                .addOnSuccessListener { res -> ref.set(res.foregroundConfidenceMask); latch.countDown() }
                .addOnFailureListener { latch.countDown() }
            latch.await(15, TimeUnit.SECONDS)
            val buf = ref.get() ?: return null
            buf.rewind()
            val n = sw * sh
            if (buf.remaining() != n) return null
            val arr = FloatArray(n)
            buf.get(arr)
            return if (coverageOk(arr)) arr else null
        } catch (e: Throwable) {
            return null
        } finally {
            seg.close()
        }
    }

    /** AI 2 (cadangan): Selfie Segmentation, khusus orang. */
    private fun selfieConf(src: Bitmap, sw: Int, sh: Int): FloatArray? {
        val segmenter = Segmentation.getClient(
            SelfieSegmenterOptions.Builder()
                .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
                .build()
        )
        try {
            val ref = AtomicReference<SegmentationMask?>(null)
            val latch = CountDownLatch(1)
            segmenter.process(InputImage.fromBitmap(src, 0))
                .addOnSuccessListener { ref.set(it); latch.countDown() }
                .addOnFailureListener { latch.countDown() }
            latch.await(12, TimeUnit.SECONDS)
            val mask = ref.get() ?: return null
            val mw = mask.width
            val mh = mask.height
            val n = mw * mh
            val buf = mask.buffer
            buf.rewind()
            if (buf.remaining() < n * 4) return null
            val raw = FloatArray(n)
            for (i in 0 until n) raw[i] = buf.getFloat()
            val out = if (mw == sw && mh == sh) raw else resize(raw, mw, mh, sw, sh)
            return if (coverageOk(out)) out else null
        } catch (e: Throwable) {
            return null
        } finally {
            segmenter.close()
        }
    }

    /** Pertegas lalu haluskan tepi supaya rapi, tidak bergerigi. */
    private fun refine(conf: FloatArray, w: Int, h: Int): FloatArray {
        val a = FloatArray(conf.size)
        for (i in a.indices) a[i] = smooth(conf[i], 0.3f, 0.7f)
        boxBlurF(a, w, h, 1)
        return a
    }

    private fun resize(src: FloatArray, sw: Int, sh: Int, dw: Int, dh: Int): FloatArray {
        val out = FloatArray(dw * dh)
        for (y in 0 until dh) {
            val fy = ((y + 0.5f) * sh / dh - 0.5f).coerceIn(0f, sh - 1f)
            val y0 = fy.toInt()
            val y1 = minOf(y0 + 1, sh - 1)
            val ty = fy - y0
            for (x in 0 until dw) {
                val fx = ((x + 0.5f) * sw / dw - 0.5f).coerceIn(0f, sw - 1f)
                val x0 = fx.toInt()
                val x1 = minOf(x0 + 1, sw - 1)
                val tx = fx - x0
                val top = src[y0 * sw + x0] * (1f - tx) + src[y0 * sw + x1] * tx
                val bot = src[y1 * sw + x0] * (1f - tx) + src[y1 * sw + x1] * tx
                out[y * dw + x] = top * (1f - ty) + bot * ty
            }
        }
        return out
    }

    /** Blur yang hanya mengambil warna latar (objek tidak ikut "bocor" jadi halo di pinggirnya). */
    private fun maskedBlur(px: IntArray, fg: FloatArray, w: Int, h: Int, r: Int): Bitmap {
        val n = w * h
        val cr = FloatArray(n)
        val cg = FloatArray(n)
        val cb = FloatArray(n)
        val cw = FloatArray(n)
        for (i in 0 until n) {
            val wt = 0.02f + 0.98f * (1f - fg[i])
            val c = px[i]
            cr[i] = ((c shr 16) and 0xFF) * wt
            cg[i] = ((c shr 8) and 0xFF) * wt
            cb[i] = (c and 0xFF) * wt
            cw[i] = wt
        }
        boxBlurF(cr, w, h, r)
        boxBlurF(cg, w, h, r)
        boxBlurF(cb, w, h, r)
        boxBlurF(cw, w, h, r)
        val out = IntArray(n)
        for (i in 0 until n) {
            val d = cw[i]
            val rr = (cr[i] / d).roundToInt().coerceIn(0, 255)
            val gg = (cg[i] / d).roundToInt().coerceIn(0, 255)
            val bb = (cb[i] / d).roundToInt().coerceIn(0, 255)
            out[i] = (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    internal fun boxBlurF(a: FloatArray, w: Int, h: Int, r: Int) {
        val tmp = FloatArray(a.size)
        repeat(3) {
            blurHF(a, tmp, w, h, r)
            blurVF(tmp, a, w, h, r)
        }
    }

    private fun blurHF(src: FloatArray, dst: FloatArray, w: Int, h: Int, r: Int) {
        val div = (2 * r + 1).toFloat()
        for (y in 0 until h) {
            val row = y * w
            var sum = 0f
            for (i in -r..r) sum += src[row + i.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                dst[row + x] = sum / div
                sum += src[row + (x + r + 1).coerceAtMost(w - 1)] - src[row + (x - r).coerceAtLeast(0)]
            }
        }
    }

    private fun blurVF(src: FloatArray, dst: FloatArray, w: Int, h: Int, r: Int) {
        val div = (2 * r + 1).toFloat()
        for (x in 0 until w) {
            var sum = 0f
            for (i in -r..r) sum += src[i.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) {
                dst[y * w + x] = sum / div
                sum += src[(y + r + 1).coerceAtMost(h - 1) * w + x] - src[(y - r).coerceAtLeast(0) * w + x]
            }
        }
    }

    /** Ubah hasil AI menjadi bitmap topeng. Alpha 255 = latar (diburamkan), 0 = orang (tetap tajam). */
    fun maskToBitmap(mask: SegmentationMask): Bitmap? {
        try {
            val mw = mask.width
            val mh = mask.height
            val n = mw * mh
            val buf = mask.buffer
            buf.rewind()
            if (buf.remaining() < n * 4) return null

            val conf = FloatArray(n)
            var cover = 0
            for (i in 0 until n) {
                val c = buf.getFloat()
                conf[i] = c
                if (c > 0.5f) cover++
            }
            if (cover < n * 0.02f) return null   // tidak ada orang yang cukup jelas

            val px = IntArray(n)
            for (i in 0 until n) {
                val fg = smooth(conf[i], 0.25f, 0.75f)
                val a = ((1f - fg) * 255f).roundToInt().coerceIn(0, 255)
                px[i] = (a shl 16) or (a shl 8) or a
            }
            boxBlur(px, mw, mh, 2)               // haluskan tepi
            for (i in 0 until n) px[i] = (px[i] and 0xFF) shl 24
            return Bitmap.createBitmap(px, mw, mh, Bitmap.Config.ARGB_8888)
        } catch (e: Throwable) {
            return null
        }
    }

    // ---------- box blur 3x (hampir sama dengan gaussian) ----------

    internal fun boxBlur(px: IntArray, w: Int, h: Int, r: Int) {
        val tmp = IntArray(px.size)
        repeat(3) {
            blurH(px, tmp, w, h, r)
            blurV(tmp, px, w, h, r)
        }
    }

    private fun blurH(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val div = 2 * r + 1
        for (y in 0 until h) {
            val row = y * w
            var ra = 0; var ga = 0; var ba = 0
            for (i in -r..r) {
                val c = src[row + i.coerceIn(0, w - 1)]
                ra += (c shr 16) and 0xFF; ga += (c shr 8) and 0xFF; ba += c and 0xFF
            }
            for (x in 0 until w) {
                dst[row + x] = (0xFF shl 24) or ((ra / div) shl 16) or ((ga / div) shl 8) or (ba / div)
                val a = src[row + (x + r + 1).coerceAtMost(w - 1)]
                val s = src[row + (x - r).coerceAtLeast(0)]
                ra += ((a shr 16) and 0xFF) - ((s shr 16) and 0xFF)
                ga += ((a shr 8) and 0xFF) - ((s shr 8) and 0xFF)
                ba += (a and 0xFF) - (s and 0xFF)
            }
        }
    }

    private fun blurV(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val div = 2 * r + 1
        for (x in 0 until w) {
            var ra = 0; var ga = 0; var ba = 0
            for (i in -r..r) {
                val c = src[i.coerceIn(0, h - 1) * w + x]
                ra += (c shr 16) and 0xFF; ga += (c shr 8) and 0xFF; ba += c and 0xFF
            }
            for (y in 0 until h) {
                dst[y * w + x] = (0xFF shl 24) or ((ra / div) shl 16) or ((ga / div) shl 8) or (ba / div)
                val a = src[(y + r + 1).coerceAtMost(h - 1) * w + x]
                val s = src[(y - r).coerceAtLeast(0) * w + x]
                ra += ((a shr 16) and 0xFF) - ((s shr 16) and 0xFF)
                ga += ((a shr 8) and 0xFF) - ((s shr 8) and 0xFF)
                ba += (a and 0xFF) - (s and 0xFF)
            }
        }
    }
}
