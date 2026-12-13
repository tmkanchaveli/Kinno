@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.ui.theme.KinnoPetrol
import kotlin.math.roundToInt

@Composable
internal fun playerTransportTimes(currentPosition: Long, duration: Long): Pair<String, String> {
    val elapsed = if (duration > 0) currentPosition.coerceIn(0L, duration) else currentPosition.coerceAtLeast(0L)
    val elapsedText = remember(elapsed / 1000) { formatTime(elapsed) }
    val remainingText = remember(elapsed / 1000, duration / 1000, duration > 0) {
        if (duration > 0) "−${formatTime((duration / 1000 - elapsed / 1000) * 1000)}" else "—"
    }
    return elapsedText to remainingText
}

@Composable
internal fun PlayerTransportTime(currentPosition: Long, duration: Long) {
    val (elapsedText, remainingText) = playerTransportTimes(currentPosition, duration)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        PlayerTransportTimestamp(elapsedText)
        PlayerTransportTimestamp(remainingText, secondary = true)
    }
}

@Composable
internal fun PlayerTransportTimestamp(text: String, secondary: Boolean = false, inline: Boolean = false) {
    Text(
        text, color = if (secondary) Color(0xFFB9C2C9) else Color.White,
        style = MaterialTheme.typography.bodyMedium.copy(
            fontSize = if (inline) 14.sp else 16.sp, lineHeight = 20.sp,
            fontFeatureSettings = "tnum", textDirection = TextDirection.Ltr,
        ), maxLines = 1, softWrap = false,
    )
}

/** Anchor the preview to the real playhead and keep the whole label visible at either end. */
@Composable
internal fun PlayerScrubPositionLabel(timestamp: String, fraction: Float, modifier: Modifier = Modifier) {
    PlayerSeekAnchor(fraction, modifier) {
        Text(timestamp,
            modifier = Modifier.background(Color.White, RoundedCornerShape(6.dp))
                .padding(horizontal = 7.dp, vertical = 1.dp),
            color = Color(0xFF151719),
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp, lineHeight = 16.sp,
                fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false)
    }
}

/** Timeline time advances from left to right in every locale. Keep the entire preview within the rail. */
@Composable
internal fun PlayerSeekAnchor(fraction: Float, modifier: Modifier, content: @Composable () -> Unit) {
    Layout(modifier = modifier, content = content) { children, constraints ->
        val label = children.single().measure(constraints.copy(minWidth = 0, minHeight = 0))
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else maxOf(label.width, constraints.minWidth)
        layout(width, label.height) {
            val left = (width * fraction - label.width / 2f).roundToInt().coerceIn(0, width - label.width)
            label.place(left, 0)
        }
    }
}

internal fun Modifier.playerTransportScrim() = drawWithCache {
    val shade = Brush.verticalGradient(
        0f to Color.Transparent,
        0.58f to KinnoPetrol.Ground.copy(alpha = 0.54f),
        1f to KinnoPetrol.TitleShade.copy(alpha = 0.90f),
    )
    onDrawBehind { drawRect(shade) }
}
