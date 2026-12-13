@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.livetv

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonColors
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.nuvio.tv.ui.util.tvPointerActivation
import com.nuvio.tv.ui.theme.NuvioTheme
import androidx.compose.foundation.background
import com.nuvio.tv.ui.theme.useKinnoPetrol
import com.nuvio.tv.ui.theme.kinnoControlSurface
import androidx.compose.ui.draw.alpha

/** Keep lookup targets for composed rows only, including when a refreshed playlist removes a row. */
@Composable
internal fun rememberLiveTvRowFocusRequester(
    id: String,
    requesters: MutableMap<String, FocusRequester>,
): FocusRequester {
    val requester = remember(id) { FocusRequester() }
    DisposableEffect(requesters, id, requester) {
        requesters[id] = requester
        onDispose { if (requesters[id] === requester) requesters.remove(id) }
    }
    return requester
}

/** TV Material retains remote/semantics handling; pointer input adds touch and mouse activation. */
@Composable
internal fun LiveTvButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    pill: Boolean = false,
    primary: Boolean = false,
    colors: ButtonColors = ButtonDefaults.colors(
        containerColor = Color.Transparent,
        contentColor = NuvioTheme.colors.TextPrimary,
        focusedContainerColor = NuvioTheme.colors.FocusBackground,
        focusedContentColor = NuvioTheme.colors.FocusContent,
    ),
    decorationCached: Boolean = true,
    sizeToLabel: Boolean = false,
    content: @Composable RowScope.() -> Unit
) {
    val targetHeight = with(LocalDensity.current) { maxOf(48.dp, 20.sp.toDp() + 24.dp) }
    if (pill || primary) {
        // The input/focus box remains 48 dp. Only the optical material is 38 dp tall.
        Box(modifier.heightIn(min = targetHeight), propagateMinConstraints = true) {
            Box(Modifier.matchParentSize().liveTvDecorationCache(decorationCached).padding(vertical = 5.dp)
                .kinnoControlSurface(radius = (targetHeight - 10.dp) / 2, primary = primary, enabled = enabled))
            Button(onClick = onClick, modifier = Modifier.heightIn(min = targetHeight)
                .tvPointerActivation(enabled = enabled, onClick = onClick), enabled = enabled,
                colors = ButtonDefaults.colors(containerColor = Color.Transparent,
                    contentColor = NuvioTheme.colors.TextPrimary,
                    focusedContainerColor = Color.Transparent, focusedContentColor = NuvioTheme.colors.TextPrimary,
                    disabledContainerColor = Color.Transparent),
                shape = ButtonDefaults.shape(RoundedCornerShape(24.dp)),
                scale = ButtonDefaults.scale(focusedScale = 1f),
                border = ButtonDefaults.border(focusedBorder = Border(
                    BorderStroke(1.25.dp, if (useKinnoPetrol) NuvioTheme.colors.FocusRing else LIVE_TV_ORANGE_EDGE), shape = LiveTvActionShape)),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)) {
                // TV Button's internal Row can wrap its children inside a fixed Surface.
                // Own the available padded area so the content remains centered in it.
                Row((if (sizeToLabel) Modifier else Modifier.fillMaxWidth()).heightIn(min = targetHeight),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                    content = content)
            }
        }
        return
    }
    val shape = RoundedCornerShape(if (pill || primary) 24.dp else 12.dp)
    val surface = if (primary) Modifier.liveTvOrangeSurface(shape, opacity = if (enabled) 1f else 0.4f)
        else Modifier.background(NuvioTheme.colors.Surface.copy(alpha = 1f), shape)
    Button(onClick = onClick,
        modifier = modifier.heightIn(min = targetHeight).then(surface)
            .tvPointerActivation(enabled = enabled, onClick = onClick),
        enabled = enabled, colors = if (primary) ButtonDefaults.colors(
            containerColor = Color.Transparent, contentColor = NuvioTheme.colors.TextPrimary,
            focusedContainerColor = Color.Transparent, focusedContentColor = NuvioTheme.colors.TextPrimary,
            disabledContainerColor = Color.Transparent,
        ) else colors,
        shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        border = ButtonDefaults.border(focusedBorder = Border(
            if (pill || primary) BorderStroke(2.dp, LIVE_TV_ORANGE_EDGE) else NuvioTheme.focusRing.border(2.dp), shape = shape)),
        content = content)
}

private object LiveTvActionShape : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = with(density) {
        val inset = 5.dp.toPx().coerceAtMost(size.height / 2f)
        val strokeInset = 0.625.dp.toPx()
        Outline.Rounded(RoundRect(strokeInset, inset + strokeInset, size.width - strokeInset,
            size.height - inset - strokeInset, CornerRadius((19.dp.toPx() - strokeInset).coerceAtLeast(0f))))
    }
}

internal val LIVE_TV_ORANGE_EDGE = Color(0xFFFFAA35)

/** Static cached selected surface; no backdrop capture, blur or focus animation. */
internal fun Modifier.liveTvOrangeSurface(shape: Shape, opacity: Float = 1f, subdued: Boolean = false): Modifier = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val fill = Brush.horizontalGradient(listOf(
        Color(0xFFB94B08).copy(alpha = opacity * if (subdued) 0.55f else 1f),
        Color(0xFF663015).copy(alpha = opacity * if (subdued) 0.32f else 1f),
    ))
    val edge = Brush.horizontalGradient(listOf(LIVE_TV_ORANGE_EDGE.copy(alpha = opacity * 0.9f),
        LIVE_TV_ORANGE_EDGE.copy(alpha = opacity * 0.2f)))
    val stroke = Stroke(1.dp.toPx())
    onDrawBehind {
        drawOutline(outline, brush = fill)
        drawOutline(outline, brush = edge, style = stroke)
    }
}

@Composable
internal fun RowScope.LiveTvActionLabel(icon: ImageVector, label: String) {
    Row(Modifier.testTag("live_tv_action_content_$label"), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, style = NuvioTheme.textStyles.tab.copy(
            fontSize = 14.sp, lineHeight = 20.sp,
            platformStyle = PlatformTextStyle(includeFontPadding = false),
        ), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Rasterize only the empty decoration sibling. Text, focus, progress and input stay outside. */
internal fun Modifier.liveTvDecorationCache(enabled: Boolean): Modifier =
    if (enabled) graphicsLayer {
        clip = false
        compositingStrategy = CompositingStrategy.Offscreen
    } else this
