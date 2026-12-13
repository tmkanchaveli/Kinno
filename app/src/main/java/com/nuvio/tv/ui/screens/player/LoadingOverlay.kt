@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.progressSemantics
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.KinnoPetrol
import java.text.NumberFormat

@Composable
fun LoadingOverlay(
    visible: Boolean,
    backdropUrl: String?,
    title: String? = null,
    message: String? = null,
    progress: Float? = null,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(visible = visible, enter = fadeIn(tween(180)), exit = fadeOut(tween(140)), modifier = modifier) {
        val artwork = backdropUrl?.takeIf { it.isNotBlank() }
        Box(Modifier.fillMaxSize().background(KinnoPetrol.Ground)) {
            if (artwork != null) {
                AsyncImage(model = artwork, contentDescription = null, modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop, alignment = Alignment.TopEnd)
            }

            MediaLoadingCapsule(title, message, progress, Modifier.align(Alignment.BottomStart))
        }
    }
}

@Composable
internal fun MediaLoadingCapsule(title: String?, message: String?, progress: Float?, modifier: Modifier = Modifier) {
    val displayTitle = title?.takeIf { it.isNotBlank() }
    val fraction = progress?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
    val status = message?.takeIf { it.isNotBlank() }
    val loading = stringResource(R.string.discover_loading)

    PlayerGlassCapsule(
        modifier = modifier
            .padding(horizontal = 32.dp, vertical = 24.dp).widthIn(max = 224.dp).fillMaxWidth(),
        cornerRadius = 12.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (displayTitle != null) {
                Text(displayTitle, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = KinnoPetrol.Ivory, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            MediaLoadingStatus(
                message = status ?: loading.takeIf { displayTitle == null },
                progress = fraction,
                loadingLabel = loading,
            )
        }
    }
}

@Composable
internal fun SlowVodSourceActions(onWait: () -> Unit, onSources: () -> Unit, modifier: Modifier = Modifier) {
    val keepWaitingFocus = remember { FocusRequester() }
    PlayerGlassCapsule(modifier, cornerRadius = 18.dp) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.player_source_waiting),
                style = MaterialTheme.typography.bodyMedium, color = KinnoPetrol.Ivory)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlayerOverlayButton(stringResource(R.string.player_keep_waiting), onWait, primary = false,
                    modifier = Modifier.focusRequester(keepWaitingFocus))
                PlayerOverlayButton(stringResource(R.string.player_try_another_source), onSources, primary = true)
            }
        }
    }
    LaunchedEffect(Unit) { keepWaitingFocus.requestFocus() }
}

@Composable
private fun MediaLoadingStatus(message: String?, progress: Float?, loadingLabel: String) {
    val semantics = if (progress == null) Modifier.progressSemantics() else Modifier.progressSemantics(progress)
    Column(Modifier.fillMaxWidth().then(semantics), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (progress == null) {
                Icon(Icons.Outlined.HourglassEmpty, contentDescription = if (message == null) loadingLabel else null,
                    tint = KinnoPetrol.Amber, modifier = Modifier.size(14.dp))
            }
            if (message != null) {
                Text(message, modifier = Modifier.weight(1f), color = KinnoPetrol.SecondaryText,
                    style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (progress != null) {
                val locale = LocalConfiguration.current.locales[0]
                val formatter = remember(locale) { NumberFormat.getPercentInstance(locale) }
                val percent = remember(formatter, progress) { formatter.format(progress.toDouble()) }
                Text(percent, color = KinnoPetrol.Ivory,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = "tnum"), maxLines = 1)
            }
        }
        if (progress != null) {
            Box(Modifier.fillMaxWidth().height(2.dp).drawBehind {
                val radius = CornerRadius(size.height / 2f)
                drawRoundRect(KinnoPetrol.ControlTop, cornerRadius = radius)
                if (progress > 0f) {
                    val width = size.width * progress
                    val left = if (layoutDirection == LayoutDirection.Rtl) size.width - width else 0f
                    drawRoundRect(KinnoPetrol.Amber, Offset(left, 0f), Size(width, size.height), radius)
                }
            })
        }
    }
}
