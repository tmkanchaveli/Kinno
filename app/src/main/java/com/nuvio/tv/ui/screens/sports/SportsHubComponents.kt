@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.sports

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SportsMma
import androidx.compose.material.icons.outlined.SportsMotorsports
import androidx.compose.material.icons.outlined.SportsSoccer
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import coil3.compose.AsyncImage
import com.nuvio.tv.core.sports.SportsKind
import com.nuvio.tv.ui.theme.kinnoControlSurface
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.useKinnoPetrol
import com.nuvio.tv.ui.util.tvPointerActivation

@Composable
internal fun sportsActionFocusBorder() = BorderStroke(1.25.dp,
    if (useKinnoPetrol) NuvioTheme.colors.FocusRing else Color(0xFFFFAA35))

/** Stationary Material actions; no captured backdrop or per-control shader. */
@Composable
internal fun SportsHubAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    chosen: Boolean? = null,
    glass: Boolean = false,
    iconOnly: Boolean = false,
) {
    val actionHeight = if (iconOnly) 48.dp else with(LocalDensity.current) {
        maxOf(48.dp, MaterialTheme.typography.labelLarge.lineHeight.toDp() + 24.dp)
    }
    val requester = remember { FocusRequester() }
    val click = { requester.requestFocus(); onClick() }
    val shape = SportsActionFocusShape(verticalInset = 4.dp, horizontalInset = if (iconOnly) 4.dp else 0.dp)
    Box(propagateMinConstraints = true) {
        Box(Modifier.matchParentSize().padding(horizontal = if (iconOnly) 4.dp else 0.dp, vertical = 4.dp)
            .kinnoControlSurface(radius = (actionHeight - 8.dp) / 2, selected = chosen == true, enabled = enabled))
        Button(
            onClick = click, enabled = enabled,
            modifier = modifier.defaultMinSize(minWidth = 48.dp, minHeight = actionHeight).focusRequester(requester)
                .then(if (iconOnly) Modifier.size(48.dp).semantics { contentDescription = label } else Modifier)
                .then(if (chosen != null) Modifier.semantics { selected = chosen } else Modifier)
                .tvPointerActivation(enabled = enabled, onClick = click),
            shape = ButtonDefaults.shape(RoundedCornerShape(24.dp)), scale = ButtonDefaults.scale(focusedScale = 1f),
            colors = ButtonDefaults.colors(
                containerColor = Color.Transparent,
                contentColor = NuvioTheme.colors.TextPrimary,
                focusedContainerColor = Color.Transparent,
                focusedContentColor = NuvioTheme.colors.TextPrimary,
                disabledContainerColor = Color.Transparent,
            ),
            border = ButtonDefaults.border(focusedBorder = Border(sportsActionFocusBorder(), shape = shape)),
            contentPadding = PaddingValues(horizontal = if (iconOnly) 0.dp else 16.dp, vertical = 0.dp),
        ) {
            Row(Modifier.heightIn(min = actionHeight), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                icon?.let { Icon(it, contentDescription = null, modifier = Modifier.size(20.dp)) }
                if (!iconOnly) Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** No per-card shader, focus scaling, polling or focus-driven data loading. */
@Composable
internal fun SportsHubCard(
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit = {},
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    val requester = remember { FocusRequester() }
    val click = { requester.requestFocus(); onClick() }
    Surface(
        onClick = click,
        modifier = modifier.kinnoControlSurface(radius = 16.dp).focusRequester(requester)
            .onFocusChanged { if (it.isFocused) onFocused() }
            .semantics(mergeDescendants = true) { contentDescription = description }
            .tvPointerActivation(onClick = click),
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = NuvioTheme.colors.TextPrimary,
            focusedContainerColor = Color.Transparent,
            focusedContentColor = NuvioTheme.colors.TextPrimary,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(0.75.dp, NuvioTheme.colors.BorderMuted), shape = shape),
            focusedBorder = Border(NuvioTheme.focusRing.border(1.25.dp), shape = shape),
        ),
    ) { content() }
}

@Composable
internal fun SportsHubEmblem(url: String?, name: String, sport: SportsKind, size: Dp, modifier: Modifier = Modifier,
    backed: Boolean = false) {
    var failed by remember(url) { mutableStateOf(false) }
    // Unmodified competition marks can use either deep purple or white artwork.
    val backing = if (backed && !url.isNullOrBlank() && !failed) Modifier
        .background(Color(0xFF7D878B), RoundedCornerShape(6.dp)).padding(size * 0.10f) else Modifier
    Box(modifier.size(size).then(backing), contentAlignment = Alignment.Center) {
        if (url.isNullOrBlank() || failed) {
            Icon(sport.hubIcon(), contentDescription = null, tint = NuvioTheme.colors.TextSecondary,
                modifier = Modifier.size(size * 0.58f))
        } else AsyncImage(model = url, contentDescription = null, modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit, onError = { failed = true })
    }
}

internal fun SportsKind.hubIcon(): ImageVector = when (this) {
    SportsKind.Soccer -> Icons.Outlined.SportsSoccer
    SportsKind.F1 -> Icons.Outlined.SportsMotorsports
    SportsKind.UFC -> Icons.Outlined.SportsMma
}

@Composable
internal fun SportsHubSectionHeading(title: String, subtitle: String? = null, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = NuvioTheme.colors.TextPrimary)
            subtitle?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        action?.invoke()
    }
}

@Composable
internal fun SportsHubNotice(title: String, detail: String? = null, action: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = NuvioTheme.colors.TextPrimary)
        detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextSecondary) }
        action?.invoke()
    }
}

/** Stable placeholders carry layout only; no hidden or infinite shimmer clock. */
@Composable
internal fun SportsHubLoadingCards() {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        repeat(3) {
            Box(Modifier.width(224.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)).height(140.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)).clip(RoundedCornerShape(16.dp))
                .background(NuvioTheme.colors.Surface.copy(alpha = 0.65f)))
        }
    }
}
