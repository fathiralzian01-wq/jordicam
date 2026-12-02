package com.jordi.jordicam2

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.ExifInterface
import android.util.Log
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min

/**
 * Filter ala kamera iPhone (Vivid, Dramatic, Mono, Silvertone, Noir). Satu definisi dipakai untuk
 * preview (ColorMatrix di TextureView) dan untuk foto yang disimpan, jadi hasilnya sama.
 */
enum class FilterFx(val label: String, val sat: Float, val contrast: Float, val bright: Float, val warm: Float, val mono: Boolean = false, val tintR: Float = 1f, val tintB: Float = 1f) {
    NONE("ASLI", 1f, 1f, 0f, 0f),
    VIVID("VIVID", 1.35f, 1.10f, 0.01f, 0f),
    VIVID_WARM("VIVID HANGAT", 1.35f, 1.10f, 0.01f, 0.10f),
    VIVID_COOL("VIVID SEJUK", 1.35f, 1.10f, 0.01f, -0.10f),
    DRAMATIC("DRAMATIS", 0.85f, 1.38f, -0.05f, 0f),
    DRAMATIC_WARM("DRAMATIS HANGAT", 0.85f, 1.38f, -0.05f, 0.10f),
    DRAMATIC_COOL("DRAMATIS SEJUK", 0.85f, 1.38f, -0.05f, -0.10f),
    MONO("MONO", 0f, 1.05f, 0f, 0f, mono = true),
    SILVERTONE("SILVERTONE", 0f, 0.92f, 0.04f, 0f, mono = true, tintR = 0.97f, tintB = 1.05f),
    NOIR("NOIR", 0f, 1.55f, -0.06f, 0f, mono = true);

    /** Matriks warna 4x5 (nilai 0..255 untuk offset). */
    fun matrix(): ColorMatrix {
        val m = ColorMatrix()
        m.setSaturation(sat)
        // kontras di sekitar abu-abu tengah + kecerahan
        val c = contrast
        val t = (0.5f * (1f - c) + bright) * 255f
        val cm = ColorMatrix(floatArrayOf(
            c, 0f, 0f, 0f, t,
            0f, c, 0f, 0f, t,
            0f, 0f, c, 0f, t,
            0f, 0f, 0f, 1f, 0f
        ))
        m.postConcat(cm)
        // hangat (+merah/-biru) atau sejuk (-merah/+biru), dan sedikit tint untuk Silvertone
        val w = warm
        val tint = ColorMatrix(floatArrayOf(
            (1f + w) * tintR, 0f, 0f, 0f, 0f,
            0f, 1f + w * 0.15f, 0f, 0f, 0f,
            0f, 0f, (1f - w) * tintB, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        ))
        m.postConcat(tint)
        return m
    }

    fun colorFilter(): ColorMatrixColorFilter = ColorMatrixColorFilter(matrix())
}

enum class WmStyle(val label: String) { GLASS("Glass"), FRAME("Frame"), POLAROID("Polaroid") }

/** Pengaturan watermark. Semua nilai relatif terhadap foto, jadi hasilnya sama di resolusi berapa pun. */
data class WmConfig(
    val style: WmStyle = WmStyle.FRAME,
    val text: String = "",          // kosong = otomatis (model + tanggal)
    val height: Float = 0.5f,       // 0..1 -> tinggi watermark
    val width: Float = 0.8f,        // 0..1 -> lebar (khusus Glass)
    val round: Float = 0.5f         // 0..1 -> kebulatan (khusus Glass)
)

object PostFx {
    private const val TAG = "PostFx"

    /** Arah putar (derajat) dari EXIF. */
    private fun exifRotation(bytes: ByteArray): Int = try {
        when (ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    } catch (_: Throwable) { 0 }

    /**
     * Terapkan filter dan/atau watermark ke JPEG. Mengembalikan null kalau tidak ada yang perlu dilakukan
     * atau gagal (pemanggil memakai JPEG asli).
     */
    fun apply(jpeg: ByteArray, filter: FilterFx, wm: WmConfig?, wmText: String): ByteArray? {
        if (filter == FilterFx.NONE && wm == null) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
            // foto sangat besar (mis. 50 MP) diperkecil setengah supaya memori tidak habis
            val sample = if (bounds.outWidth.toLong() * bounds.outHeight > 26_000_000L) 2 else 1
            val opts = BitmapFactory.Options().apply { inSampleSize = sample; inMutable = true }
            var bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, opts) ?: return null
            val rot = exifRotation(jpeg)
            if (rot != 0) {
                val r = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rot.toFloat()) }, true)
                if (r !== bmp) bmp.recycle()
                bmp = r
            }
            if (!bmp.isMutable) {
                val c = bmp.copy(Bitmap.Config.ARGB_8888, true); bmp.recycle(); bmp = c
            }
            if (filter != FilterFx.NONE) {
                val p = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = filter.colorFilter() }
                val out = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
                Canvas(out).drawBitmap(bmp, 0f, 0f, p)
                bmp.recycle(); bmp = out
            }
            if (wm != null) {
                val framed = drawWatermark(bmp, wm, wmText)
                if (framed !== bmp) bmp.recycle()
                bmp = framed
            }
            val bos = ByteArrayOutputStream(jpeg.size)
            bmp.compress(Bitmap.CompressFormat.JPEG, 95, bos)
            bmp.recycle()
            bos.toByteArray()
        } catch (t: Throwable) {
            Log.e(TAG, "apply gagal", t)
            null
        }
    }

    private fun drawWatermark(src: Bitmap, wm: WmConfig, text: String): Bitmap {
        val w = src.width
        val h = src.height
        val unit = min(w, h) / 100f            // 1% sisi pendek
        val hk = 0.6f + wm.height * 0.9f       // faktor tinggi 0.6..1.5
        return when (wm.style) {
            WmStyle.FRAME -> {
                // bar putih di bawah foto, teks di tengah
                val bar = (unit * 9f * hk).toInt()
                val out = Bitmap.createBitmap(w, h + bar, Bitmap.Config.ARGB_8888)
                val c = Canvas(out)
                c.drawColor(Color.WHITE)
                c.drawBitmap(src, 0f, 0f, null)
                drawCentered(c, text, w / 2f, h + bar / 2f, w * 0.92f, bar * 0.40f, Color.rgb(20, 20, 20), Typeface.DEFAULT_BOLD)
                out
            }
            WmStyle.POLAROID -> {
                // bingkai putih tebal di sisi, paling tebal di bawah
                val side = (unit * 4f * hk).toInt()
                val bottom = (unit * 14f * hk).toInt()
                val out = Bitmap.createBitmap(w + side * 2, h + side + bottom, Bitmap.Config.ARGB_8888)
                val c = Canvas(out)
                c.drawColor(Color.rgb(250, 249, 246))
                c.drawBitmap(src, side.toFloat(), side.toFloat(), null)
                drawCentered(c, text, out.width / 2f, h + side + bottom / 2f, out.width * 0.88f, bottom * 0.34f, Color.rgb(40, 40, 40), Typeface.create(Typeface.SANS_SERIF, Typeface.ITALIC))
                out
            }
            WmStyle.GLASS -> {
                // kapsul kaca di atas foto (bawah), lebar & kebulatan bisa diatur
                val c = Canvas(src)
                val bh = unit * 7f * hk
                val bw = w * (0.45f + 0.5f * wm.width)
                val left = (w - bw) / 2f
                val bottomY = h - unit * 4f
                val rect = RectF(left, bottomY - bh, left + bw, bottomY)
                val r = bh / 2f * (0.15f + 0.85f * wm.round)
                // blur halus di belakang kaca
                val region = Bitmap.createBitmap(src, rect.left.toInt(), rect.top.toInt(), rect.width().toInt().coerceAtLeast(1), rect.height().toInt().coerceAtLeast(1))
                val small = Bitmap.createScaledBitmap(region, max(1, region.width / 18), max(1, region.height / 18), true)
                val blurred = Bitmap.createScaledBitmap(small, region.width, region.height, true)
                c.save(); c.clipPath(android.graphics.Path().apply { addRoundRect(rect, r, r, android.graphics.Path.Direction.CW) })
                c.drawBitmap(blurred, rect.left, rect.top, null)
                c.restore()
                region.recycle(); small.recycle(); blurred.recycle()
                val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(0f, rect.top, 0f, rect.bottom, Color.argb(95, 255, 255, 255), Color.argb(40, 255, 255, 255), Shader.TileMode.CLAMP)
                }
                c.drawRoundRect(rect, r, r, fill)
                val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE; strokeWidth = unit * 0.25f; color = Color.argb(150, 255, 255, 255)
                }
                c.drawRoundRect(rect, r, r, edge)
                drawCentered(c, text, rect.centerX(), rect.centerY(), bw * 0.9f, bh * 0.42f, Color.WHITE, Typeface.DEFAULT_BOLD, shadow = true)
                src
            }
        }
    }

    /** Teks satu baris di tengah (x, y), diperkecil kalau lebih lebar dari maxW. */
    private fun drawCentered(c: Canvas, text: String, x: Float, y: Float, maxW: Float, size: Float, color: Int, tf: Typeface, shadow: Boolean = false) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color; typeface = tf; textSize = size; textAlign = Paint.Align.CENTER
            if (shadow) setShadowLayer(size * 0.15f, 0f, size * 0.05f, Color.argb(120, 0, 0, 0))
        }
        val tw = p.measureText(text)
        if (tw > maxW) p.textSize = size * maxW / tw
        val fm = p.fontMetrics
        c.drawText(text, x, y - (fm.ascent + fm.descent) / 2f, p)
    }
}
