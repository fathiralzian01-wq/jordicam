package com.jordi.jordicam2

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/** Pengaturan blur latar. (u, v) = posisi subjek 0..1 pada gambar tegak. */
class DepthParams(
    val u: Float,
    val v: Float,
    val blur: Float,   // 0..1
    val area: Float,   // 0..1 (ukuran area yang tetap tajam)
    val orientation: Int
)

/**
 * Blur latar belakang: area elips di sekitar subjek tetap tajam, sisanya diburamkan
 * dengan transisi halus. Dipakai untuk foto (preview memakai shader di CameraScreen).
 */
object Bokeh {

    fun apply(jpeg: ByteArray, p: DepthParams): ByteArray? {
        val opts = BitmapFactory.Options().apply { inMutable = true }
        var base = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, opts) ?: return null

        // putar sampai tegak sesuai orientasi sensor
        if (p.orientation != 0) {
            val m = Matrix().apply { postRotate(p.orientation.toFloat()) }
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

        // salinan buram: perkecil, blur, lalu besarkan lagi
        val sw = minOf(640, w)
        val sh = (h * sw.toFloat() / w).roundToInt().coerceAtLeast(1)
        val small = Bitmap.createScaledBitmap(base, sw, sh, true)
        val px = IntArray(sw * sh)
        small.getPixels(px, 0, sw, 0, 0, sw, sh)
        if (small !== base) small.recycle()
        boxBlur(px, sw, sh, maxOf(1, (p.blur * 0.03f * sw).roundToInt()))
        val blurSmall = Bitmap.createBitmap(px, sw, sh, Bitmap.Config.ARGB_8888)
        val blurred = Bitmap.createScaledBitmap(blurSmall, w, h, true)
        if (blurred !== blurSmall) blurSmall.recycle()

        // topeng: tajam di tengah elips, buram di luar
        val cx = p.u * w
        val cy = p.v * h
        val rx = w * (0.15f + 0.35f * p.area)
        val canvas = Canvas(base)
        val layer = canvas.saveLayer(0f, 0f, w.toFloat(), h.toFloat(), null)
        canvas.drawBitmap(blurred, 0f, 0f, null)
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
        canvas.restoreToCount(layer)
        blurred.recycle()

        val out = ByteArrayOutputStream(jpeg.size)
        base.compress(Bitmap.CompressFormat.JPEG, 95, out)
        base.recycle()
        return out.toByteArray()
    }

    // ---------- box blur 3x (hampir sama dengan gaussian) ----------

    private fun boxBlur(px: IntArray, w: Int, h: Int, r: Int) {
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
