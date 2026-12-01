package com.jordi.jordicam2

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import java.io.ByteArrayOutputStream
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Teks watermark kecil di pojok kiri bawah foto. */
object Watermark {
    fun draw(bmp: Bitmap, text: String) {
        val c = Canvas(bmp)
        val base = minOf(bmp.width, bmp.height)
        val size = base * 0.028f
        val pad = base * 0.035f
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = size
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(size * 0.18f, 0f, size * 0.06f, 0xAA000000.toInt())
        }
        c.drawText(text, pad, bmp.height - pad, p)
    }
}

/**
 * HDR 3 foto: gabungkan foto gelap, normal, dan terang (exposure fusion).
 * Tiap piksel diambil dari foto yang paling "pas" terangnya dan paling kaya warna.
 * Hasil dibatasi sisi terpanjang 2000 px supaya hemat memori.
 */
object Hdr {
    private const val MAX_SIDE = 2000

    private fun decode(jpeg: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val o = BitmapFactory.Options().apply { inSampleSize = sample }
        var bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, o) ?: return null
        val rot = Denoise.exifRotation(jpeg)
        if (rot != 0) {
            val m = Matrix().apply { postRotate(rot.toFloat()) }
            val r = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (r !== bmp) bmp.recycle()
            bmp = r
        }
        val longSide = maxOf(bmp.width, bmp.height)
        if (longSide > MAX_SIDE) {
            val s = MAX_SIDE.toFloat() / longSide
            val scaled = Bitmap.createScaledBitmap(
                bmp, (bmp.width * s).roundToInt().coerceAtLeast(1), (bmp.height * s).roundToInt().coerceAtLeast(1), true
            )
            if (scaled !== bmp) bmp.recycle()
            bmp = scaled
        }
        return bmp
    }

    fun merge(jpegs: List<ByteArray>, watermark: String?): ByteArray? {
        val bmps = ArrayList<Bitmap>()
        for (j in jpegs) decode(j)?.let { bmps.add(it) }
        if (bmps.isEmpty()) return null
        val w = bmps[0].width
        val h = bmps[0].height
        for (i in 1 until bmps.size) {
            if (bmps[i].width != w || bmps[i].height != h) {
                val s = Bitmap.createScaledBitmap(bmps[i], w, h, true)
                bmps[i].recycle()
                bmps[i] = s
            }
        }
        val n = w * h
        val k = bmps.size
        val px = Array(k) { IntArray(n) }
        for (i in 0 until k) {
            bmps[i].getPixels(px[i], 0, w, 0, 0, w, h)
            bmps[i].recycle()
        }

        // bobot: terang yang pas (mendekati 0,5) dan warna yang kaya; dihaluskan supaya sambungan tidak terlihat
        val wt = Array(k) { FloatArray(n) }
        for (i in 0 until k) {
            val p = px[i]
            val ww = wt[i]
            for (j in 0 until n) {
                val c = p[j]
                val r = ((c shr 16) and 0xFF) / 255f
                val g = ((c shr 8) and 0xFF) / 255f
                val b = (c and 0xFF) / 255f
                val y = 0.299f * r + 0.587f * g + 0.114f * b
                val d = y - 0.5f
                val well = exp(-(d * d) / 0.08f)
                val mean = (r + g + b) / 3f
                val sat = sqrt(((r - mean) * (r - mean) + (g - mean) * (g - mean) + (b - mean) * (b - mean)) / 3f)
                ww[j] = well * (0.25f + sat) + 0.0001f
            }
            Bokeh.boxBlurF(ww, w, h, maxOf(2, w / 160))
        }

        val out = IntArray(n)
        for (j in 0 until n) {
            var sr = 0f
            var sg = 0f
            var sb = 0f
            var sw = 0f
            for (i in 0 until k) {
                val c = px[i][j]
                val a = wt[i][j]
                sr += a * ((c shr 16) and 0xFF)
                sg += a * ((c shr 8) and 0xFF)
                sb += a * (c and 0xFF)
                sw += a
            }
            val rr = (sr / sw).roundToInt().coerceIn(0, 255)
            val gg = (sg / sw).roundToInt().coerceIn(0, 255)
            val bb = (sb / sw).roundToInt().coerceIn(0, 255)
            out[j] = (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
        }

        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.setPixels(out, 0, w, 0, 0, w, h)
        try { Denoise.chroma(bmp) } catch (e: Throwable) { }
        if (watermark != null) Watermark.draw(bmp, watermark)
        val bos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 95, bos)
        bmp.recycle()
        return bos.toByteArray()
    }
}
