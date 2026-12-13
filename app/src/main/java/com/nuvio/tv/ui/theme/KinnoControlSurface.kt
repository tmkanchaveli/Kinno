package com.nuvio.tv.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import kotlin.math.roundToInt

/** A bounded color fill and one optical rim, with the actual artwork visible through the tint. */
@Composable
internal fun Modifier.kinnoControlSurface(
    radius: Dp = 24.dp,
    primary: Boolean = false,
    selected: Boolean = false,
    enabled: Boolean = true,
    dock: Boolean = false,
    petrolFinish: Boolean = NuvioTheme.colors.petrolFinish,
): Modifier {
    if (petrolFinish && !dock) {
        return kinnoQuietSurface(radius, enabled = enabled, accented = primary || selected)
    }
    val colors = NuvioTheme.colors
    val opticalRim = if (enabled && petrolFinish) {
        val context = LocalContext.current
        remember(context) { context.getDrawable(R.drawable.kinno_lens_rim) }
    } else null
    return drawWithCache {
        val accented = primary || selected
        val corner = radius.toPx().coerceIn(0f, size.minDimension / 2f)
        val outerRadius = CornerRadius(corner)
        if (opticalRim != null && corner > 0f) {
            val fill = when {
                accented -> Brush.verticalGradient(
                    0f to Color(0xFFF9A14C), 0.11f to Color(0xF4CB691E),
                    0.36f to Color(0xE9A94F0F), 0.68f to Color(0xEB843B06),
                    0.88f to Color(0xF1A14D0C), 1f to Color(0xFFF7A24A),
                )
                else -> Brush.verticalGradient(
                    0f to KinnoPetrol.SecondaryText.copy(alpha = 0.46f), 0.10f to KinnoPetrol.DockTop.copy(alpha = 0.84f),
                    0.29f to KinnoPetrol.ControlTop.copy(alpha = 0.77f),
                    0.58f to KinnoPetrol.DockBottom.copy(alpha = 0.69f),
                    0.84f to KinnoPetrol.ControlTop.copy(alpha = 0.79f), 1f to KinnoPetrol.SecondaryText.copy(alpha = 0.4f),
                )
            }
            // The baked 65px nine-patch has a 32px corner. Match its curved
            // shoulders to the real shape; only the one-pixel centre stretches.
            val cornerScale = corner / 32f
            val patchWidth = (size.width / cornerScale).roundToInt().coerceAtLeast(1)
            val patchHeight = (size.height / cornerScale).roundToInt().coerceAtLeast(1)
            opticalRim.setBounds(0, 0, patchWidth, patchHeight)
            val scaleX = size.width / patchWidth
            val scaleY = size.height / patchHeight
            onDrawBehind {
                drawRoundRect(fill, cornerRadius = outerRadius)
                val canvas = drawContext.canvas.nativeCanvas
                val saved = canvas.save()
                canvas.scale(scaleX, scaleY)
                opticalRim.draw(canvas)
                canvas.restoreToCount(saved)
            }
        } else {
            val top = if (!enabled) colors.Surface else if (accented) {
                lerp(colors.Surface, colors.Secondary, 0.30f)
            } else colors.SurfaceVariant
            val bottom = if (!enabled) colors.Background else if (accented) {
                lerp(colors.Surface, colors.Secondary, 0.16f)
            } else colors.Surface
            val fill = Brush.verticalGradient(listOf(top, bottom))
            val edge = Brush.linearGradient(
                listOf(colors.TextPrimary.copy(alpha = if (enabled) 0.23f else 0.08f),
                    colors.TextPrimary.copy(alpha = 0.04f)),
                start = Offset.Zero, end = Offset(size.width, size.height),
            )
            val stroke = 0.75.dp.toPx()
            val inset = Offset(stroke / 2f, stroke / 2f)
            val area = Size((size.width - stroke).coerceAtLeast(0f), (size.height - stroke).coerceAtLeast(0f))
            val edgeRadius = CornerRadius((corner - inset.x).coerceAtLeast(0f))
            val edgeStroke = Stroke(stroke)
            onDrawBehind {
                drawRoundRect(fill, cornerRadius = outerRadius)
                drawRoundRect(edge, inset, area, edgeRadius, style = edgeStroke)
            }
        }
    }
}
