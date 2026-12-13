package com.nuvio.tv.ui.theme

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The remote's focus outline is drawn separately from the quiet, static glass. */
internal fun Modifier.kinnoQuietSurface(
    radius: Dp,
    enabled: Boolean = true,
    tile: Boolean = false,
    accented: Boolean = false,
): Modifier = drawWithCache {
    val curve = radius.toPx().coerceAtMost(size.minDimension / 2f)
    val fill = Brush.linearGradient(
        when {
            accented && enabled -> listOf(KinnoPetrol.CopperTop, KinnoPetrol.CopperBottom)
            tile -> listOf(KinnoPetrol.ControlTop, KinnoPetrol.DockBottom, KinnoPetrol.ControlBottom)
                .map { it.copy(alpha = 0.95f) }
            else -> listOf(KinnoPetrol.DockTop, KinnoPetrol.ControlTop, KinnoPetrol.ControlBottom)
                .map { it.copy(alpha = 0.9f) }
        },
        start = Offset.Zero, end = Offset(size.width * .8f, size.height)
    )
    val rim = Brush.linearGradient(
        if (accented && enabled) listOf(KinnoPetrol.Amber.copy(alpha = .62f), KinnoPetrol.CopperTop)
        else listOf(0.44f, 0.2f, 0.29f).map { KinnoPetrol.SecondaryText.copy(alpha = it) },
        start = Offset.Zero, end = Offset(size.width, size.height)
    )
    val weight = 0.8.dp.toPx()
    val inset = Offset(weight / 2f, weight / 2f)
    val inside = Size((size.width - weight).coerceAtLeast(0f), (size.height - weight).coerceAtLeast(0f))
    val alpha = if (enabled) 1f else .5f
    val edgeCurve = CornerRadius((curve - weight / 2f).coerceAtLeast(0f))
    onDrawBehind {
        drawRoundRect(fill, cornerRadius = CornerRadius(curve), alpha = alpha)
        drawRoundRect(rim, inset, inside, edgeCurve, alpha, style = Stroke(weight))
    }
}
