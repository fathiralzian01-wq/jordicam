package com.jordi.jordicam2

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/**
 * Efek "liquid glass": lapisan gelap tipis (biar teks terbaca), gradasi putih
 * (pantulan cahaya dari atas), border highlight di tepi, dan bayangan lembut.
 */
fun Modifier.glass(shape: Shape, strength: Float = 1f): Modifier = this
    .shadow(
        elevation = 16.dp,
        shape = shape,
        clip = false,
        ambientColor = Color.Black.copy(alpha = 0.30f),
        spotColor = Color.Black.copy(alpha = 0.30f)
    )
    .clip(shape)
    .background(Color.Black.copy(alpha = 0.18f * strength))
    .background(
        Brush.verticalGradient(
            listOf(Color.White.copy(alpha = 0.26f), Color.White.copy(alpha = 0.08f))
        )
    )
    .border(
        width = 1.2.dp,
        brush = Brush.linearGradient(
            listOf(
                Color.White.copy(alpha = 0.85f),
                Color.White.copy(alpha = 0.08f),
                Color.White.copy(alpha = 0.45f)
            )
        ),
        shape = shape
    )
