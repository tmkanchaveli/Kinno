@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.nuvio.tv.ui.screens.livetv

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.*
import coil3.compose.AsyncImage
import com.nuvio.tv.R
import com.nuvio.tv.core.livetv.LiveTvChannel
import com.nuvio.tv.core.livetv.LiveTvProgram
import com.nuvio.tv.ui.theme.KinnoPetrol
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.tvPointerActivation
import com.nuvio.tv.ui.theme.kinnoControlSurface

/** Keep the channel guide in the foreground. Programme artwork is loaded when Options opens. */
@Composable
internal fun LiveTvReferenceToolbar(
    title: String, count: Int, listingNext: Boolean, hasChannels: Boolean,
    onNext: (Boolean) -> Unit, onAllDay: () -> Unit, onSearch: () -> Unit, onOptions: () -> Unit,
    modifier: Modifier = Modifier,
    onGuide: (() -> Unit)? = null, guideModifier: Modifier = Modifier, now: Long? = null,
) {
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val countLabel = pluralStringResource(R.plurals.livetv_count, count, count)
    val filters: @Composable () -> Unit = {
        if (hasChannels) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                ChannelListingTab(stringResource(R.string.livetv_now), !listingNext, { onNext(false) }, Modifier.testTag("livetv_listing_now"))
                ChannelListingTab(stringResource(R.string.livetv_next), listingNext, { onNext(true) }, Modifier.testTag("livetv_listing_next"))
                ChannelListingTab(stringResource(R.string.kinno_livetv_all_day), false, onAllDay, Modifier.testTag("livetv_listing_all_day"))
            }
        }
    }
    val actions: @Composable () -> Unit = {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            onGuide?.let { open ->
                LiveTvButton(open, guideModifier.testTag("livetv_listing_guide"), sizeToLabel = true, pill = true) {
                    LiveTvActionLabel(Icons.Outlined.Layers, stringResource(R.string.livetv_guide))
                }
            }
            LiveTvButton(onSearch, sizeToLabel = true, pill = true) {
                LiveTvActionLabel(Icons.Outlined.Search, stringResource(R.string.livetv_search))
            }
            LiveTvButton(onOptions, Modifier.testTag("livetv_options"), sizeToLabel = true, pill = true) {
                LiveTvActionLabel(Icons.Outlined.MoreHoriz, stringResource(R.string.kinno_livetv_options))
            }
        }
    }
    BoxWithConstraints(modifier.fillMaxWidth().testTag("livetv_reference_toolbar")) {
        val sharedLine = maxWidth >= 600.dp * scale
        Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, Modifier.weight(1f).semantics { heading(); stateDescription = countLabel }, style = MaterialTheme.typography.headlineMedium,
                    maxLines = if (sharedLine) 1 else 2, overflow = TextOverflow.Ellipsis)
                Text(if (now != null) "${calendarDate(now)} · ${clockTime(now)}" else countLabel,
                    style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary)
            }
            if (sharedLine) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    filters()
                    actions()
                }
            } else {
                filters()
                actions()
            }
        }
    }
}

@Composable
private fun ChannelListingTab(label: String, active: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val shape = RoundedCornerShape(5.dp)
    Surface(onClick = onClick, modifier = modifier.heightIn(min = 48.dp).semantics { selected = active }
        .tvPointerActivation(onClick = onClick),
        colors = ClickableSurfaceDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent,
            focusedContainerColor = NuvioTheme.colors.Surface, contentColor = NuvioTheme.colors.TextPrimary,
            focusedContentColor = NuvioTheme.colors.TextPrimary),
        shape = ClickableSurfaceDefaults.shape(shape),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(1.5.dp, KinnoPetrol.Ivory), shape = shape)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)) {
        Box(Modifier.heightIn(min = 48.dp).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(IntrinsicSize.Max)) {
                Text(label, style = MaterialTheme.typography.labelLarge, color = if (active) KinnoPetrol.Amber else NuvioTheme.colors.TextPrimary)
                Spacer(Modifier.height(3.dp))
                Box(Modifier.fillMaxWidth().height(2.dp).background(
                    if (active) KinnoPetrol.Amber else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(1.dp)))
            }
        }
    }
}

@Composable
internal fun LiveTvOptionsDialog(
    canRefresh: Boolean, onRefresh: () -> Unit, onSources: () -> Unit, onDismiss: () -> Unit,
    programme: @Composable () -> Unit,
) {
    val close = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().heightIn(max = 420.dp)
            .background(NuvioTheme.colors.Background, RoundedCornerShape(16.dp)).kinnoControlSurface(radius = 16.dp)
            .verticalScroll(rememberScrollState()).padding(18.dp).testTag("livetv_options_dialog"),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.kinno_livetv_options), Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge)
                LiveTvButton(onDismiss, Modifier.focusRequester(close), sizeToLabel = true, pill = true) { Text(stringResource(R.string.livetv_back)) }
            }
            programme()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LiveTvButton(onRefresh, enabled = canRefresh, sizeToLabel = true, pill = true) {
                    LiveTvActionLabel(Icons.Outlined.Refresh, stringResource(R.string.livetv_refresh))
                }
                LiveTvButton(onSources, sizeToLabel = true, pill = true) {
                    LiveTvActionLabel(Icons.Outlined.Layers, stringResource(R.string.livetv_sources))
                }
            }
        }
        LaunchedEffect(Unit) { withFrameNanos { }; close.requestFocus() }
    }
}

/** The full programme image loads when the user explicitly opens its details. */
@Composable
internal fun LiveTvProgrammeDialog(channel: LiveTvChannel, programme: LiveTvProgram?, onDismiss: () -> Unit) {
    val close = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos { }; close.requestFocus() }
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().heightIn(min = 180.dp, max = 420.dp)
            .background(NuvioTheme.colors.Background, RoundedCornerShape(16.dp))
            .kinnoControlSurface(radius = 16.dp).padding(20.dp).testTag("livetv_programme_dialog"),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(programme?.title ?: channel.name, style = MaterialTheme.typography.titleLarge,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                LiveTvButton(onDismiss, Modifier.width(100.dp).focusRequester(close), pill = true) {
                    Text(stringResource(R.string.livetv_back))
                }
            }
            Text(channel.name, style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextSecondary)
            programme?.imageUrl?.takeIf(String::isNotBlank)?.let { art ->
                AsyncImage(art, null, Modifier.fillMaxWidth().height(92.dp).clip(RoundedCornerShape(8.dp)),
                    contentScale = ContentScale.Crop)
            }
            programme?.description?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).focusable())
            } ?: Text(stringResource(R.string.kinno_livetv_no_description),
                style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextSecondary)
        }
    }
}
