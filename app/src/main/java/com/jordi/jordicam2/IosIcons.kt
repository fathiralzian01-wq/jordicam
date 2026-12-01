package com.jordi.jordicam2

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/*
 * Ikon bergaya iPhone (garis tipis, ujung bulat), digambar langsung dengan Canvas
 * supaya tidak bergantung pada paket ikon Material.
 */

private fun DrawScope.slash(tint: Color, sw: Float) {
    val s = size.minDimension
    drawLine(tint, Offset(s * 0.12f, s * 0.10f), Offset(s * 0.88f, s * 0.90f), sw, StrokeCap.Round)
}

/** Foto Live: cincin putus-putus + cincin + titik tengah. Dicoret kalau mati. */
@Composable
fun LiveIcon(tint: Color, on: Boolean, size: Dp = 24.dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        val c = center
        val sw = s * 0.075f
        val r1 = s * 0.46f
        val unit = (2.0 * PI * r1).toFloat() / 22f
        drawCircle(
            tint, radius = r1, center = c,
            style = Stroke(sw, pathEffect = PathEffect.dashPathEffect(floatArrayOf(unit * 0.5f, unit * 0.5f)))
        )
        drawCircle(tint, radius = s * 0.29f, center = c, style = Stroke(sw))
        drawCircle(tint, radius = s * 0.10f, center = c)
        if (!on) slash(tint, sw)
    }
}

private fun boltPath(s: Float): Path = Path().apply {
    val k = s / 24f
    moveTo(13.6f * k, 1.5f * k)
    lineTo(5f * k, 13.4f * k)
    lineTo(10.9f * k, 13.4f * k)
    lineTo(9.7f * k, 22.5f * k)
    lineTo(19f * k, 10.2f * k)
    lineTo(13.2f * k, 10.2f * k)
    close()
}

/** Petir flash: kosong + coret = mati, penuh = nyala, penuh + huruf A = otomatis. */
@Composable
fun FlashIcon(tint: Color, mode: FlashMode, size: Dp = 24.dp) {
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val s = this.size.minDimension
            val sw = s * 0.075f
            val p = boltPath(s)
            if (mode == FlashMode.OFF) {
                drawPath(p, tint, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
                slash(tint, sw)
            } else {
                drawPath(p, tint)
            }
        }
        if (mode == FlashMode.AUTO) {
            Text(
                "A", color = tint, fontSize = (size.value * 0.36f).sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.BottomEnd)
            )
        }
    }
}

/** Timer: stopwatch. */
@Composable
fun TimerIcon(tint: Color, size: Dp = 24.dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        val sw = s * 0.075f
        val c = Offset(s / 2f, s * 0.57f)
        drawCircle(tint, radius = s * 0.37f, center = c, style = Stroke(sw))
        drawLine(tint, Offset(s * 0.40f, s * 0.08f), Offset(s * 0.60f, s * 0.08f), sw, StrokeCap.Round)
        drawLine(tint, Offset(s * 0.5f, s * 0.08f), Offset(s * 0.5f, s * 0.20f), sw, StrokeCap.Round)
        drawLine(tint, c, Offset(c.x, c.y - s * 0.21f), sw, StrokeCap.Round)
    }
}

/** Exposure: lingkaran dengan garis diagonal, tanda + dan -. */
@Composable
fun ExposureIcon(tint: Color, size: Dp = 24.dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        val sw = s * 0.075f
        val c = center
        val r = s * 0.44f
        val d = r * 0.707f
        drawCircle(tint, radius = r, center = c, style = Stroke(sw))
        drawLine(tint, Offset(c.x - d, c.y + d), Offset(c.x + d, c.y - d), sw, StrokeCap.Round)
        val k = s * 0.085f
        val p = Offset(c.x - r * 0.38f, c.y - r * 0.38f)
        drawLine(tint, Offset(p.x - k, p.y), Offset(p.x + k, p.y), sw, StrokeCap.Round)
        drawLine(tint, Offset(p.x, p.y - k), Offset(p.x, p.y + k), sw, StrokeCap.Round)
        val m = Offset(c.x + r * 0.38f, c.y + r * 0.38f)
        drawLine(tint, Offset(m.x - k, m.y), Offset(m.x + k, m.y), sw, StrokeCap.Round)
    }
}

/** Ganti kamera: dua panah melingkar. */
@Composable
fun FlipIcon(tint: Color, size: Dp = 28.dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        val c = center
        val r = s * 0.34f
        val sw = s * 0.085f
        val deg = PI.toFloat() / 180f
        fun arrowArc(startDeg: Float) {
            val sweep = 130f
            drawArc(
                tint, startAngle = startDeg, sweepAngle = sweep, useCenter = false,
                topLeft = Offset(c.x - r, c.y - r), size = Size(2f * r, 2f * r),
                style = Stroke(sw, cap = StrokeCap.Round)
            )
            val e = (startDeg + sweep) * deg
            val ex = c.x + r * cos(e)
            val ey = c.y + r * sin(e)
            val tx = -sin(e)
            val ty = cos(e)
            val nx = cos(e)
            val ny = sin(e)
            val a = s * 0.13f
            val head = Path().apply {
                moveTo(ex + tx * a * 1.1f, ey + ty * a * 1.1f)
                lineTo(ex + nx * a, ey + ny * a)
                lineTo(ex - nx * a, ey - ny * a)
                close()
            }
            drawPath(head, tint)
        }
        arrowArc(200f)
        arrowArc(20f)
    }
}

/** Styles: tiga kotak bertumpuk. */
@Composable
fun StylesIcon(tint: Color, size: Dp = 24.dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        val sw = s * 0.07f
        val side = s * 0.50f
        for (i in 0..2) {
            drawRoundRect(
                tint.copy(alpha = if (i == 2) 1f else 0.6f),
                topLeft = Offset(s * (0.08f + 0.17f * i), s * (0.42f - 0.15f * i)),
                size = Size(side, side),
                cornerRadius = CornerRadius(s * 0.09f),
                style = Stroke(sw)
            )
        }
    }
}

/** Grid: kotak dengan garis sepertiga. */
@Composable
fun GridIcon(tint: Color, size: Dp = 24.dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        val sw = s * 0.065f
        val a = s * 0.10f
        val b = s * 0.90f
        drawRoundRect(
            tint, topLeft = Offset(a, a), size = Size(b - a, b - a),
            cornerRadius = CornerRadius(s * 0.14f), style = Stroke(sw)
        )
        val t1 = a + (b - a) / 3f
        val t2 = a + 2f * (b - a) / 3f
        drawLine(tint, Offset(t1, a), Offset(t1, b), sw)
        drawLine(tint, Offset(t2, a), Offset(t2, b), sw)
        drawLine(tint, Offset(a, t1), Offset(b, t1), sw)
        drawLine(tint, Offset(a, t2), Offset(b, t2), sw)
    }
}

/** Level: dua garis pendek di sisi dan satu garis tengah. */
@Composable
fun LevelIcon(tint: Color, size: Dp = 24.dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        val sw = s * 0.085f
        val y = s * 0.5f
        drawLine(tint.copy(alpha = 0.7f), Offset(s * 0.06f, y), Offset(s * 0.24f, y), sw, StrokeCap.Round)
        drawLine(tint.copy(alpha = 0.7f), Offset(s * 0.76f, y), Offset(s * 0.94f, y), sw, StrokeCap.Round)
        drawLine(tint, Offset(s * 0.32f, y), Offset(s * 0.68f, y), sw * 1.3f, StrokeCap.Round)
    }
}

/** HDR: tulisan HDR dalam kotak. */
@Composable
fun HdrBadge(tint: Color, size: Dp = 24.dp) {
    Box(
        Modifier.size(width = size * 1.2f, height = size * 0.78f)
            .border(1.5.dp, tint, RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center
    ) {
        Text("HDR", color = tint, fontSize = (size.value * 0.36f).sp, fontWeight = FontWeight.Bold)
    }
}

/** Depth / Potret: lingkaran dengan huruf ƒ. */
@Composable
fun DepthIcon(tint: Color, size: Dp = 24.dp) {
    Box(
        Modifier.size(size).border(1.6.dp, tint, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            "ƒ", color = tint, fontSize = (size.value * 0.62f).sp,
            fontStyle = FontStyle.Italic, fontFamily = FontFamily.Serif
        )
    }
}
