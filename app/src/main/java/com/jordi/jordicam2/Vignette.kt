package com.jordi.jordicam2

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Vignet: sudut gambar digelapkan dengan gradien berbentuk elips yang mengikuti bentuk gambar.
 * Dipakai untuk preview (overlay) dan foto hasil, dengan rumus yang sama supaya tampilannya cocok.
 */
object Vignette {
    /** level 1..3 -> kekuatan 0..1 (lembut, sedang, kuat). */
    fun strength(level: Int): Float = when (level) {
        1 -> 0.35f
        2 -> 0.60f
        3 -> 0.85f
        else -> 0f
    }

    fun label(level: Int): String = when (level) {
        1 -> "Lembut"
        2 -> "Sedang"
        3 -> "Kuat"
        else -> "Mati"
    }

    /** Cat gradien untuk area w x h. */
    fun paint(w: Float, h: Float, strength: Float): Paint {
        val a = (255f * strength).toInt().coerceIn(0, 255)
        val colors = intArrayOf(
            Color.argb(0, 0, 0, 0),
            Color.argb(0, 0, 0, 0),
            Color.argb((a * 0.35f).toInt(), 0, 0, 0),
            Color.argb(a, 0, 0, 0)
        )
        val stops = floatArrayOf(0f, 0.40f, 0.70f, 1f)
        // gradien lingkaran di ruang 0..1 lalu diregangkan ke w x h (elips); sudut = jarak 0,7071 = 100%
        val shader = RadialGradient(0.5f, 0.5f, 0.7071f, colors, stops, Shader.TileMode.CLAMP)
        shader.setLocalMatrix(Matrix().apply { setScale(w, h) })
        return Paint().apply { this.shader = shader }
    }

    /** Tambahkan vignet ke JPEG. Orientasi EXIF dipertahankan. null = gagal. */
    fun apply(bytes: ByteArray, strength: Float, cacheDir: File): ByteArray? {
        if (strength <= 0f) return bytes
        val opts = BitmapFactory.Options().apply {
            inMutable = true
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        try {
            // bentuk elips tidak berubah saat diputar 90 derajat, jadi tidak perlu memutar piksel
            Canvas(bmp).drawRect(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat(), paint(bmp.width.toFloat(), bmp.height.toFloat(), strength))
            val bos = ByteArrayOutputStream(bytes.size)
            bmp.compress(Bitmap.CompressFormat.JPEG, 95, bos)
            return withOrientation(bytes, bos.toByteArray(), cacheDir)
        } finally {
            bmp.recycle()
        }
    }

    /** Menyalin tag orientasi EXIF dari JPEG asli ke JPEG baru (hasil kompres tidak punya EXIF). */
    private fun withOrientation(original: ByteArray, fresh: ByteArray, cacheDir: File): ByteArray {
        val orientation = try {
            ExifInterface(ByteArrayInputStream(original))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (_: Throwable) {
            ExifInterface.ORIENTATION_NORMAL
        }
        if (orientation == ExifInterface.ORIENTATION_NORMAL || orientation == ExifInterface.ORIENTATION_UNDEFINED) return fresh
        val f = File.createTempFile("vig", ".jpg", cacheDir)
        return try {
            f.writeBytes(fresh)
            val ex = ExifInterface(f.absolutePath)
            ex.setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
            ex.saveAttributes()
            f.readBytes()
        } catch (_: Throwable) {
            fresh
        } finally {
            f.delete()
        }
    }
}
