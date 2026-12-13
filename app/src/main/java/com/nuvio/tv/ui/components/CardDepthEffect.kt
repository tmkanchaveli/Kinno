package com.nuvio.tv.ui.components

import androidx.compose.foundation.border
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

val LocalCardDepthEnabled = staticCompositionLocalOf { false }

private val cardDepthEdge = Brush.verticalGradient(
    listOf(Color.White.copy(alpha = 0.28f), Color.White.copy(alpha = 0.0924f), Color.Transparent)
)

fun Modifier.nuvioCardDepth(
    shape: Shape,
    enabled: Boolean,
    fallbackBorderAlpha: Float = 0f
): Modifier {
    if (!enabled) {
        return if (fallbackBorderAlpha > 0f) {
            border(1.dp, Color.White.copy(alpha = fallbackBorderAlpha), shape)
        } else {
            this
        }
    }
    return border(1.dp, cardDepthEdge, shape).drawWithCache {
        val sheenSize = Size(size.width, size.height * 0.22f)
        val sheen = if (sheenSize.height > 0f) {
            Brush.verticalGradient(
                colors = listOf(Color.White.copy(alpha = 0.10f), Color.Transparent),
                endY = sheenSize.height
            )
        } else null
        onDrawWithContent {
            drawContent()
            if (sheen != null) drawRect(brush = sheen, size = sheenSize)
        }
    }
}
