package com.nuvio.tv.ui.theme

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.Dp

private val smoke = Color(0xFF0F161C).copy(alpha = .85f)
private val specular = Color.White.copy(alpha = .14f)
private val hairline = Stroke(1f)

/** A translucent fill with one physical pixel of light along its upper edge. */
internal fun DrawScope.drawTvSmokedSurface(radiusPx: Float, alpha: Float = 1f) {
    val corner = radiusPx.coerceIn(0f, size.minDimension / 2f)
    drawRoundRect(smoke, cornerRadius = CornerRadius(corner), alpha = alpha)
    if (size.minDimension < 1f) return
    clipRect(bottom = maxOf(1f, corner)) {
        drawRoundRect(specular, topLeft = Offset(.5f, .5f),
            size = Size(size.width - 1f, size.height - 1f),
            cornerRadius = CornerRadius((corner - .5f).coerceAtLeast(0f)),
            alpha = alpha, style = hairline)
    }
}

internal fun Modifier.tvSmokedSurface(radius: Dp): Modifier = drawBehind {
    drawTvSmokedSurface(radius.toPx())
}
