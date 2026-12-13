package com.nuvio.tv.ui.screens.sports

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** Focus follows the optical pill inside the unchanged 48 dp remote/pointer target. */
internal data class SportsActionFocusShape(
    val verticalInset: Dp,
    val horizontalInset: Dp = 0.dp,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = with(density) {
        val strokeInset = 0.625.dp.toPx() // Half of the single 1.25 dp focused border.
        val left = horizontalInset.toPx() + strokeInset
        val top = verticalInset.toPx() + strokeInset
        val right = (size.width - left).coerceAtLeast(left)
        val bottom = (size.height - top).coerceAtLeast(top)
        val radius = ((bottom - top) / 2f).coerceAtMost((right - left) / 2f)
        Outline.Rounded(RoundRect(left, top, right, bottom, CornerRadius(radius)))
    }
}
