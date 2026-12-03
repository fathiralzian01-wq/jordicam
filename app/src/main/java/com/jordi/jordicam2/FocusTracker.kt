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
class TrackBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val cx: Float get() = (left + right) / 2f
    val cy: Float get() = (top + bottom) / 2f
}

/**
 * Pelacak objek untuk fokus: cari objek utama di sekitar titik yang diketuk (Subject Segmentation),
 * lalu ambil seluruh bentuk objek itu (bukan hanya satu titik) sebagai kotak.
 */
class FocusTracker {
    private val seg = SubjectSegmentation.getClient(
        SubjectSegmenterOptions.Builder().enableForegroundConfidenceMask().build()
    )
    private var stack = IntArray(0)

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

        // cari piksel objek terdekat dari titik sentuhan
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
                    if (m[y * w + x] > 0.5f) { seed = y * w + x; break@search }
                }
            }
        }
        if (seed < 0) return null

        // isi dari titik itu: ambil seluruh bagian objek yang tersambung
        if (stack.size < w * h) stack = IntArray(w * h)
        val seen = BooleanArray(w * h)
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
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
            if (x > 0 && !seen[p - 1] && m[p - 1] > 0.5f) { seen[p - 1] = true; stack[sp++] = p - 1 }
            if (x < w - 1 && !seen[p + 1] && m[p + 1] > 0.5f) { seen[p + 1] = true; stack[sp++] = p + 1 }
            if (y > 0 && !seen[p - w] && m[p - w] > 0.5f) { seen[p - w] = true; stack[sp++] = p - w }
            if (y < h - 1 && !seen[p + w] && m[p + w] > 0.5f) { seen[p + w] = true; stack[sp++] = p + w }
        }
        // terlalu kecil (bintik) atau hampir seluruh layar (bukan objek tunggal)
        if (count < w * h * 0.01f || count > w * h * 0.85f) return null
        return TrackBox(minX / w.toFloat(), minY / h.toFloat(), (maxX + 1) / w.toFloat(), (maxY + 1) / h.toFloat())
    }

    fun close() {
        try { seg.close() } catch (_: Throwable) {}
    }
}
