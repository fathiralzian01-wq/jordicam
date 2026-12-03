package com.jordi.jordicam2

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.roundToInt

private const val DEG_PER_LN = 32f            // derajat putaran per satu satuan ln(zoom)
private const val THETA_MAX = 62f
private val LABELS = floatArrayOf(0.5f, 1f, 2f, 3f, 5f, 10f, 20f, 30f, 50f, 100f)

private fun fmtValue(z: Float): String =
    if (abs(z - z.roundToInt()) < 0.05f) "${z.roundToInt()}×" else String.format(Locale.US, "%.1f×", z)

private fun fmtLabel(v: Float): String = if (v < 1f) ".5" else "${v.roundToInt()}"

/**
 * Dial zoom ala iPhone: busur setengah lingkaran dengan garis skala.
 * Geser kiri/kanan untuk memutar dial dan mengubah zoom. Angka kuning = zoom saat ini.
 */
@Composable
fun ZoomDial(
    zoom: Float,
    zoomMin: Float,
    zoomMax: Float,
    onZoom: (Float) -> Unit,
    /** Tambahan tinggi ke bawah: piringan diperpanjang sampai tepi bawah layar (posisi atas dial tidak berubah). */
    fillBelow: Dp = 0.dp,
    modifier: Modifier = Modifier
) {
    val curZoom by rememberUpdatedState(zoom)
    val onZoomNow by rememberUpdatedState(onZoom)
    val yellow = Color(0xFFFFD60A)
    val labelPaint = remember {
        Paint().apply {
            isAntiAlias = true
            textAlign = Paint.Align.CENTER
            color = android.graphics.Color.WHITE
            typeface = Typeface.DEFAULT_BOLD
        }
    }
    val valuePaint = remember {
        Paint().apply {
            isAntiAlias = true
            textAlign = Paint.Align.CENTER
            color = 0xFFFFD60A.toInt()
            typeface = Typeface.DEFAULT_BOLD
            setShadowLayer(8f, 0f, 0f, 0xAA000000.toInt())
        }
    }

    Canvas(
        modifier
            .fillMaxWidth()
            .height(170.dp + fillBelow)
            .clipToBounds()
            .pointerInput(zoomMin, zoomMax) {
                var raw = 0f
                detectHorizontalDragGestures(
                    onDragStart = { raw = ln(curZoom.coerceAtLeast(0.01f)) }
                ) { change, dx ->
                    change.consume()
                    val r = size.width * 0.7f
                    val k = DEG_PER_LN * (Math.PI.toFloat() / 180f)
                    // geser ke kanan = dial berputar ke kanan = zoom turun (seperti memutar roda)
                    raw = (raw - dx / (r * k)).coerceIn(ln(zoomMin), ln(zoomMax))
                    var z = exp(raw)
                    for (v in LABELS) if (abs(raw - ln(v)) < 0.012f) z = v   // "klik" di nilai preset
                    onZoomNow(z.coerceIn(zoomMin, zoomMax))
                }
            }
    ) {
        val w = size.width
        val r = w * 0.7f
        val cx = w / 2f
        val top = 52.dp.toPx()
        val cy = top + r
        val pivot = Offset(cx, cy)
        val lCur = ln(zoom.coerceAtLeast(0.01f))
        val tickTop = top + 6.dp.toPx()

        // piringan hitam transparan (hitam, opasitas 55%)
        drawCircle(Color(0x8C000000), radius = r, center = pivot)

        // garis kecil (setiap ~4,5% zoom)
        val step = 0.045f
        val i0 = floor(ln(zoomMin) / step).toInt()
        val i1 = ceil(ln(zoomMax) / step).toInt()
        for (i in i0..i1) {
            val l = i * step
            val z = exp(l)
            if (z < zoomMin - 0.005f || z > zoomMax + 0.01f) continue
            var nearLabel = false
            for (v in LABELS) if (abs(l - ln(v)) < 0.02f) nearLabel = true
            if (nearLabel) continue
            val th = (l - lCur) * DEG_PER_LN
            if (abs(th) > THETA_MAX) continue
            rotate(th, pivot) {
                drawLine(
                    Color.White.copy(alpha = 0.45f),
                    Offset(cx, tickTop), Offset(cx, tickTop + 8.dp.toPx()),
                    strokeWidth = 1.2.dp.toPx(), cap = StrokeCap.Round
                )
            }
        }

        // garis besar + angka (0.5, 1, 2, 3, 5, 10, ...)
        labelPaint.textSize = 12.sp.toPx()
        for (v in LABELS) {
            if (v < zoomMin - 0.01f || v > zoomMax + 0.01f) continue
            val th = (ln(v) - lCur) * DEG_PER_LN
            if (abs(th) > THETA_MAX) continue
            rotate(th, pivot) {
                drawLine(
                    Color.White,
                    Offset(cx, tickTop), Offset(cx, tickTop + 14.dp.toPx()),
                    strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round
                )
                drawContext.canvas.nativeCanvas.drawText(
                    fmtLabel(v), cx, tickTop + 14.dp.toPx() + 18.dp.toPx(), labelPaint
                )
            }
        }

        // penanda kuning di tengah + nilai zoom
        drawLine(
            yellow,
            Offset(cx, top - 2.dp.toPx()), Offset(cx, top + 26.dp.toPx()),
            strokeWidth = 2.6.dp.toPx(), cap = StrokeCap.Round
        )
        valuePaint.textSize = 20.sp.toPx()
        drawContext.canvas.nativeCanvas.drawText(fmtValue(zoom), cx, top - 12.dp.toPx(), valuePaint)
    }
}
