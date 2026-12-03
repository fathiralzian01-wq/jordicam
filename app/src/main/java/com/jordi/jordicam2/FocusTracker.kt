package com.jordi.jordicam2

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import kotlinx.coroutines.CompletableDeferred
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Kotak objek hasil pelacakan, koordinat 0..1 relatif terhadap gambar yang dianalisis. */
class TrackBox(
    val left: Float, val top: Float, val right: Float, val bottom: Float,
    /** Topeng objek (1 = objek, 0 = lainnya) seukuran frame yang dianalisis; null kalau tidak disimpan. */
    val mask: FloatArray? = null, val mw: Int = 0, val mh: Int = 0
) {
    val cx: Float get() = (left + right) / 2f
    val cy: Float get() = (top + bottom) / 2f
}

/** Memilih SATU objek (bagian yang tersambung) dari peta objek AI, berdasarkan titik yang diketuk. */
object SubjectPick {
    /**
     * conf = peta keyakinan objek (0..1) seukuran w x h. (px, py) = titik 0..1.
     * Mengembalikan seluruh objek yang memuat / terdekat dengan titik itu; null kalau tidak ada objek di dekat titik
     * atau ukurannya di luar [minFrac, maxFrac] dari luas gambar.
     */
    fun component(conf: FloatArray, w: Int, h: Int, px: Float, py: Float, minFrac: Float, maxFrac: Float): TrackBox? {
        val sx = (px * w).roundToInt().coerceIn(0, w - 1)
        val sy = (py * h).roundToInt().coerceIn(0, h - 1)
        val maxR = (max(w, h) * 0.12f).toInt().coerceAtLeast(3)
        var seed = -1
        search@ for (r in 0..maxR) {
            for (dy in -r..r) {
                for (dx in -r..r) {
                    if (max(abs(dx), abs(dy)) != r) continue
                    val x = sx + dx
                    val y = sy + dy
                    if (x < 0 || y < 0 || x >= w || y >= h) continue
                    if (conf[y * w + x] > 0.5f) { seed = y * w + x; break@search }
                }
            }
        }
        if (seed < 0) return null

        val stack = IntArray(w * h)
        val seen = BooleanArray(w * h)
        val mask = FloatArray(w * h)
        var sp = 0
        stack[sp++] = seed
        seen[seed] = true
        var minX = w; var maxX = 0; var minY = h; var maxY = 0
        var count = 0
        while (sp > 0) {
            val p = stack[--sp]
            val x = p % w
            val y = p / w
            count++
            mask[p] = 1f
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
            if (x > 0 && !seen[p - 1] && conf[p - 1] > 0.5f) { seen[p - 1] = true; stack[sp++] = p - 1 }
            if (x < w - 1 && !seen[p + 1] && conf[p + 1] > 0.5f) { seen[p + 1] = true; stack[sp++] = p + 1 }
            if (y > 0 && !seen[p - w] && conf[p - w] > 0.5f) { seen[p - w] = true; stack[sp++] = p - w }
            if (y < h - 1 && !seen[p + w] && conf[p + w] > 0.5f) { seen[p + w] = true; stack[sp++] = p + w }
        }
        if (count < w * h * minFrac || count > w * h * maxFrac) return null
        return TrackBox(
            minX / w.toFloat(), minY / h.toFloat(), (maxX + 1) / w.toFloat(), (maxY + 1) / h.toFloat(),
            mask, w, h
        )
    }
}

/**
 * Pelacak objek untuk fokus: cari objek utama di sekitar titik yang diketuk (Subject Segmentation),
 * lalu ambil seluruh bentuk objek itu (bukan hanya satu titik) sebagai kotak.
 */
class FocusTracker {
    private val seg = SubjectSegmentation.getClient(
        SubjectSegmenterOptions.Builder().enableForegroundConfidenceMask().build()
    )

    /** (px, py) = titik objek pada frame, 0..1. Mengembalikan null kalau objek tidak ditemukan. */
    suspend fun find(frame: Bitmap, px: Float, py: Float): TrackBox? {
        val w = frame.width
        val h = frame.height
        val done = CompletableDeferred<FloatArray?>()
        seg.process(InputImage.fromBitmap(frame, 0))
            .addOnSuccessListener { r ->
                val buf = r.foregroundConfidenceMask
                if (buf == null || buf.limit() < w * h) {
                    done.complete(null)
                } else {
                    buf.rewind()
                    val a = FloatArray(w * h)
                    buf.get(a)
                    done.complete(a)
                }
            }
            .addOnFailureListener { done.complete(null) }
        val m = done.await() ?: return null

        return SubjectPick.component(m, w, h, px, py, 0.01f, 0.85f)
    }

    fun close() {
        try { seg.close() } catch (_: Throwable) {}
    }
}
