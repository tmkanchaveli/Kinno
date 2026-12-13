@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.nuvio.tv.ui.screens.sports

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import com.nuvio.tv.R
import com.nuvio.tv.core.livetv.LiveTvChannel
import com.nuvio.tv.core.sports.*
import com.nuvio.tv.ui.theme.NuvioTheme
import java.time.LocalDate

@Stable
internal class SportsDashboardScrollState {
    val vertical = LazyListState()
    val today = LazyListState()
    val teams = LazyListState()
    val leagues = LazyListState()
}

@Composable
internal fun SportsHubDashboard(
    hub: SportsHubState,
    guide: SportsBrowseResult,
    preferences: SportsPreferences,
    busy: Boolean,
    entry: FocusRequester,
    focus: SportsHubFocusState,
    scroll: SportsDashboardScrollState,
    selectedSport: SportsKind?,
    onSport: (SportsKind?) -> Unit,
    onDay: (LocalDate) -> Unit,
    onSearch: () -> Unit,
    onManage: () -> Unit,
    onEntity: (SportsEntity) -> Unit,
    onFixture: (SportsFixture) -> Unit,
    onPlay: (LiveTvChannel) -> Unit,
    onRefresh: () -> Unit,
    onSources: () -> Unit,
    onGuide: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dates = rememberSportsHubDateLabels()
    val fixtures = remember(hub.fixtures, selectedSport) {
        hub.fixtures.filter { selectedSport == null || it.sport == selectedSport }
    }
    val sports = remember(preferences.sports) { preferences.sports.sortedBy { it.ordinal } }
    val guideEvents = remember(guide.events, selectedSport) { guide.events.filter { selectedSport == null || it.sport == selectedSport } }
    val candidates = remember(guide.candidates, selectedSport) { guide.candidates.filter { selectedSport == null || selectedSport in it.sports } }
    LazyColumn(modifier.fillMaxSize().testTag("sports_hub_dashboard"), state = scroll.vertical,
        contentPadding = PaddingValues(start = 32.dp, end = 32.dp, top = 4.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "context") {
            Column(Modifier.fillMaxWidth().heightIn(min = 116.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.sports_hub_title), style = MaterialTheme.typography.headlineLarge)
                Text(stringResource(R.string.kinno_sports_subtitle), style = MaterialTheme.typography.bodyMedium,
                    color = NuvioTheme.colors.TextSecondary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SportsHubAction(stringResource(R.string.sports_hub_search_short), onSearch, icon = Icons.Outlined.Search,
                        glass = true, modifier = Modifier.focusRequester(entry).testTag("sports_hub_search")
                            .sportsHubFocus(focus, "overview:search"))
                    SportsHubAction(stringResource(R.string.livetv_guide), onGuide, icon = Icons.Outlined.DateRange,
                        glass = true, modifier = Modifier.testTag("sports_hub_guide").sportsHubFocus(focus, "overview:guide"))
                    SportsHubAction(stringResource(R.string.sports_hub_manage), onManage, icon = Icons.Outlined.Tune,
                        modifier = Modifier.testTag("sports_hub_manage").sportsHubFocus(focus, "overview:manage"))
                }
                if (sports.size > 1) SportsHubSportTabs(sports, selectedSport, onSport, focus)
            }
        }
        item(key = "today") {
            SportsHubSectionHeading(
                if (hub.day == LocalDate.now()) stringResource(R.string.sports_hub_today) else dates.day(hub.day),

            ) {
                Box(Modifier.height(28.dp).wrapContentSize(unbounded = true)) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SportsHubAction(stringResource(R.string.sports_hub_previous_day), { onDay(hub.day.minusDays(1)) },
                        icon = Icons.Outlined.ChevronLeft, iconOnly = true, modifier = Modifier.testTag("sports_day_previous"))
                    SportsHubAction(stringResource(R.string.sports_hub_next_day), { onDay(hub.day.plusDays(1)) },
                        icon = Icons.Outlined.ChevronRight, iconOnly = true, modifier = Modifier.testTag("sports_day_next"))
                }
                }
            }
            Spacer(Modifier.height(10.dp))
            when {
                fixtures.isNotEmpty() -> LazyRow(state = scroll.today, horizontalArrangement = Arrangement.spacedBy(16.dp),
                    contentPadding = PaddingValues(2.dp)) {
                    items(fixtures, key = { it.id }, contentType = { "fixture" }) { fixture ->
                        SportsHubMatchCard(fixture, { onFixture(fixture) },
                            modifier = Modifier.testTag("sports_fixture_${fixture.id}")
                                .sportsHubFocus(focus, "fixture:${fixture.id}"))
                    }
                }
                hub.loading -> SportsHubLoadingCards()
                hub.error != null -> SportsHubNotice(stringResource(R.string.sports_hub_unavailable)) {
                    SportsHubAction(stringResource(R.string.sports_hub_retry), onRefresh)
                }
                else -> SportsHubNotice(stringResource(R.string.sports_hub_no_fixtures), hub.coverageLabel)
            }
            if (fixtures.isNotEmpty() && (hub.stale || hub.error != null)) {
                Text(stringResource(R.string.sports_hub_refresh_failed), style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextSecondary, modifier = Modifier.padding(top = 8.dp))
            }
        }
        if (SportsKind.Soccer in preferences.sports && (selectedSport == null || selectedSport == SportsKind.Soccer)) item(key = "following") {
            BoxWithConstraints {
                if (maxWidth >= 720.dp) Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    SportsFollowRail(stringResource(R.string.sports_hub_my_teams), hub.followedTeams, scroll.teams,
                        stringResource(R.string.sports_hub_add_team), stringResource(R.string.sports_hub_empty_teams),
                        focus, onSearch, onEntity, SportsEntityKind.Team, Modifier.weight(1f))
                    SportsFollowRail(stringResource(R.string.sports_hub_my_leagues), hub.followedCompetitions, scroll.leagues,
                        stringResource(R.string.sports_hub_add_league), stringResource(R.string.sports_hub_empty_leagues),
                        focus, onSearch, onEntity, SportsEntityKind.Competition, Modifier.weight(1f))
                } else Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    SportsFollowRail(stringResource(R.string.sports_hub_my_teams), hub.followedTeams, scroll.teams,
                        stringResource(R.string.sports_hub_add_team), stringResource(R.string.sports_hub_empty_teams), focus, onSearch, onEntity, SportsEntityKind.Team)
                    SportsFollowRail(stringResource(R.string.sports_hub_my_leagues), hub.followedCompetitions, scroll.leagues,
                        stringResource(R.string.sports_hub_add_league), stringResource(R.string.sports_hub_empty_leagues), focus, onSearch, onEntity, SportsEntityKind.Competition)
                }
            }
        }
        if (guideEvents.isNotEmpty()) {
            item(key = "guide_heading") { SportsHubSectionHeading(stringResource(R.string.sports_hub_guide_title),
                stringResource(R.string.sports_hub_guide_hint)) }
            items(guideEvents.take(12), key = { "guide:${it.id}" }, contentType = { "guide" }) { event ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(event.program.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("${event.channel.name} · ${dates.time(event.program.startMillis)}", style = MaterialTheme.typography.bodySmall,
                            color = NuvioTheme.colors.TextSecondary)
                    }
                    SportsHubAction(stringResource(R.string.sports_hub_open_channel), { onPlay(event.channel) }, enabled = !busy,
                        modifier = Modifier.sportsHubFocus(focus, "guide:${event.id}"))
                }
            }
        }
        if (candidates.isNotEmpty()) {
            item(key = "candidates_heading") { SportsHubSectionHeading(stringResource(R.string.sports_hub_channel_candidates),
                stringResource(R.string.sports_hub_channel_candidates_hint)) }
            items(candidates.take(12), key = { "candidate:${it.channel.id}" }) { candidate ->
                SportsHubAction(candidate.channel.name, { onPlay(candidate.channel) }, enabled = !busy,
                    modifier = Modifier.sportsHubFocus(focus, "candidate:${candidate.channel.id}"))
            }
        }
        item(key = "sources") {
            hub.updatedAtMillis?.let { updated ->
                Text(stringResource(R.string.sports_hub_score_source,
                    stringResource(R.string.sports_hub_last_updated, dates.time(updated))),
                    style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SportsHubAction(stringResource(R.string.sports_hub_refresh), onRefresh,
                    modifier = Modifier.sportsHubFocus(focus, "overview:refresh"))
                SportsHubAction(stringResource(R.string.livetv_sources), onSources,
                    modifier = Modifier.sportsHubFocus(focus, "overview:sources"))
            }
        }
    }
}

@Composable
internal fun SportsHubMatchCard(fixture: SportsFixture, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val dates = rememberSportsHubDateLabels()
    val time = if (fixture.timeConfirmed && fixture.startMillis != null) dates.time(fixture.startMillis)
        else stringResource(R.string.sports_hub_time_tbc)
    val status = fixture.hubStatusLabel()
    val displayTitle = fixture.hubDisplayTitle(stringResource(R.string.sports_hub_versus))
    val two = fixture.hubSoccerPair()
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    SportsHubCard("$displayTitle, $status, $time", onClick, modifier.size(224.dp * scale, 165.dp * scale)) {
        Column(Modifier.fillMaxSize().sportsReferenceTileTone(fixture.sport).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(if (fixture.status == SportsFixtureStatus.Scheduled) time else status,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (fixture.status == SportsFixtureStatus.Live) Color.White else NuvioTheme.colors.TextPrimary,
                    modifier = Modifier.background(if (fixture.status == SportsFixtureStatus.Live) Color(0xFFBD001B)
                        else Color.Black.copy(alpha = 0.38f), androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.weight(1f))
                SportsHubEmblem(fixture.competition.logoUrl, fixture.competition.name, fixture.sport, 28.dp, backed = true)
            }
            if (two != null) Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly) {
                SportsHubEmblem(two[0].entity.logoUrl, two[0].entity.name, fixture.sport, 44.dp)
                val score = two.takeIf { fixture.status != SportsFixtureStatus.Scheduled && it.all { p -> !p.score.isNullOrBlank() } }
                    ?.joinToString(" – ") { it.score.orEmpty() }
                Text(score ?: stringResource(R.string.sports_hub_versus),
                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                    textAlign = TextAlign.Center, maxLines = 1)
                SportsHubEmblem(two[1].entity.logoUrl, two[1].entity.name, fixture.sport, 44.dp)
            } else Spacer(Modifier.weight(1f))
            Text(displayTitle, style = MaterialTheme.typography.titleSmall, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(fixture.competition.name, style = MaterialTheme.typography.bodySmall,
                color = NuvioTheme.colors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SportsParticipantLabel(participant: SportsParticipant, sport: SportsKind, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SportsHubEmblem(participant.entity.logoUrl, participant.entity.name, sport, 42.dp)
        Text(participant.entity.name, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SportsFollowRail(title: String, entities: List<SportsEntity>, state: LazyListState, add: String,
    empty: String, focus: SportsHubFocusState, onSearch: () -> Unit, onEntity: (SportsEntity) -> Unit,
    kind: SportsEntityKind,
    modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = NuvioTheme.colors.TextPrimary,
                modifier = Modifier.weight(1f, fill = false))
            Box(Modifier.width(48.dp).height(28.dp).wrapContentSize(unbounded = true)) {
                SportsHubAction(add, onSearch, icon = Icons.Outlined.Add, iconOnly = true, glass = true,
                    modifier = Modifier.testTag("sports_add_${kind.name}").sportsHubFocus(focus, "add:${kind.name}"))
            }
        }
        if (entities.isEmpty()) {
            Text(empty, style = MaterialTheme.typography.bodySmall,
                color = NuvioTheme.colors.TextSecondary, maxLines = 2)
        } else {
            val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val tileWidth = 87.dp * scale
            val tileHeight = 64.dp * scale
            LazyRow(Modifier.fillMaxWidth().height(tileHeight + 4.dp).testTag("sports_follow_${kind.name}"), state = state,
                horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(2.dp)) {
                items(entities, key = { it.key.storageKey }) { entity ->
                    SportsHubEntityCard(entity, { onEntity(entity) }, Modifier.width(tileWidth).height(tileHeight)
                        .testTag("sports_entity_${entity.key.storageKey}").sportsHubFocus(focus, "entity:${entity.key.storageKey}"))
                }
            }
        }
    }
}

@Composable
internal fun SportsHubEntityCard(entity: SportsEntity, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    SportsHubCard(entity.name, onClick, modifier) {
        Column(Modifier.fillMaxSize().sportsReferenceTileTone(entity.sport).padding(4.dp * scale),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp * scale, Alignment.CenterVertically)) {
            SportsHubEmblem(entity.logoUrl, entity.name, entity.sport, 22.dp * scale, backed = entity.key.kind == SportsEntityKind.Competition)
            Text(entity.name, style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, lineHeight = 16.sp),
                textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun SportsFixture.hubStatusLabel(): String = statusText?.takeIf {
    // Kickoff is already shown in the viewer's timezone; ESPN's scheduled text can contain a second EST date/time.
    status != SportsFixtureStatus.Scheduled && it.isNotBlank()
} ?: stringResource(when (status) {
    SportsFixtureStatus.Scheduled -> R.string.sports_hub_scheduled
    SportsFixtureStatus.Live -> R.string.sports_hub_live
    SportsFixtureStatus.Finished -> R.string.sports_hub_finished
    SportsFixtureStatus.Postponed -> R.string.sports_hub_postponed
    SportsFixtureStatus.Cancelled -> R.string.sports_hub_cancelled
    SportsFixtureStatus.Unknown -> R.string.sports_hub_status_unknown
})

internal fun SportsKind.hubDisplayName(): String = when (this) { SportsKind.Soccer -> "Soccer"; SportsKind.F1 -> "Formula 1"; SportsKind.UFC -> "UFC" }

@Composable
private fun SportsHubSportTabs(sports: List<SportsKind>, selected: SportsKind?, onSport: (SportsKind?) -> Unit,
    focus: SportsHubFocusState, modifier: Modifier = Modifier) {
    LazyRow(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        item { SportsHubAction(stringResource(R.string.sports_hub_all_sports), { onSport(null) }, chosen = selected == null,
            modifier = Modifier.sportsHubFocus(focus, "overview:sport:all")) }
        items(sports, key = { it.name }) { sport ->
            SportsHubAction(sport.hubDisplayName(), { onSport(sport) }, chosen = selected == sport,
                modifier = Modifier.sportsHubFocus(focus, "overview:sport:${sport.name}"))
        }
    }
}
