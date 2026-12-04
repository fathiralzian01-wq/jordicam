package com.jordi.jordicam2

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * HDR dengan exposure fusion (Mertens) + anti-bayangan (deghosting).
 *
 *  - Penggabungan memakai piramida Laplacian, jadi tidak ada halo/cahaya di tepi benda.
 *  - Piksel yang isinya berbeda antar-frame (benda bergerak) hanya diambil dari frame normal, jadi tidak ada bayangan ganda.
 *  - Frame diurutkan gelap, normal, terang; frame tengah = acuan.
 */
object Hdr {
    /** Sisi terpanjang hasil (piksel). Naikkan kalau mau lebih tajam, tapi memori ikut naik. */
    private const val MAX_SIDE = 2000

    private val K = floatArrayOf(1f / 16f, 4f / 16f, 6f / 16f, 4f / 16f, 1f / 16f)
    private val EXPO = FloatArray(256) { i -> val c = i / 255f; exp(-12.5f * (c - 0.5f) * (c - 0.5f)) }

    private class Frame(val w: Int, val h: Int, val px: IntArray)

    fun merge(frames: List<ByteArray>, wm: String? = null): ByteArray? {
        if (frames.isEmpty()) return null
        if (frames.size == 1) return frames[0]

        val imgs = ArrayList<Frame>()
        for (b in frames) imgs += decode(b) ?: return null
        val w = imgs[0].w
        val h = imgs[0].h
        if (imgs.any { it.w != w || it.h != h }) return null
        val ref = imgs.size / 2
        val size = w * h

        val weights = computeWeights(imgs, ref, w, h)

        val levels = (ln(min(w, h).toFloat()) / ln(2f)).toInt().minus(3).coerceIn(2, 8)
        val lw = IntArray(levels)
        val lh = IntArray(levels)
        lw[0] = w; lh[0] = h
        for (k in 1 until levels) { lw[k] = (lw[k - 1] + 1) / 2; lh[k] = (lh[k - 1] + 1) / 2 }

        // hasil piramida per kanal (R, G, B)
        val res = Array(3) { Array(levels) { k -> FloatArray(lw[k] * lh[k]) } }

        for (i in imgs.indices) {
            val px = imgs[i].px
            // piramida Gaussian bobot
            val gw = arrayOfNulls<FloatArray>(levels)
            gw[0] = weights[i]
            for (k in 1 until levels) gw[k] = reduce(gw[k - 1]!!, lw[k - 1], lh[k - 1])
            for (c in 0 until 3) {
                val shift = 16 - 8 * c
                val plane = FloatArray(size) { ((px[it] shr shift) and 255) / 255f }
                val g = arrayOfNulls<FloatArray>(levels)
                g[0] = plane
                for (k in 1 until levels) g[k] = reduce(g[k - 1]!!, lw[k - 1], lh[k - 1])
                for (k in 0 until levels) {
                    val cur = g[k]!!
                    val wk = gw[k]!!
                    val dst = res[c][k]
                    if (k < levels - 1) {
                        val up = expand(g[k + 1]!!, lw[k + 1], lh[k + 1], lw[k], lh[k])
                        for (j in dst.indices) dst[j] += (cur[j] - up[j]) * wk[j]
                    } else {
                        for (j in dst.indices) dst[j] += cur[j] * wk[j]
                    }
                }
            }
        }

        // susun kembali dari tingkat paling kecil
        val out = IntArray(size) { 0xFF000000.toInt() }
        for (c in 0 until 3) {
            var cur = res[c][levels - 1]
            for (k in levels - 2 downTo 0) {
                val up = expand(cur, lw[k + 1], lh[k + 1], lw[k], lh[k])
                val lap = res[c][k]
                for (j in up.indices) up[j] += lap[j]
                cur = up
            }
            val shift = 16 - 8 * c
            for (j in 0 until size) {
                val v = (cur[j] * 255f + 0.5f).toInt().coerceIn(0, 255)
                out[j] = out[j] or (v shl shift)
            }
        }
        val bmp = Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
        val bos = ByteArrayOutputStream(size / 3)
        bmp.compress(Bitmap.CompressFormat.JPEG, 95, bos)
        bmp.recycle()
        return bos.toByteArray()
    }

    // ---------------------------------------------------------------- bobot

    private fun computeWeights(imgs: List<Frame>, ref: Int, w: Int, h: Int): List<FloatArray> {
        val n = imgs.size
        val size = w * h
        val lumas = imgs.map { luma(it.px) }
        val out = ArrayList<FloatArray>()
        for (i in 0 until n) {
            val px = imgs[i].px
            val l = lumas[i]
            val wt = FloatArray(size)
            for (y in 0 until h) {
                val ym = if (y > 0) y - 1 else 0
                val yp = if (y < h - 1) y + 1 else h - 1
                for (x in 0 until w) {
                    val xm = if (x > 0) x - 1 else 0
                    val xp = if (x < w - 1) x + 1 else w - 1
                    val idx = y * w + x
                    val lap = abs(4f * l[idx] - l[ym * w + x] - l[yp * w + x] - l[y * w + xm] - l[y * w + xp])
                    val p = px[idx]
                    val r = (p shr 16) and 255
                    val g = (p shr 8) and 255
                    val b = p and 255
                    val rf = r / 255f; val gf = g / 255f; val bf = b / 255f
                    val mean = (rf + gf + bf) / 3f
                    val sat = sqrt(((rf - mean) * (rf - mean) + (gf - mean) * (gf - mean) + (bf - mean) * (bf - mean)) / 3f)
                    val ex = EXPO[r] * EXPO[g] * EXPO[b]
                    wt[idx] = (lap + 1e-4f) * (sat + 1e-4f) * (ex + 1e-4f)
                }
            }
            if (i != ref) {
                val m = motionMask(lumas[ref], l, w, h)
                for (k in 0 until size) wt[k] *= (1f - m[k])
            }
            out += wt
        }
        // normalisasi: jumlah bobot semua frame = 1 di tiap piksel
        for (k in 0 until size) {
            var s = 1e-12f
            for (i in 0 until n) s += out[i][k]
            for (i in 0 until n) out[i][k] /= s
        }
        return out
    }

    /** 1 = benda bergerak (isi berbeda dari frame acuan setelah eksposurenya disamakan lewat pencocokan histogram). */
    private fun motionMask(lr: FloatArray, li: FloatArray, w: Int, h: Int): FloatArray {
        val size = w * h
        val hi = DoubleArray(256)
        val hr = DoubleArray(256)
        val bi = IntArray(size)
        for (k in 0 until size) {
            val a = (li[k] * 255f).toInt().coerceIn(0, 255)
            val b = (lr[k] * 255f).toInt().coerceIn(0, 255)
            bi[k] = a
            hi[a] += 1.0
            hr[b] += 1.0
        }
        val ci = DoubleArray(256)
        val cr = DoubleArray(256)
        var si = 0.0
        var sr = 0.0
        for (j in 0 until 256) { si += hi[j]; sr += hr[j]; ci[j] = si / size; cr[j] = sr / size }
        val lut = FloatArray(256)
        for (b in 0 until 256) {
            var j = 0
            while (j < 255 && cr[j] < ci[b]) j++
            lut[b] = j / 255f
        }
        val d = FloatArray(size)
        for (k in 0 until size) {
            val a = li[k]
            val r = lr[k]
            if (a > 0.04f && a < 0.96f && r > 0.04f && r < 0.96f) d[k] = abs(lut[bi[k]] - r)
        }
        val blurred = boxBlur(d, w, h, 3)
        for (k in 0 until size) blurred[k] = ((blurred[k] - 0.10f) / 0.10f).coerceIn(0f, 1f)
        return blurred
    }

    private fun luma(px: IntArray): FloatArray =
        FloatArray(px.size) {
            val p = px[it]
            (0.299f * ((p shr 16) and 255) + 0.587f * ((p shr 8) and 255) + 0.114f * (p and 255)) / 255f
        }

    /** Blur kotak (2r+1) dua arah, tepi diulang. */
    private fun boxBlur(a: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        val tmp = FloatArray(a.size)
        val inv = 1f / (2 * r + 1)
        for (y in 0 until h) {
            val row = y * w
            var s = 0f
            for (j in -r..r) s += a[row + j.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                tmp[row + x] = s * inv
                s += a[row + (x + r + 1).coerceIn(0, w - 1)] - a[row + (x - r).coerceIn(0, w - 1)]
            }
        }
        val out = FloatArray(a.size)
        for (x in 0 until w) {
            var s = 0f
            for (j in -r..r) s += tmp[j.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) {
                out[y * w + x] = s * inv
                s += tmp[(y + r + 1).coerceIn(0, h - 1) * w + x] - tmp[(y - r).coerceIn(0, h - 1) * w + x]
            }
        }
        return out
    }

    // ---------------------------------------------------------------- piramida

    /** Blur [1 4 6 4 1] lalu ambil tiap piksel kedua. */
    private fun reduce(src: FloatArray, w: Int, h: Int): FloatArray {
        val nw = (w + 1) / 2
        val nh = (h + 1) / 2
        val tmp = FloatArray(nw * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until nw) {
                var acc = 0f
                val cx = 2 * x
                for (k in 0 until 5) acc += K[k] * src[row + (cx + k - 2).coerceIn(0, w - 1)]
                tmp[y * nw + x] = acc
            }
        }
        val dst = FloatArray(nw * nh)
        for (y in 0 until nh) {
            val cy = 2 * y
            for (x in 0 until nw) {
                var acc = 0f
                for (k in 0 until 5) acc += K[k] * tmp[(cy + k - 2).coerceIn(0, h - 1) * nw + x]
                dst[y * nw + x] = acc
            }
        }
        return dst
    }

    /** Perbesar 2x: sisipkan nol, blur [1 4 6 4 1], kali 4. sw x sh = ukuran sumber, w x h = ukuran tujuan. */
    private fun expand(src: FloatArray, sw: Int, sh: Int, w: Int, h: Int): FloatArray {
        val tmp = FloatArray(w * sh)
        for (y in 0 until sh) {
            val row = y * sw
            for (x in 0 until w) {
                var acc = 0f
                for (k in 0 until 5) {
                    val j = (x + k - 2).coerceIn(0, w - 1)
                    if (j and 1 == 0) acc += K[k] * src[row + j / 2]
                }
                tmp[y * w + x] = acc
            }
        }
        val dst = FloatArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                var acc = 0f
                for (k in 0 until 5) {
                    val j = (y + k - 2).coerceIn(0, h - 1)
                    if (j and 1 == 0) acc += K[k] * tmp[(j / 2) * w + x]
                }
                dst[y * w + x] = acc * 4f
            }
        }
        return dst
    }

    // ---------------------------------------------------------------- decode

    private fun decode(bytes: ByteArray): Frame? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        var bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        val rot = exifRotation(bytes)
        val s = min(1f, MAX_SIDE.toFloat() / max(bmp.width, bmp.height))
        if (rot != 0 || s < 1f) {
            val m = Matrix()
            if (rot != 0) m.postRotate(rot.toFloat())
            if (s < 1f) m.postScale(s, s)
            val t = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (t !== bmp) bmp.recycle()
            bmp = t
        }
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        val f = Frame(bmp.width, bmp.height, px)
        bmp.recycle()
        return f
    }

    private fun exifRotation(bytes: ByteArray): Int = try {
        when (ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    } catch (_: Throwable) {
        0
    }
}

/**
 * Watermark teks sederhana. Dulunya satu file dengan Hdr lama dan masih dipanggil dari Bokeh.kt dan Denoise.kt.
 * Sekarang watermark digambar oleh PostFx (wmText() = null), jadi fungsi ini praktis tidak terpakai;
 * dipertahankan supaya kedua file itu tetap bisa dikompilasi.
 */
object Watermark {
    fun draw(bmp: Bitmap, text: String) {
        if (!bmp.isMutable || text.isBlank()) return
        val size = bmp.width * 0.028f
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = size
            setShadowLayer(size * 0.15f, 0f, 0f, Color.BLACK)
        }
        Canvas(bmp).drawText(text, size, bmp.height - size, p)
    }
}
