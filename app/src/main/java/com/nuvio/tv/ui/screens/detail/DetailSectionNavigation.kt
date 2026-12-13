package com.nuvio.tv.ui.screens.detail

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PeopleOutline
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.OndemandVideo
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.composed
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.MDBListRatings
import com.nuvio.tv.ui.components.ImdbRatingSourceLabel
import com.nuvio.tv.ui.components.MDBListRatingsRow
import com.nuvio.tv.ui.theme.KinnoPetrol
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.useKinnoPetrol
import java.util.Locale

// Keep legacy enum constants and ordinals for saved-state compatibility; they have no tabs.
internal enum class DetailSection { EPISODES, RATINGS, TRAILER, DETAILS, STARRING }

/** Preserve the original initial panel when available, including old saved DETAILS values. */
internal fun defaultDetailSection(sections: List<DetailSection>): DetailSection =
    sections.firstOrNull { it == DetailSection.EPISODES || it == DetailSection.TRAILER }
        ?: sections.firstOrNull { it == DetailSection.STARRING } ?: DetailSection.DETAILS

private fun Modifier.detailPanelFocus() = composed {
    var focused by remember { mutableStateOf(false) }
    onFocusChanged { focused = it.isFocused }.drawWithCache {
        val inset = 1.dp.toPx()
        onDrawBehind {
            if (focused) drawRoundRect(Color(0xFFFFBD70),
                topLeft = Offset(inset, inset),
                size = Size((size.width - 2 * inset).coerceAtLeast(0f), (size.height - 2 * inset).coerceAtLeast(0f)),
                cornerRadius = CornerRadius(12.dp.toPx()), style = Stroke(inset))
        }
    }
}

/** Focus previews the panel. Pending child returns retain ownership until deliberate traversal. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalTvMaterial3Api::class)
@Composable
internal fun DetailSectionTabs(
    sections: List<DetailSection>,
    selectedSection: DetailSection,
    requesters: Map<DetailSection, FocusRequester>,
    onSelected: (DetailSection) -> Unit,
    modifier: Modifier = Modifier,
    upFocusRequester: FocusRequester? = null,
    downFocusRequester: FocusRequester? = null,
    canFocus: Boolean = true,
    autoSelectOnFocus: Boolean = true,
) {
    var traversing by remember(autoSelectOnFocus) { mutableStateOf(false) }
    val petrol = useKinnoPetrol
    val focusColor = if (petrol) KinnoPetrol.Ivory else NuvioTheme.colors.FocusRing
    val markColor = if (petrol) KinnoPetrol.Amber else NuvioTheme.colors.Secondary
    val textColor = if (petrol) KinnoPetrol.Ivory else NuvioTheme.colors.TextPrimary
    val secondaryText = if (petrol) KinnoPetrol.SecondaryText else NuvioTheme.colors.TextSecondary
    FlowRow(modifier.fillMaxWidth().padding(horizontal = 48.dp, vertical = 4.dp)
        .onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown &&
                (it.key == Key.DirectionLeft || it.key == Key.DirectionRight || it.key == Key.Tab)) {
                traversing = true
            }
            false
        }
        .testTag("detail_section_tabs"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        sections.forEach { section ->
            if (section == DetailSection.DETAILS || section == DetailSection.RATINGS) return@forEach
            val label = stringResource(when (section) {
                DetailSection.EPISODES -> R.string.episodes_panel_title
                DetailSection.STARRING -> R.string.detail_tab_starring
                DetailSection.RATINGS -> R.string.detail_tab_ratings
                DetailSection.TRAILER -> R.string.detail_tab_trailer
                DetailSection.DETAILS -> R.string.tmdb_details_title
            })
            val icon = when (section) {
                DetailSection.EPISODES -> Icons.Outlined.Layers
                DetailSection.STARRING -> Icons.Outlined.PeopleOutline
                DetailSection.RATINGS -> Icons.Outlined.StarOutline
                DetailSection.TRAILER -> Icons.Outlined.OndemandVideo
                DetailSection.DETAILS -> Icons.Outlined.Info
            }
            val selected = section == selectedSection
            Button(onClick = { onSelected(section) },
                modifier = Modifier.heightIn(min = 48.dp).focusRequester(requesters.getValue(section))
                    .focusProperties {
                        this.canFocus = canFocus
                        if (upFocusRequester != null) up = upFocusRequester
                        if (downFocusRequester != null) down = downFocusRequester
                    }
                    .onFocusChanged {
                        if (it.isFocused && section != selectedSection && (autoSelectOnFocus || traversing)) {
                            onSelected(section)
                        }
                    }
                    .testTag("detail_tab_${section.name.lowercase(Locale.ROOT)}")
                    .semantics { role = Role.Tab; this.selected = selected }
                    .drawWithCache {
                        val halfMark = minOf(12.dp.toPx(), size.width / 2)
                        val markY = size.height - 3.dp.toPx()
                        val start = Offset(size.width / 2 - halfMark, markY)
                        val end = Offset(size.width / 2 + halfMark, markY)
                        onDrawBehind {
                            if (selected) drawLine(markColor, start, end,
                                strokeWidth = 2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                        }
                    },
                colors = ButtonDefaults.colors(containerColor = Color.Transparent,
                    focusedContainerColor = Color.Transparent, contentColor = if (selected) textColor else secondaryText,
                    focusedContentColor = textColor),
                border = ButtonDefaults.border(focusedBorder = Border(
                    BorderStroke(1.25.dp, focusColor), shape = RoundedCornerShape(12.dp))),
                shape = ButtonDefaults.shape(shape = RoundedCornerShape(12.dp)),
                scale = ButtonDefaults.scale(focusedScale = 1f),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(label, style = MaterialTheme.typography.titleMedium, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun DetailOverallRatingsPanel(
    imdbRating: Float?,
    mdbRatings: MDBListRatings?,
    mdbOrder: List<String>,
    focusRequester: FocusRequester,
    upFocusRequester: FocusRequester,
    downFocusRequester: FocusRequester? = null,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 48.dp, vertical = 20.dp)
        .focusRequester(focusRequester).focusProperties {
            up = upFocusRequester
            if (downFocusRequester != null) down = downFocusRequester
        }.detailPanelFocus().focusable().padding(14.dp).testTag("detail_overall_ratings"),
        verticalArrangement = Arrangement.spacedBy(20.dp)) {
        if (mdbRatings != null) {
            // One provider per row lets large text grow without clipping a horizontal score strip.
            mdbOrder.filter { provider -> when (provider) {
                "trakt" -> mdbRatings.trakt
                "imdb" -> mdbRatings.imdb
                "tmdb" -> mdbRatings.tmdb
                "letterboxd" -> mdbRatings.letterboxd
                "tomatoes" -> mdbRatings.tomatoes
                "audience" -> mdbRatings.audience
                "metacritic" -> mdbRatings.metacritic
                "mal" -> mdbRatings.mal
                else -> null
            } != null }.forEach { provider -> MDBListRatingsRow(mdbRatings, order = listOf(provider)) }
        } else if (imdbRating != null) {
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ImdbRatingSourceLabel(logoModifier = Modifier.size(40.dp),
                    textStyle = MaterialTheme.typography.titleLarge, textColor = Color(0xFFFFD343))
                Text(String.format(Locale.getDefault(), "%.1f", imdbRating),
                    style = MaterialTheme.typography.titleLarge, color = Color(0xFFFFD343))
            }
        }
    }
}
