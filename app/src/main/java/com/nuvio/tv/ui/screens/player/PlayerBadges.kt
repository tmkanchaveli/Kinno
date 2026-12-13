package com.nuvio.tv.ui.screens.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.HeroMetadataText
import com.nuvio.tv.ui.util.localizeEpisodeTitle
import androidx.compose.ui.unit.dp
import com.nuvio.tv.core.streams.StreamBadgeMatcher
import com.nuvio.tv.domain.model.StreamBadge
import com.nuvio.tv.ui.components.StreamImportedBadgeChip
import com.nuvio.tv.ui.theme.DMSansFamily
import com.nuvio.tv.ui.theme.InterFamily
import com.nuvio.tv.ui.theme.OpenSansFamily
import com.nuvio.tv.ui.util.languageCodeToName

@Composable
internal fun rememberPlayerBadges(viewModel: PlayerViewModel, uiState: PlayerUiState): List<StreamBadge> {
    if (!uiState.showPlayerBadges) return emptyList()
    val filters = if (uiState.isLive) uiState.playerBadgeFilters else emptyList()
    val selectedAudio = uiState.audioTracks.firstOrNull { it.isSelected }
    var mediaInfo by remember(uiState.currentStreamUrl, uiState.internalPlayerEngine, selectedAudio?.index) {
        mutableStateOf(PlayerMediaInfo())
    }
    var streamFilename by remember(uiState.currentStreamUrl) { mutableStateOf<String?>(null) }
    LaunchedEffect(uiState.currentStreamUrl, uiState.internalPlayerEngine, uiState.isBuffering,
        uiState.showControls, uiState.showLoadingOverlay, selectedAudio, filters) {
        if (uiState.showControls && !uiState.isBuffering) {
            mediaInfo = viewModel.playerMediaInfo()
            streamFilename = if (filters.isEmpty()) null else viewModel.playerStreamFilename()
        }
    }
    return remember(mediaInfo, selectedAudio?.language, streamFilename, uiState.currentStreamName, filters, uiState.ageRating, uiState.isLive) {
        val imported = if (filters.isEmpty()) emptyList() else {
            val language = selectedAudio?.language
            val decoder = playbackMatchText(mediaInfo, listOfNotNull(language, language?.let(::languageCodeToName)))
            val fields = listOfNotNull(streamFilename, uiState.currentStreamName).map(String::trim).filter(String::isNotBlank)
            val playback = refinePlaybackText(decoder, fields).takeIf(String::isNotBlank)
            StreamBadgeMatcher.matchedPlayerBadges(playback, fields, filters).filter { it.imageURL.isNotBlank() }
        }
        if (!uiState.isLive) {
            val language = selectedAudio?.language?.trim()?.takeUnless {
                it.isBlank() || it.equals("und", true) || it.equals("unknown", true)
            }?.let(::languageCodeToName)
            return@remember listOfNotNull(playerResolutionLabel(mediaInfo), language).map { StreamBadge(it) }
        }
        val badges = imported.ifEmpty { playerFormatLabels(mediaInfo).map { StreamBadge(it) } }
        val rating = uiState.ageRating?.trim()?.takeIf(String::isNotEmpty)
        if (rating == null || badges.any { it.name.equals(rating, true) }) badges else badges + StreamBadge(rating)
    }
}

private fun playerResolutionLabel(info: PlayerMediaInfo): String? =
    when (val token = resolutionTokens(info).firstOrNull()) {
        "4320p" -> "8K"
        "2160p" -> "4K"
        else -> token
    }

/** Format labels describe the active decoder and selected audio track. */
internal fun playerFormatLabels(info: PlayerMediaInfo): List<String> {
    val range = when {
        "DV" in info.hdr -> "Dolby Vision"
        info.hdr.isNotEmpty() -> "HDR"
        else -> null
    }
    val audio = when {
        info.audioCodec == "E-AC-3-JOC" || info.audioProfiles.any { it.contains("Atmos", true) } -> "Atmos"
        info.audioProfiles.any { it.equals("DTS:X", true) } -> "DTS:X"
        info.audioProfiles.any { it.equals("DTS-HD MA", true) } -> "DTS-HD MA"
        info.audioCodec == "E-AC-3" -> "Dolby Digital Plus"
        info.audioCodec == "AC-3" -> "Dolby Digital"
        else -> info.audioCodec?.takeIf(String::isNotBlank)
    }
    return listOfNotNull(playerResolutionLabel(info), range, audio)
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalTextApi::class)
@Composable
internal fun PlayerTransportHeading(
    uiState: PlayerUiState,
    badges: List<StreamBadge>,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val titleStyle = MaterialTheme.typography.headlineLarge
    val titleFamily = remember(titleStyle.fontFamily) {
        val family = titleStyle.fontFamily
        // The bundled fonts share one variable file per family. Select its real bold outlines.
        val resource = when (family) {
            InterFamily -> R.font.inter_variable
            DMSansFamily -> R.font.dm_sans_variable
            OpenSansFamily -> R.font.opensans_variable
            else -> null
        }
        resource?.let {
            FontFamily(Font(it, weight = FontWeight.Bold,
                variationSettings = FontVariation.Settings(FontVariation.weight(FontWeight.Bold.weight))))
        } ?: family
    }
    val season = uiState.currentSeason
    val episode = uiState.currentEpisode
    val episodic = episode != null && !uiState.isLive &&
        (season != null || uiState.contentType.equals("series", true) || uiState.contentType.equals("tv", true))
    val title = if (episodic) uiState.contentName?.takeIf(String::isNotBlank) ?: uiState.title else uiState.title
    val context = LocalContext.current
    val detail = if (episodic && episode != null) {
        val code = if (season != null) stringResource(R.string.player_compact_season_episode, season, episode)
            else stringResource(R.string.ratings_episode_label, episode)
        if (compact) code else {
            val episodeName = uiState.currentEpisodeTitle?.takeIf(String::isNotBlank)?.localizeEpisodeTitle(context)
            listOfNotNull(code, episodeName).joinToString(" · ")
        }
    } else uiState.releaseYear?.takeIf(String::isNotBlank)
    if (compact) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val hasMetadata = detail != null || badges.isNotEmpty()
            uiState.backdrop?.takeIf(String::isNotBlank)?.let { artwork ->
                AsyncImage(
                    model = artwork,
                    contentDescription = null,
                    modifier = Modifier.size(width = 40.dp, height = 22.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    contentScale = ContentScale.Crop,
                )
            }
            HeroMetadataText(
                text = title,
                modifier = (if (hasMetadata) Modifier.alignByBaseline() else Modifier).widthIn(max = 220.dp),
                style = titleStyle.copy(fontFamily = titleFamily, fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold),
                color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (detail != null) {
                HeroMetadataText(
                    text = detail,
                    modifier = Modifier.weight(1f, fill = false).alignByBaseline(),
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 17.sp),
                    color = Color(0xFFC6CDD3), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (badges.isNotEmpty()) PlayerHeadingBadges(badges, Modifier.alignByBaseline())
        }
    } else Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        HeroMetadataText(text = title,
            style = titleStyle.copy(fontFamily = titleFamily, fontSize = 32.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold),
            color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (detail != null || badges.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp), maxLines = 2) {
                if (detail != null) {
                    HeroMetadataText(text = detail, modifier = Modifier.align(Alignment.CenterVertically),
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 20.sp),
                        color = Color.White.copy(alpha = 0.92f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                for (badge in badges) {
                    if (badge.imageURL.isNotBlank()) {
                        androidx.compose.foundation.layout.Box(Modifier.align(Alignment.CenterVertically)) {
                            StreamImportedBadgeChip(badge)
                        }
                    } else {
                        Text(text = badge.name, modifier = Modifier.align(Alignment.CenterVertically)
                            .background(Color(0xCA45494C), RoundedCornerShape(5.dp))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp, lineHeight = 17.sp),
                            color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerHeadingBadges(badges: List<StreamBadge>, modifier: Modifier = Modifier) {
    val labelStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 11.5.sp, lineHeight = 14.sp)
    Row(
        modifier = modifier.background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(4.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        badges.forEachIndexed { index, badge ->
            if (index > 0) {
                Spacer(Modifier.size(width = 1.dp, height = 5.dp).background(Color.White.copy(alpha = 0.24f)))
            }
            Text(
                badge.name,
                style = labelStyle,
                color = Color(0xFFB5C0CB),
                maxLines = 1, softWrap = false,
            )
        }
    }
}
