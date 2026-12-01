package com.jordi.jordicam2

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pembersih bintik-bintik warna (chroma noise) pada foto.
 * Hanya warna yang dihaluskan, ketajaman/detail (luma) tidak disentuh.
 * Tepi warna yang asli (misalnya objek merah di latar biru) dijaga supaya tidak luntur.
 */
object Denoise {

    private fun smooth(x: Float, e0: Float, e1: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** Bersihkan bitmap langsung di tempat (bitmap harus mutable, ARGB_8888). */
    fun chroma(bmp: Bitmap) {
        val w = bmp.width
        val h = bmp.height
        if (w < 64 || h < 64) return

        // versi kecil (1/4) lalu diburamkan: dipakai sebagai "warna rata-rata" sekitar
        val sw = maxOf(1, w / 4)
        val sh = maxOf(1, h / 4)
        val half = Bitmap.createScaledBitmap(bmp, maxOf(1, w / 2), maxOf(1, h / 2), true)
        val small = Bitmap.createScaledBitmap(half, sw, sh, true)
        if (half !== bmp && half !== small) half.recycle()
        val px = IntArray(sw * sh)
        small.getPixels(px, 0, sw, 0, 0, sw, sh)
        if (small !== bmp) small.recycle()
        Bokeh.boxBlur(px, sw, sh, 2)

        val sCb = FloatArray(sw * sh)
        val sCr = FloatArray(sw * sh)
        for (i in px.indices) {
            val c = px[i]
            val r = ((c shr 16) and 0xFF).toFloat()
            val g = ((c shr 8) and 0xFF).toFloat()
            val b = (c and 0xFF).toFloat()
            sCb[i] = -0.168736f * r - 0.331264f * g + 0.5f * b
            sCr[i] = 0.5f * r - 0.418688f * g - 0.081312f * b
        }

        // koordinat interpolasi horizontal dihitung sekali saja
        val xi0 = IntArray(w)
        val xi1 = IntArray(w)
        val xt = FloatArray(w)
        for (x in 0 until w) {
            val fx = ((x + 0.5f) * sw / w - 0.5f).coerceIn(0f, sw - 1f)
            val x0 = fx.toInt()
            xi0[x] = x0
            xi1[x] = minOf(x0 + 1, sw - 1)
            xt[x] = fx - x0
        }

        val row = IntArray(w)
        for (y in 0 until h) {
            bmp.getPixels(row, 0, w, 0, y, w, 1)
            val fy = ((y + 0.5f) * sh / h - 0.5f).coerceIn(0f, sh - 1f)
            val y0 = fy.toInt()
            val y1 = minOf(y0 + 1, sh - 1)
            val ty = fy - y0
            val r0 = y0 * sw
            val r1 = y1 * sw
            for (x in 0 until w) {
                val a = xi0[x]
                val b2 = xi1[x]
                val tx = xt[x]
                val bcbTop = sCb[r0 + a] * (1f - tx) + sCb[r0 + b2] * tx
                val bcbBot = sCb[r1 + a] * (1f - tx) + sCb[r1 + b2] * tx
                val bcb = bcbTop * (1f - ty) + bcbBot * ty
                val bcrTop = sCr[r0 + a] * (1f - tx) + sCr[r0 + b2] * tx
                val bcrBot = sCr[r1 + a] * (1f - tx) + sCr[r1 + b2] * tx
                val bcr = bcrTop * (1f - ty) + bcrBot * ty

                val c = row[x]
                val r = ((c shr 16) and 0xFF).toFloat()
                val g = ((c shr 8) and 0xFF).toFloat()
                val b = (c and 0xFF).toFloat()
                val yy = 0.299f * r + 0.587f * g + 0.114f * b
                val cb = -0.168736f * r - 0.331264f * g + 0.5f * b
                val cr = 0.5f * r - 0.418688f * g - 0.081312f * b

                // selisih kecil = noise (dihaluskan), selisih besar = tepi warna asli (dibiarkan)
                val d = abs(bcb - cb) + abs(bcr - cr)
                val wgt = (1f - smooth(d, 12f, 42f)) * 0.9f
                val ncb = cb + (bcb - cb) * wgt
                val ncr = cr + (bcr - cr) * wgt

                val nr = (yy + 1.402f * ncr).roundToInt().coerceIn(0, 255)
                val ng = (yy - 0.344136f * ncb - 0.714136f * ncr).roundToInt().coerceIn(0, 255)
                val nb = (yy + 1.772f * ncb).roundToInt().coerceIn(0, 255)
                row[x] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
            bmp.setPixels(row, 0, w, 0, y, w, 1)
        }
    }

    /**
     * Derajat putar yang tertulis di EXIF foto (0/90/180/270). Dipakai sebagai satu-satunya sumber kebenaran,
     * jadi foto yang pikselnya sudah tegak dari HP tidak diputar dua kali (penyebab potret jadi lanskap).
     */
    fun exifRotation(jpeg: ByteArray): Int {
        return try {
            val o = ExifInterface(ByteArrayInputStream(jpeg))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            when (o) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } catch (e: Throwable) {
            0
        }
    }

    /** Untuk foto biasa (tanpa bokeh): decode, putar tegak, bersihkan, simpan lagi sebagai JPEG. */
    fun jpeg(jpeg: ByteArray, watermark: String? = null): ByteArray? {
        val opts = BitmapFactory.Options().apply { inMutable = true }
        var bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, opts) ?: return null
        val rotDeg = exifRotation(jpeg)
        if (rotDeg != 0) {
            val m = Matrix().apply { postRotate(rotDeg.toFloat()) }
            val rot = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (rot !== bmp) bmp.recycle()
            bmp = rot
        }
        if (!bmp.isMutable) {
            val copy = bmp.copy(Bitmap.Config.ARGB_8888, true)
            bmp.recycle()
            bmp = copy
        }
        chroma(bmp)
        watermark?.let { Watermark.draw(bmp, it) }
        val out = ByteArrayOutputStream(jpeg.size)
        bmp.compress(Bitmap.CompressFormat.JPEG, 95, out)
        bmp.recycle()
        return out.toByteArray()
    }
}
