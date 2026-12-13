package com.nuvio.tv.ui.screens.sports

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.R
import com.nuvio.tv.core.livetv.LiveTvChannel
import com.nuvio.tv.core.sports.*
import com.nuvio.tv.ui.navigation.LocalPrimaryPageActive
import com.nuvio.tv.ui.screens.livetv.GuideEntry
import com.nuvio.tv.ui.screens.livetv.GuidePosition
import com.nuvio.tv.ui.screens.livetv.GuideRow
import com.nuvio.tv.ui.screens.livetv.LiveTvProgrammeDialog
import com.nuvio.tv.ui.screens.livetv.ProgrammeTimelineGuideWithAnchor
import com.nuvio.tv.ui.screens.livetv.visualEnd
import java.time.LocalDate
import java.time.ZoneId

/** Timed fixtures and confirmed broadcasts have independent identities and activation behaviour. */
internal fun sportsTimelineRows(
    fixtures: List<SportsFixture>, broadcasts: List<SportsEvent>, day: LocalDate,
    zone: ZoneId, sport: SportsKind?, versus: String,
): List<GuideRow> {
    val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
    val end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    return buildList {
        fixtures.asSequence().filter {
            val time = it.startMillis
            it.timeConfirmed && time != null && time >= start && time < end && (sport == null || sport == it.sport)
        }.distinctBy { it.id }.groupBy { it.competition.key }.forEach { (key, matches) ->
            val competition = matches.first().competition
            val lanes = mutableListOf<MutableList<GuideEntry>>()
            for (fixture in matches.sortedWith(compareBy({ it.startMillis }, { it.id }))) {
                val score = fixture.participants.takeIf { fixture.status != SportsFixtureStatus.Scheduled &&
                    it.size == 2 && it.all { p -> !p.score.isNullOrBlank() } }?.joinToString(" – ") { it.score.orEmpty() }
                val entry = GuideEntry(fixture.id, fixture.hubDisplayTitle(versus), requireNotNull(fixture.startMillis),
                    description = listOfNotNull(score, fixture.statusText?.takeIf { fixture.status != SportsFixtureStatus.Scheduled },
                        fixture.eventVenue).filter(String::isNotBlank).joinToString(" · ").ifEmpty { null })
                // Concurrent matches stay individually reachable under the same competition.
                val lane = lanes.firstOrNull { it.last().visualEnd() <= entry.startMillis }
                    ?: mutableListOf<GuideEntry>().also(lanes::add)
                lane.add(entry)
            }
            lanes.forEachIndexed { index, entries ->
                add(GuideRow("league:${key.storageKey}:$index", competition.name, competition.logoUrl, entries))
            }
        }
        broadcasts.filter {
            it.program.startMillis < end && it.program.endMillis > start && it.program.endMillis > it.program.startMillis &&
                (sport == null || sport == it.sport)
        }.distinctBy { it.id }.groupBy { it.channel.id }.forEach { (id, events) ->
            val channel = events.first().channel
            add(GuideRow("channel:$id", channel.name, channel.logoUrl, events.sortedBy { it.program.startMillis }.map {
                GuideEntry(it.id, it.program.title, it.program.startMillis, it.program.endMillis, it.program.description, it.program.imageUrl)
            }))
        }
    }
}

@Composable
internal fun SportsTimelineGuide(
    state: SportsScreenState, sport: SportsKind?, restoredPosition: GuidePosition?,
    onBack: () -> Unit, onFixture: (GuidePosition, SportsFixture) -> Unit, onPlay: (LiveTvChannel) -> Unit,
) {
    val hub = state.hub
    val versus = stringResource(R.string.sports_hub_versus)
    val zone = ZoneId.systemDefault()
    val rows = remember(hub.fixtures, state.matches.events, hub.day, zone, sport, versus) {
        sportsTimelineRows(hub.fixtures, state.matches.events, hub.day, zone, sport, versus)
    }
    val now = state.guideTimeMillis.takeIf { it > 0 } ?: remember { System.currentTimeMillis() }
    val title = stringResource(R.string.sports_hub_title) + " · " + stringResource(R.string.livetv_guide)
    val heading = remember(rows) {
        when {
            rows.all { it.id.startsWith("channel:") } -> R.string.livetv_channels
            rows.all { it.id.startsWith("league:") } -> R.string.sports_hub_competitions
            else -> R.string.stream_info_source
        }
    }
    var upcomingBroadcast by remember { mutableStateOf<SportsEvent?>(null) }
    Box(Modifier.fillMaxSize().testTag("sports_timeline_guide")) {
        if (rows.isEmpty()) {
            val pageEntry = LocalContentFocusRequester.current
            val back = remember(pageEntry) { if (pageEntry == FocusRequester.Default) FocusRequester() else pageEntry }
            val active = LocalPrimaryPageActive.current
            LaunchedEffect(active) { if (active) { withFrameNanos { }; back.requestFocus() } }
            val message = when {
                hub.loading -> stringResource(R.string.sports_loading)
                hub.fixtures.any { (sport == null || it.sport == sport) && (!it.timeConfirmed || it.startMillis == null) } ->
                    stringResource(R.string.sports_hub_fixtures) + " · " + stringResource(R.string.sports_hub_time_tbc)
                hub.error != null -> stringResource(R.string.sports_hub_unavailable)
                else -> stringResource(R.string.sports_hub_no_fixtures)
            }
            SportsMessage(message, stringResource(R.string.sports_hub_back), onBack, back)
        } else {
            val opening = remember(rows, hub.day) {
                val entries = rows.flatMap { row -> row.entries.map { row to it } }.sortedBy { it.second.startMillis }
                entries.firstOrNull { (_, e) -> e.endMillis != null && now >= e.startMillis && now < e.endMillis }
                    ?: entries.firstOrNull { it.second.startMillis >= now } ?: if (hub.day == LocalDate.now(zone)) entries.last() else entries.first()
            }
            val selected = opening.second
            val openingTime = if (selected.endMillis != null && now in selected.startMillis until selected.endMillis) now
                else selected.startMillis.coerceAtLeast(hub.day.atStartOfDay(zone).toInstant().toEpochMilli())
            ProgrammeTimelineGuideWithAnchor(title, rows, now, opening.first.id, onBack,
                onActivate = { row, item, position ->
                    if (item != null) {
                        if (row.id.startsWith("league:")) {
                            hub.fixtures.firstOrNull { it.id == item.id }?.let { onFixture(position, it) }
                        } else {
                            state.matches.events.firstOrNull { it.id == item.id }?.let {
                                if (it.program.isAiringAt(System.currentTimeMillis())) onPlay(it.channel) else upcomingBroadcast = it
                            }
                        }
                    }
                }, initialTimeMillis = openingTime, rowHeading = stringResource(heading), restoredPosition = restoredPosition)
            upcomingBroadcast?.let { LiveTvProgrammeDialog(it.channel, it.program) { upcomingBroadcast = null } }
        }
    }
}
