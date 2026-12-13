@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.livetv

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import coil3.compose.AsyncImage
import com.nuvio.tv.R
import com.nuvio.tv.core.livetv.LiveTvChannel
import com.nuvio.tv.core.livetv.LiveTvNowNext
import com.nuvio.tv.core.livetv.LiveTvProgram
import com.nuvio.tv.ui.theme.KinnoPetrol
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.tvPointerActivation

private const val CHANNEL_WEIGHT = .93f
private const val NOW_WEIGHT = 1.11f
private const val NEXT_WEIGHT = 1.13f
private val columnGap = 10.dp
private val rowInset = 10.dp

@Composable
internal fun ChannelListingHeadings(listingNext: Boolean) {
    Row(Modifier.fillMaxWidth().padding(horizontal = rowInset, vertical = 3.dp)
        .testTag("livetv_listing_headings"), horizontalArrangement = Arrangement.spacedBy(columnGap)) {
        ListingHeading(stringResource(R.string.livetv_channels), Modifier.weight(CHANNEL_WEIGHT))
        ListingHeading(stringResource(if (listingNext) R.string.livetv_next else R.string.livetv_now), Modifier.weight(NOW_WEIGHT))
        ListingHeading(stringResource(if (listingNext) R.string.kinno_livetv_later else R.string.livetv_next), Modifier.weight(NEXT_WEIGHT))
    }
}

@Composable
private fun ListingHeading(label: String, modifier: Modifier) {
    Text(label, modifier.semantics { heading() }, style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Medium, color = NuvioTheme.colors.TextSecondary)
}

@Composable
internal fun ChannelRow(
    channel: LiveTvChannel, schedule: LiveTvNowNext, favorite: Boolean, now: Long,
    modifier: Modifier, onPlay: () -> Unit, listingNext: Boolean = false, inlineLabels: Boolean = false,
) {
    val shape = RoundedCornerShape(5.dp)
    val first = stringResource(if (listingNext) R.string.livetv_next else R.string.livetv_now)
    val second = stringResource(if (listingNext) R.string.kinno_livetv_later else R.string.livetv_next)
    val noProgramme = stringResource(R.string.livetv_no_programme)
    val noNext = stringResource(R.string.livetv_no_upcoming)
    val firstTime = schedule.now?.let { programTime(it) }
    val secondTime = schedule.next?.let { programTime(it) }
    val empty = schedule.now == null && schedule.next == null
    val favoriteLabel = if (favorite) stringResource(R.string.livetv_favorites) else null
    val announcement = listOfNotNull(channel.name, favoriteLabel,
        if (empty) noProgramme else "$first, ${schedule.now?.title ?: noProgramme}", firstTime,
        if (empty) null else "$second, ${schedule.next?.title ?: noNext}", secondTime).joinToString(". ")

    Box(modifier.fillMaxWidth()) {
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(0.5.dp)
            .background(NuvioTheme.colors.TextSecondary.copy(alpha = .22f)))
        Surface(onClick = onPlay, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
            .semantics { contentDescription = announcement }.tvPointerActivation(onClick = onPlay),
            colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent,
                focusedContainerColor = KinnoPetrol.DockTop.copy(alpha = .55f),
                contentColor = NuvioTheme.colors.TextPrimary, focusedContentColor = NuvioTheme.colors.TextPrimary),
            shape = ClickableSurfaceDefaults.shape(shape),
            border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(1.5.dp, KinnoPetrol.Ivory), shape = shape)),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)) {
            if (inlineLabels) {
                Column(Modifier.fillMaxWidth().padding(horizontal = rowInset, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    ChannelIdentity(channel, favoriteLabel, Modifier.fillMaxWidth(), expanded = true)
                    ProgrammeCell(schedule.now, firstTime, noProgramme, if (empty) null else first, now, Modifier.fillMaxWidth(), expanded = true)
                    if (!empty) ProgrammeCell(schedule.next, secondTime, noNext, second, null, Modifier.fillMaxWidth(), expanded = true)
                }
            } else {
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = rowInset, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(columnGap), verticalAlignment = Alignment.CenterVertically) {
                    ChannelIdentity(channel, favoriteLabel, Modifier.weight(CHANNEL_WEIGHT), expanded = false)
                    ProgrammeCell(schedule.now, firstTime, noProgramme, null, now,
                        Modifier.weight(if (empty) NOW_WEIGHT + NEXT_WEIGHT else NOW_WEIGHT), expanded = false)
                    if (!empty) ProgrammeCell(schedule.next, secondTime, noNext, null, null, Modifier.weight(NEXT_WEIGHT), expanded = false)
                }
            }
        }
    }
}

@Composable
private fun ChannelIdentity(channel: LiveTvChannel, favoriteLabel: String?, modifier: Modifier, expanded: Boolean) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!channel.logoUrl.isNullOrBlank()) {
            AsyncImage(channel.logoUrl, null, Modifier.size(32.dp).background(Color(0xFF14272D), RoundedCornerShape(4.dp)), contentScale = ContentScale.Fit)
        }
        Column {
            Text(channel.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                maxLines = if (expanded) 3 else 2, overflow = TextOverflow.Ellipsis)
            if (favoriteLabel != null) Text(favoriteLabel, style = MaterialTheme.typography.labelSmall, color = NuvioTheme.colors.TextSecondary)
        }
    }
}

@Composable
private fun ProgrammeCell(
    programme: LiveTvProgram?, time: String?, unavailable: String, label: String?,
    now: Long?, modifier: Modifier, expanded: Boolean,
) {
    Column(modifier) {
        if (label != null) Text(label, style = MaterialTheme.typography.labelSmall, color = NuvioTheme.colors.TextSecondary)
        Text(programme?.title ?: unavailable, style = MaterialTheme.typography.bodyMedium,
            color = if (programme != null) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary,
            maxLines = if (expanded) 3 else 1, overflow = TextOverflow.Ellipsis)
        if (time != null) Text(time, style = MaterialTheme.typography.labelSmall, color = NuvioTheme.colors.TextSecondary,
            maxLines = if (expanded) 2 else 1, overflow = TextOverflow.Ellipsis)
        if (programme != null && now != null && programme.isAiringAt(now)) {
            ProgrammeProgress(programme, now, Modifier.padding(top = 3.dp).width(58.dp).testTag("livetv_listing_progress"))
        }
    }
}
