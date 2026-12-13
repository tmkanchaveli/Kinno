@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.nuvio.tv.ui.screens.sports

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.focusable
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import com.nuvio.tv.R
import com.nuvio.tv.core.livetv.LiveTvChannel
import com.nuvio.tv.core.livetv.LiveTvState
import com.nuvio.tv.core.sports.*
import com.nuvio.tv.ui.navigation.LocalPrimaryPageActive
import com.nuvio.tv.ui.screens.livetv.LiveChannelTimeline
import com.nuvio.tv.ui.screens.livetv.liveGuideEmptyState
import com.nuvio.tv.ui.theme.KinnoMaterialBackground
import com.nuvio.tv.ui.theme.NuvioTheme
import java.time.YearMonth

@Composable
internal fun SportsHubEntityDetail(
    detail: SportsEntityDetailState,
    followed: Boolean,
    saving: Boolean,
    saveFailed: Boolean,
    focus: SportsHubFocusState,
    scroll: LazyListState,
    entry: FocusRequester,
    onFollow: () -> Unit,
    onMonth: (YearMonth) -> Unit,
    onFixture: (SportsFixture) -> Unit,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dates = rememberSportsHubDateLabels()
    Column(modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SportsHubAction(stringResource(R.string.sports_hub_back), onBack, icon = Icons.AutoMirrored.Outlined.ArrowBack,
            modifier = Modifier.focusRequester(entry).testTag("sports_detail_back").sportsHubFocus(focus, "detail:back"))
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth >= 720.dp
            if (wide) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Box(Modifier.width(272.dp).fillMaxHeight()) {
                    KinnoMaterialBackground(Modifier.matchParentSize(), cornerRadius = 20.dp)
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        item { SportsEntityIdentity(detail, followed, saving, saveFailed, focus, onFollow) }
                        if (detail.form.isNotEmpty()) item { SportsForm(detail.form) }
                        detail.facts?.let { facts ->
                            facts.manager?.let { item { SportsFact(stringResource(R.string.sports_hub_manager), it) } }
                            facts.stadium?.let { item { SportsFact(stringResource(R.string.sports_hub_stadium), it) } }
                            facts.foundedYear?.let { item { SportsFact(stringResource(R.string.sports_hub_founded), it.toString()) } }
                        }
                    }
                }
                SportsEntityFixtures(detail, focus, scroll, onMonth, onFixture, onRetry, Modifier.weight(1f).fillMaxHeight())
            } else LazyColumn(Modifier.fillMaxSize(), state = scroll, contentPadding = PaddingValues(2.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                item(key = "identity") { SportsEntityIdentity(detail, followed, saving, saveFailed, focus, onFollow) }
                if (detail.form.isNotEmpty()) item { SportsForm(detail.form) }
                detail.facts?.let { facts ->
                    facts.manager?.let { item { SportsFact(stringResource(R.string.sports_hub_manager), it) } }
                    facts.stadium?.let { item { SportsFact(stringResource(R.string.sports_hub_stadium), it) } }
                    facts.foundedYear?.let { item { SportsFact(stringResource(R.string.sports_hub_founded), it.toString()) } }
                }
                item(key = "month") { SportsMonthSelector(detail.month, onMonth, focus) }
                item(key = "status") { SportsDetailStatus(detail, onRetry) }
                items(detail.fixtures, key = { it.id }, contentType = { "fixture" }) { fixture ->
                    SportsFixtureListRow(fixture, dates, { onFixture(fixture) }, Modifier.sportsHubFocus(focus, "detail-fixture:${fixture.id}"))
                }
                if (detail.standings.isNotEmpty()) item { SportsStandings(detail.standings, detail.entity.key) }
            }
        }
    }
}

@Composable
private fun SportsEntityIdentity(detail: SportsEntityDetailState, followed: Boolean, saving: Boolean,
    saveFailed: Boolean, focus: SportsHubFocusState, onFollow: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SportsHubEmblem(detail.entity.logoUrl, detail.entity.name, detail.entity.sport, 88.dp)
        Text(detail.entity.name, style = MaterialTheme.typography.headlineSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
        detail.entity.countryName?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextSecondary) }
        SportsHubAction(stringResource(if (followed) R.string.sports_hub_following else R.string.sports_hub_follow),
            onFollow, icon = if (followed) Icons.Outlined.Star else Icons.Outlined.StarBorder,
            chosen = followed, enabled = !saving, glass = true,
            modifier = Modifier.testTag("sports_detail_follow").sportsHubFocus(focus, "detail:follow"))
        if (saveFailed) Text(stringResource(R.string.sports_hub_follow_failed), style = MaterialTheme.typography.bodySmall,
            color = NuvioTheme.colors.Error)
    }
}

@Composable
private fun SportsEntityFixtures(detail: SportsEntityDetailState, focus: SportsHubFocusState, scroll: LazyListState,
    onMonth: (YearMonth) -> Unit, onFixture: (SportsFixture) -> Unit, onRetry: () -> Unit, modifier: Modifier) {
    val dates = rememberSportsHubDateLabels()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SportsMonthSelector(detail.month, onMonth, focus)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = scroll, contentPadding = PaddingValues(2.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item(key = "status") { SportsDetailStatus(detail, onRetry) }
            items(detail.fixtures, key = { it.id }, contentType = { "fixture" }) { fixture ->
                SportsFixtureListRow(fixture, dates, { onFixture(fixture) }, Modifier.sportsHubFocus(focus, "detail-fixture:${fixture.id}"))
            }
            if (detail.standings.isNotEmpty()) item(key = "standings") { SportsStandings(detail.standings, detail.entity.key) }
        }
    }
}

@Composable
private fun SportsDetailStatus(detail: SportsEntityDetailState, onRetry: () -> Unit) {
    when {
        detail.loading && detail.fixtures.isEmpty() -> SportsHubNotice(stringResource(R.string.sports_hub_loading))
        detail.error != null && detail.fixtures.isEmpty() -> SportsHubNotice(stringResource(R.string.sports_hub_unavailable)) {
            SportsHubAction(stringResource(R.string.sports_hub_retry), onRetry)
        }
        !detail.loading && detail.fixtures.isEmpty() -> SportsHubNotice(stringResource(R.string.sports_hub_no_month_fixtures))
        detail.stale || detail.error != null -> Text(stringResource(R.string.sports_hub_refresh_failed),
            style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary)
    }
}

@Composable
private fun SportsMonthSelector(month: YearMonth, onMonth: (YearMonth) -> Unit, focus: SportsHubFocusState) {
    val dates = rememberSportsHubDateLabels()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SportsHubAction(stringResource(R.string.sports_hub_previous_month), { onMonth(month.minusMonths(1)) },
            icon = Icons.Outlined.ChevronLeft, iconOnly = true, enabled = month > YearMonth.now().minusMonths(12),
            modifier = Modifier.testTag("sports_month_previous").sportsHubFocus(focus, "detail:previous"))
        Text(dates.month(month), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f), maxLines = 2)
        SportsHubAction(stringResource(R.string.sports_hub_next_month), { onMonth(month.plusMonths(1)) },
            icon = Icons.Outlined.ChevronRight, iconOnly = true, enabled = month < YearMonth.now().plusMonths(18),
            modifier = Modifier.testTag("sports_month_next").sportsHubFocus(focus, "detail:next"))
    }
}

@Composable
private fun SportsFixtureListRow(fixture: SportsFixture, dates: SportsHubDateLabels, onClick: () -> Unit, modifier: Modifier) {
    val time = if (fixture.timeConfirmed && fixture.startMillis != null) dates.time(fixture.startMillis) else stringResource(R.string.sports_hub_time_tbc)
    val date = dates.fixtureDay(fixture)?.let(dates::day).orEmpty()
    val status = fixture.hubStatusLabel()
    val displayTitle = fixture.hubDisplayTitle(stringResource(R.string.sports_hub_versus))
    SportsHubCard("$displayTitle, $date, $time, $status", onClick, modifier.fillMaxWidth().heightIn(min = 88.dp)) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.width(100.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(date, style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary, maxLines = 2)
                Text(time, style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"), maxLines = 2)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(displayTitle, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(fixture.competition.name, style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val scores = fixture.hubSoccerPair()?.takeIf {
                fixture.status != SportsFixtureStatus.Scheduled && it.all { p -> p.score != null } }
                ?.joinToString(" – ") { it.score.orEmpty() }
            Column(Modifier.widthIn(max = 90.dp), horizontalAlignment = Alignment.End) {
                scores?.let { Text(it, style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum")) }
                Text(status, style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun SportsForm(form: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.sports_hub_form), style = MaterialTheme.typography.labelLarge, color = NuvioTheme.colors.TextSecondary)
        Text(form.takeLast(5).joinToString("  "), style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun SportsFact(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun SportsStandings(rows: List<SportsStanding>, selected: SportsEntityKey) {
    Column(Modifier.fillMaxWidth().padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.sports_hub_standings), style = MaterialTheme.typography.titleLarge)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.sports_hub_team), modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
            Text(stringResource(R.string.sports_hub_played), modifier = Modifier.width(48.dp), style = MaterialTheme.typography.labelMedium)
            Text(stringResource(R.string.sports_hub_points), modifier = Modifier.width(48.dp), style = MaterialTheme.typography.labelMedium)
        }
        rows.forEach { standing ->
            var rowFocused by remember(standing.team.key) { mutableStateOf(false) }
            val label = listOfNotNull(standing.rank?.toString(), standing.team.name,
                standing.played?.let { stringResource(R.string.sports_hub_played_count, it) },
                standing.points?.let { stringResource(R.string.sports_hub_points_count, it) }).joinToString(", ")
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .border(1.25.dp, if (rowFocused) NuvioTheme.colors.FocusRing else Color.Transparent, RoundedCornerShape(8.dp))
                .padding(vertical = 4.dp, horizontal = 4.dp)
                .semantics(mergeDescendants = true) { contentDescription = label }
                .onFocusChanged { rowFocused = it.isFocused }.focusable(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(standing.rank?.toString() ?: "—", modifier = Modifier.width(32.dp),
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"))
                Text(standing.team.name, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (standing.team.key == selected) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium)
                Text(standing.played?.toString() ?: "—", modifier = Modifier.width(48.dp),
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"))
                Text(standing.points?.toString() ?: "—", modifier = Modifier.width(48.dp),
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"))
            }
        }
    }
}

@Composable
internal fun SportsHubFixtureDetail(fixture: SportsFixture, busy: Boolean, focus: SportsHubFocusState,
    entry: FocusRequester, onBack: () -> Unit, onPlay: (LiveTvChannel) -> Unit,
    live: LiveTvState, now: Long, onSources: () -> Unit, modifier: Modifier = Modifier) {
    val dates = rememberSportsHubDateLabels()
    val displayTitle = fixture.hubDisplayTitle(stringResource(R.string.sports_hub_versus))
    val active = LocalPrimaryPageActive.current
    var returningFromSources by remember(fixture.id) { mutableStateOf(false) }
    var showingGuide by remember(fixture.id) { mutableStateOf(false) }
    val scroll = rememberLazyListState()
    LaunchedEffect(active) {
        if (active && returningFromSources) {
            returningFromSources = false
            // The source action can disappear when the new guide arrives.
            scroll.scrollToItem(0)
            focus.pending = "fixture-detail:back"
        }
    }
    if (showingGuide) {
        // Keep the originating match and its parent (dashboard, sports guide or team) in place.
        val close = {
            showingGuide = false
            focus.pending = if (fixture.watchOptions.isEmpty() && fixtureGuideStatus(live).second == R.string.livetv_guide) "fixture-detail:guide"
                else "fixture-detail:back"
        }
        BackHandler(enabled = active, onBack = close)
        LiveChannelTimeline(live.channels, live.programs, now, initialChannelId = null, onBack = close,
            preferredTimeMillis = fixture.startMillis?.takeIf {
                fixture.status == SportsFixtureStatus.Scheduled && fixture.timeConfirmed && it > now
            },
            onWatch = { channel, _ -> if (!busy) onPlay(channel) },
            emptyState = liveGuideEmptyState(live, false, false, onSources, close))
        return
    }
    LazyColumn(modifier.fillMaxSize().padding(horizontal = 32.dp), contentPadding = PaddingValues(vertical = 12.dp),
        state = scroll, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            SportsHubAction(stringResource(R.string.sports_hub_back), onBack, icon = Icons.AutoMirrored.Outlined.ArrowBack,
                modifier = Modifier.focusRequester(entry).testTag("sports_fixture_back").sportsHubFocus(focus, "fixture-detail:back"))
        }
        item {
            Text(displayTitle, style = MaterialTheme.typography.headlineMedium)
            Text(fixture.competition.name, style = MaterialTheme.typography.titleMedium, color = NuvioTheme.colors.TextSecondary)
        }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                fixture.participants.takeIf { fixture.sport != SportsKind.F1 && it.size == 2 }.orEmpty().forEach { participant ->
                    Column(Modifier.widthIn(max = 220.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SportsHubEmblem(participant.entity.logoUrl, participant.entity.name, fixture.sport, 80.dp)
                        Text(participant.entity.name, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                        if (fixture.status != SportsFixtureStatus.Scheduled) participant.score?.let {
                            Text(it, style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"))
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(fixture.hubStatusLabel(), style = MaterialTheme.typography.titleMedium)
                    dates.fixtureDay(fixture)?.let { Text(dates.day(it), style = MaterialTheme.typography.bodyMedium) }
                    Text(if (fixture.timeConfirmed && fixture.startMillis != null) dates.time(fixture.startMillis)
                        else stringResource(R.string.sports_hub_time_tbc), style = MaterialTheme.typography.bodyMedium)
                    fixture.eventVenue?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary) }
                }
            }
        }
        item {
            if (fixture.watchOptions.isNotEmpty()) {
                SportsHubSectionHeading(stringResource(R.string.sports_hub_watch_options))
            } else {
                FixtureGuideStatus(live, focus, onGuide = { showingGuide = true }) {
                    returningFromSources = true
                    onSources()
                }
            }
        }
        items(fixture.watchOptions, key = { "${it.channel.id}:${it.program.startMillis}" }) { option ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(option.channel.name, style = MaterialTheme.typography.titleMedium)
                    if (!option.fixtureConfirmed) Text(stringResource(R.string.sports_hub_possible_channel),
                        style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary)
                    Text(option.program.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(dates.time(option.program.startMillis), style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary)
                }
                SportsHubAction(stringResource(R.string.sports_hub_open_channel), { onPlay(option.channel) }, enabled = !busy, glass = true,
                    modifier = Modifier.sportsHubFocus(focus, "watch:${option.channel.id}"))
            }
        }
    }
}

private fun fixtureGuideStatus(live: LiveTvState): Pair<Int, Int?> = when {
    live.storageFailed -> R.string.livetv_storage_failed to null
    !live.ready || live.refreshing -> R.string.livetv_refreshing to null
    live.settings.sources.isEmpty() -> R.string.sports_sources_needed to R.string.sports_connect_live_tv
    live.failedSourceIds.isNotEmpty() -> R.string.livetv_source_failed to R.string.livetv_sources
    live.channels.isEmpty() -> R.string.sports_no_live_channels to R.string.livetv_sources
    live.guideFailed -> R.string.livetv_guide_failed to R.string.livetv_sources
    live.programs.values.none { it.isNotEmpty() } -> R.string.livetv_no_programme to R.string.livetv_add_epg
    else -> R.string.sports_hub_no_watch_match to R.string.livetv_guide
}

@Composable
private fun FixtureGuideStatus(live: LiveTvState, focus: SportsHubFocusState, onGuide: () -> Unit, onSources: () -> Unit) {
    val (message, action) = fixtureGuideStatus(live)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.sports_hub_watch_options), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(message), style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextSecondary)
        if (action == R.string.livetv_guide) {
            SportsHubAction(stringResource(R.string.livetv_guide), onGuide,
                modifier = Modifier.testTag("sports_fixture_guide").sportsHubFocus(focus, "fixture-detail:guide"))
        } else if (action != null) {
            SportsHubAction(stringResource(action), onSources, modifier = Modifier.testTag("sports_fixture_sources"))
        }
    }
}
