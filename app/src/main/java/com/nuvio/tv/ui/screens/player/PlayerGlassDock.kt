package com.nuvio.tv.ui.screens.player

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import com.nuvio.tv.ui.theme.drawTvSmokedSurface
import com.nuvio.tv.ui.theme.KinnoPetrol
import com.nuvio.tv.ui.theme.tvSmokedSurface
/** Keep the playback buttons anchored and allow expanded actions to scroll independently. */
@Composable
internal fun PlayerGlassDock(
    modifier: Modifier = Modifier,
    timeline: (@Composable () -> Unit)? = null,
    inlineTimeline: Boolean = false,
    utilityFocus: PlayerUtilityFocus? = null,
    trailingContent: @Composable () -> Unit,
    transportControls: @Composable RowScope.() -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    Layout(modifier = modifier.fillMaxWidth(), content = {
        Column(Modifier.fillMaxWidth()) {
            timeline?.invoke()
            if (timeline != null && !inlineTimeline) {
                Box(Modifier.fillMaxWidth().testTag("player_time_readout")) { trailingContent() }
            }
        }
        Row(
            Modifier.fillMaxWidth().testTag("player_action_row"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (inlineTimeline) {
                PlayerDockDivider()
                Spacer(Modifier.width(8.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(if (inlineTimeline) 8.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically, content = transportControls)
            Spacer(Modifier.width(if (inlineTimeline) 8.dp else 12.dp))
            if (inlineTimeline) PlayerDockDivider()
            Box(Modifier.weight(1f).padding(end = 6.dp), contentAlignment = Alignment.CenterEnd) {
                CompositionLocalProvider(LocalPlayerUtilityFocus provides utilityFocus) {
                    Row(Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically, content = content)
                }
            }
            if (timeline == null) {
                Box(Modifier.testTag("player_time_readout")) { trailingContent() }
            }
        }
    }) { children, constraints ->
        val width = constraints.maxWidth
        val gap = if (inlineTimeline) 14.dp.roundToPx() else 0
        // Reserve room for a full set of episode and utility keys on narrower TV windows.
        val actionWidth = 414.dp.roundToPx()
        val railWidth = if (inlineTimeline) minOf(width * 47 / 100, (width - actionWidth - gap).coerceAtLeast(0))
            else width
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val rail = children[0].measure(loose.copy(minWidth = railWidth, maxWidth = railWidth))
        val controlsWidth = if (inlineTimeline) width - railWidth - gap else width
        val roomBelowRail = if (inlineTimeline || !loose.hasBoundedHeight) loose.maxHeight
            else (loose.maxHeight - rail.height).coerceAtLeast(0)
        // Above the stacked action row, give the caption a line clear of the remaining time.
        val captionGap = if (!inlineTimeline && timeline != null && utilityFocus != null)
            (PlayerUtilityCaptionLineHeight.roundToPx() + 3.dp.roundToPx()).coerceAtMost(roomBelowRail) else 0
        val controlsHeight = if (loose.hasBoundedHeight) roomBelowRail - captionGap else roomBelowRail
        val controls = children[1].measure(loose.copy(minWidth = controlsWidth, maxWidth = controlsWidth, maxHeight = controlsHeight))
        val height = if (inlineTimeline) maxOf(rail.height, controls.height) else rail.height + captionGap + controls.height
        layout(width, height) {
            if (inlineTimeline) {
                rail.place(0, (height - rail.height) / 2)
                controls.place(railWidth + gap, (height - controls.height) / 2)
            } else {
                rail.place(0, 0)
                controls.place(0, rail.height + captionGap)
            }
        }
    }
}

@Composable
private fun PlayerDockDivider() {
    Spacer(Modifier.width(1.dp).height(14.dp).background(Color.White.copy(alpha = 0.24f)))
}

@Composable
internal fun PlayerGlassCapsule(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 28.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier.tvSmokedSurface(cornerRadius), content = content)
}

/** A steady white transport key and smoked circular utilities over the decoded video. */
internal fun Modifier.playerGlassKey(primary: Boolean, enabled: Boolean, compact: Boolean, focused: () -> Boolean) = drawWithCache {
    val center = Offset(size.width / 2f, size.height / 2f)
    val radius = size.minDimension / 2f - 2.dp.toPx()
    val focusWidth = 2.dp.toPx()
    val primaryFill = Brush.verticalGradient(listOf(Color.White, Color(0xFFE2E3E4)))
    onDrawBehind {
        val hasFocus = focused() && enabled
        val alpha = if (enabled) 1f else 0.40f
        if (compact) {
            val keyRadius = 19.dp.toPx()
            if (primary || hasFocus) drawCircle(Color(0xFF131B23), keyRadius, center, alpha)
            if (hasFocus) drawCircle(KinnoPetrol.Amber, keyRadius, center, style = Stroke(focusWidth))
        } else {
            if (primary || hasFocus) drawCircle(primaryFill, radius, center, alpha)
            else inset(horizontal = center.x - radius, vertical = center.y - radius) {
                drawTvSmokedSurface(radius, alpha)
            }
        }
        if (!compact && primary && hasFocus) {
            // The dark gap leaves an identifiable focus edge even over a white video frame.
            drawCircle(Color(0xFF16191B), radius - focusWidth / 2, center, style = Stroke(focusWidth))
            drawCircle(Color.White, radius + focusWidth / 2, center, style = Stroke(focusWidth))
        }
    }
}
