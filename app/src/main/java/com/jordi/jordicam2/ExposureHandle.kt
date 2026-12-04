package com.jordi.jordicam2

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val SunYellow = Color(0xFFFFD60A)

/**
 * Pengatur exposure di samping kotak fokus (gaya iPhone): ikon matahari di garis vertikal.
 * Geser matahari ke atas = lebih terang, ke bawah = lebih gelap.
 *
 * @param pos        titik tengah kotak fokus (piksel, koordinat layar)
 * @param ev         indeks kompensasi exposure saat ini (CameraEngine.ev)
 * @param evMin      indeks terendah (CameraEngine.evMin)
 * @param evMax      indeks tertinggi (CameraEngine.evMax)
 * @param evStep     besar 1 indeks dalam EV (CameraEngine.evStep)
 * @param onEv       dipanggil dengan indeks baru saat digeser
 * @param onInteract dipanggil setiap kali disentuh, untuk menahan kotak fokus supaya tidak cepat hilang
 */
@Composable
fun FocusExposureHandle(
    pos: Offset,
    ev: Int,
    evMin: Int,
    evMax: Int,
    evStep: Float,
    onEv: (Int) -> Unit,
    onInteract: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (evMax <= evMin) return           // perangkat tidak mendukung kompensasi exposure
    val density = LocalDensity.current
    val screenW = LocalContext.current.resources.displayMetrics.widthPixels
    val boxHalf = with(density) { 36.dp.toPx() }          // setengah lebar kotak fokus (72dp)
    val lineLen = 150.dp
    val lineLenPx = with(density) { lineLen.toPx() }
    val hit = 56.dp
    val hitPx = with(density) { hit.toPx() }

    // di kanan kotak fokus; kalau terlalu dekat tepi kanan, pindah ke kiri
    val gap = with(density) { 22.dp.toPx() }
    val rightX = pos.x + boxHalf + gap
    val x = if (rightX + hitPx / 2f > screenW) pos.x - boxHalf - gap else rightX

    val evNow by rememberUpdatedState(ev)
    val fraction = ((ev - evMin).toFloat() / (evMax - evMin)).coerceIn(0f, 1f)
    // atas = terang (fraction 1), bawah = gelap (fraction 0)
    val sunY = pos.y + lineLenPx / 2f - fraction * lineLenPx

    Box(
        modifier
            .offset { IntOffset((x - hitPx / 2f).roundToInt(), (pos.y - lineLenPx / 2f - hitPx / 4f).roundToInt()) }
            .width(hit)
            .height(lineLen + hit / 2)
            .pointerInput(evMin, evMax) {
                detectVerticalDragGestures(
                    onDragStart = { onInteract() }
                ) { change, dy ->
                    change.consume()
                    onInteract()
                    // geser ke atas (dy negatif) = lebih terang
                    val delta = -dy / lineLenPx * (evMax - evMin)
                    val cur = evNow + delta
                    onEv(cur.roundToInt().coerceIn(evMin, evMax))
                }
            }
    ) {
        Canvas(Modifier.width(hit).height(lineLen + hit / 2)) {
            val cx = size.width / 2f
            val top = hitPx / 4f
            val sy = sunY - (pos.y - lineLenPx / 2f - hitPx / 4f)
            val lineW = 1.6.dp.toPx()
            val r = 7.dp.toPx()
            // garis, terputus di sekitar matahari
            drawLine(SunYellow.copy(alpha = 0.9f), Offset(cx, top), Offset(cx, (sy - r - 6.dp.toPx()).coerceAtLeast(top)), strokeWidth = lineW, cap = StrokeCap.Round)
            drawLine(SunYellow.copy(alpha = 0.9f), Offset(cx, (sy + r + 6.dp.toPx()).coerceAtMost(top + lineLenPx)), Offset(cx, top + lineLenPx), strokeWidth = lineW, cap = StrokeCap.Round)
            // matahari: lingkaran + 8 sinar
            drawCircle(SunYellow, radius = r, center = Offset(cx, sy), style = Stroke(1.8.dp.toPx()))
            for (i in 0 until 8) {
                val a = i * PI.toFloat() / 4f
                drawLine(
                    SunYellow,
                    Offset(cx + cos(a) * (r + 3.dp.toPx()), sy + sin(a) * (r + 3.dp.toPx())),
                    Offset(cx + cos(a) * (r + 7.dp.toPx()), sy + sin(a) * (r + 7.dp.toPx())),
                    strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round
                )
            }
        }
        // nilai EV, di samping ikon matahari
        val evText = String.format(Locale.US, "%+.1f", ev * evStep)
        val boxTop = pos.y - lineLenPx / 2f - hitPx / 4f
        val textX = hitPx / 2f + with(density) { 12.dp.toPx() }
        val textY = sunY - boxTop - with(density) { 9.dp.toPx() }
        Text(
            evText, color = SunYellow, fontSize = 12.sp,
            modifier = Modifier.offset { IntOffset(textX.roundToInt(), textY.roundToInt()) }
        )
    }
}
