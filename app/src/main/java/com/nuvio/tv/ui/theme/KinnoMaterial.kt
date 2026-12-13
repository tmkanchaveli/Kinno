package com.nuvio.tv.ui.theme

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import com.nuvio.tv.ui.navigation.LocalPrimaryPageActive

/** Opaque TV surface: no scene capture, offscreen render effect, or backdrop dependency. */
@Composable
fun KinnoMaterialBackground(
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    cornerRadius: Dp = 24.dp,
    tint: Color = Color.Transparent,
) {
    val active = LocalPrimaryPageActive.current
    val surface = tint.compositeOver(NuvioTheme.colors.Surface.copy(alpha = 1f))
    Box(if (active) modifier.background(
        if (enabled) surface else surface.copy(alpha = 0.6f),
        RoundedCornerShape(cornerRadius),
    ) else modifier)
}

/** Preserve cinematic artwork behind fixed chrome without recording it into a Haze layer. */
fun Modifier.kinnoArtworkInset(topInset: Dp): Modifier = layout { measurable, constraints ->
    val inset = topInset.roundToPx().coerceAtLeast(0)
    val child = measurable.measure(constraints.offset(vertical = inset))
    layout(child.width, child.height - inset) { child.place(0, -inset) }
}

/** One short, interruptible selection transition; animation values are read only while drawing. */
@Composable
internal fun KinnoMaterialSelectionIndicator(
    targetBounds: WaterlineBounds?,
    containerWidth: Float,
    modifier: Modifier = Modifier,
    animate: Boolean = true,
) {
    if (targetBounds == null || containerWidth <= 0f) {
        Box(modifier)
        return
    }
    val active = LocalPrimaryPageActive.current
    val spec = if (animate && active) tween<Float>(140, easing = FastOutSlowInEasing) else snap()
    val left = animateFloatAsState(targetBounds.left, spec, label = "selectionLeft")
    val top = animateFloatAsState(targetBounds.top, spec, label = "selectionTop")
    val width = animateFloatAsState(targetBounds.width, spec, label = "selectionWidth")
    val height = animateFloatAsState(targetBounds.height, spec, label = "selectionHeight")
    val highlight = NuvioTheme.colors.FocusRing
    Box(modifier.drawWithCache {
        val fill = Brush.verticalGradient(listOf(highlight.copy(alpha = 0.20f), highlight.copy(alpha = 0.11f)),
            startY = 4.dp.toPx(), endY = 48.dp.toPx())
        onDrawBehind {
            if (active) drawRoundRect(
                fill,
                topLeft = Offset(left.value * density, top.value * density),
                size = Size(width.value.coerceAtLeast(0f) * density, height.value.coerceAtLeast(0f) * density),
                cornerRadius = CornerRadius(height.value * density / 2f),
            )
        }
    })
}
