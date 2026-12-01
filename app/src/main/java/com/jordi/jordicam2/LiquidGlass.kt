package com.jordi.jordicam2

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/**
 * Pengaturan kaca. liquid = 0..1
 *  0   -> kaca tipis dan datar (seperti frosted biasa)
 *  1   -> kaca paling "liquid": lebih bening, pantulan cahaya kuat, tepi bercahaya tebal,
 *         bayangan lebih dalam, dan animasi tekan lebih kenyal.
 */
@Immutable
class GlassStyle(val liquid: Float = 0.6f, val dark: Float = 0.35f)

val LocalGlass = compositionLocalOf { GlassStyle() }

/**
 * Kaca ala iOS "Liquid Glass".
 * Lapisan: bayangan -> scrim gelap tipis (supaya teks tetap terbaca) -> isi kaca -> kilau cahaya di atas
 * -> pendar di bawah -> tepi bercahaya bergradasi.
 * Kegelapan (hitam) kaca diatur lewat GlassStyle.dark; [darken] = false melewatkannya (dipakai lensa penanda mode).
 * [strength] mengalikan keburaman isi kaca (dipakai misalnya untuk lensa penanda mode yang aktif).
 */
fun Modifier.liquidGlass(shape: Shape, strength: Float = 1f, darken: Boolean = true): Modifier = composed {
    val l = LocalGlass.current.liquid.coerceIn(0f, 1f)
    val d = LocalGlass.current.dark.coerceIn(0f, 1f)
    val s = strength.coerceAtLeast(0.2f)

    val fillTop = ((0.20f - 0.07f * l) * s).coerceIn(0f, 0.9f)
    val fillBottom = ((0.08f - 0.02f * l) * s).coerceIn(0f, 0.9f)
    // lapisan hitam di bawah kaca: 0 = bening, 1 = hampir hitam pekat
    val scrim = if (darken) (0.04f + 0.78f * d).coerceIn(0f, 1f) else 0f
    val rim = (0.35f + 0.55f * l).coerceIn(0f, 1f)
    val rimWidth = (0.7f + 0.9f * l).dp
    val specular = (0.32f * l * s).coerceIn(0f, 0.6f)
    val glow = (0.14f * l).coerceIn(0f, 1f)

    this
        .shadow(
            elevation = (3f + 9f * l).dp,
            shape = shape,
            clip = false,
            ambientColor = Color.Black.copy(alpha = 0.20f),
            spotColor = Color.Black.copy(alpha = 0.30f)
        )
        .clip(shape)
        .background(Color.Black.copy(alpha = scrim))
        .background(
            Brush.verticalGradient(
                listOf(Color.White.copy(alpha = fillTop), Color.White.copy(alpha = fillBottom))
            )
        )
        .drawBehind {
            if (specular > 0f) {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(Color.White.copy(alpha = specular), Color.Transparent),
                        center = Offset(size.width * 0.28f, 0f),
                        radius = size.maxDimension * 0.75f
                    )
                )
            }
            if (glow > 0f) {
                drawRect(
                    brush = Brush.verticalGradient(
                        0.55f to Color.Transparent,
                        1f to Color.White.copy(alpha = glow)
                    )
                )
            }
        }
        .border(
            width = rimWidth,
            brush = Brush.linearGradient(
                listOf(
                    Color.White.copy(alpha = rim),
                    Color.White.copy(alpha = 0.06f),
                    Color.White.copy(alpha = (rim * 0.55f).coerceIn(0f, 1f))
                )
            ),
            shape = shape
        )
}
