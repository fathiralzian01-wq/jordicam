package com.jordi.jordicam2

import android.content.Context
import android.graphics.Bitmap
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Grid komposisi 3x3 (aturan sepertiga). */
@Composable
fun GridOverlay(modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxSize()) {
        val col = Color.White.copy(alpha = 0.45f)
        val sw = 1.dp.toPx()
        for (i in 1..2) {
            val x = size.width * i / 3f
            val y = size.height * i / 3f
            drawLine(col, Offset(x, 0f), Offset(x, size.height), sw)
            drawLine(col, Offset(0f, y), Offset(size.width, y), sw)
        }
    }
}

/** Waterpass: garis tengah ikut miring mengikuti ponsel, jadi kuning kalau sudah lurus (seperti iPhone). */
@Composable
fun LevelOverlay(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var dev by remember { mutableStateOf(0f) }
    var flat by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val sensor = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val ax = e.values[0]
                val ay = e.values[1]
                val az = e.values[2]
                val g = sqrt(ax * ax + ay * ay + az * az)
                flat = abs(az) > g * 0.9f
                val raw = Math.toDegrees(atan2(ax.toDouble(), ay.toDouble())).toFloat()
                // selisih dari posisi tegak/lanskap terdekat (kelipatan 90 derajat)
                val nearest = (raw / 90f).roundToInt() * 90f
                dev += ((raw - nearest) - dev) * 0.25f
            }
            override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {}
        }
        if (sensor != null) sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        onDispose { sm.unregisterListener(listener) }
    }

    Canvas(modifier.size(280.dp, 60.dp)) {
        if (flat) return@Canvas
        val cx = size.width / 2f
        val cy = size.height / 2f
        val isLevel = abs(dev) < 1f
        val col = if (isLevel) Color(0xFFFFD60A) else Color.White.copy(alpha = 0.9f)
        val half = 64.dp.toPx()
        val sw = 2.dp.toPx()
        val ref = Color.White.copy(alpha = 0.55f)
        drawLine(ref, Offset(cx - half - 40.dp.toPx(), cy), Offset(cx - half - 12.dp.toPx(), cy), sw, StrokeCap.Round)
        drawLine(ref, Offset(cx + half + 12.dp.toPx(), cy), Offset(cx + half + 40.dp.toPx(), cy), sw, StrokeCap.Round)
        rotate(dev, Offset(cx, cy)) {
            drawLine(col, Offset(cx - half, cy), Offset(cx + half, cy), sw * 1.4f, StrokeCap.Round)
        }
    }
}

/** Hitung histogram terang (32 batang, 0..1) dari bitmap kecil. */
fun histogramOf(bmp: Bitmap, bins: Int = 32): FloatArray {
    val w = bmp.width
    val h = bmp.height
    val px = IntArray(w * h)
    bmp.getPixels(px, 0, w, 0, 0, w, h)
    val cnt = IntArray(bins)
    for (c in px) {
        val y = 0.299f * ((c shr 16) and 0xFF) + 0.587f * ((c shr 8) and 0xFF) + 0.114f * (c and 0xFF)
        cnt[(y * bins / 256f).toInt().coerceIn(0, bins - 1)]++
    }
    var mx = 1
    for (v in cnt) if (v > mx) mx = v
    return FloatArray(bins) { sqrt(cnt[it].toFloat() / mx) }
}

/** Histogram cahaya langsung. */
@Composable
fun HistogramOverlay(bins: FloatArray?, modifier: Modifier = Modifier) {
    Canvas(modifier.size(112.dp, 56.dp)) {
        drawRoundRect(Color.Black.copy(alpha = 0.38f), size = size, cornerRadius = CornerRadius(10.dp.toPx()))
        val b = bins ?: return@Canvas
        val pad = 6.dp.toPx()
        val bw = (size.width - pad * 2) / b.size
        val maxH = size.height - pad * 2
        for (i in b.indices) {
            val hh = (b[i] * maxH).coerceAtLeast(1f)
            drawRect(
                Color.White.copy(alpha = 0.85f),
                topLeft = Offset(pad + i * bw, size.height - pad - hh),
                size = Size(bw * 0.8f, hh)
            )
        }
    }
}
