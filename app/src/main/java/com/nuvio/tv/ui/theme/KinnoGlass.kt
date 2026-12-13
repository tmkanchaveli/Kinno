package com.nuvio.tv.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.unit.dp

/** Smoked glass without sampling or blurring the video/artwork behind it. */
@Composable
fun Modifier.kinnoGlassSurface(shape: Shape = RoundedCornerShape(16.dp)): Modifier {
    val material = NuvioTheme.colors.media
    return drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val fill = Brush.verticalGradient(listOf(
            material.glassPanelTop, material.glassPanelMiddle, material.glassPanelBottom
        ))
        val edge = Brush.verticalGradient(listOf(
            material.glassEdge, material.glassEdge.copy(alpha = 0.06f)
        ))
        val stroke = Stroke(1.dp.toPx())
        onDrawBehind {
            drawOutline(outline, brush = fill)
            drawOutline(outline, brush = edge, style = stroke)
        }
    }
}
