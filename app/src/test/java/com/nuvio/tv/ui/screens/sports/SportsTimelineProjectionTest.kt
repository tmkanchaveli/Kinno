package com.nuvio.tv.ui.screens.sports

import com.nuvio.tv.core.livetv.LiveTvChannel
import com.nuvio.tv.core.livetv.LiveTvProgram
import com.nuvio.tv.core.sports.*
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class SportsTimelineProjectionTest {
    private val day = LocalDate.of(2026, 3, 29)
    private val zone = ZoneId.of("Europe/London")
    private val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
    private val end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    private val league = SportsEntity(SportsEntityKey("fixture", SportsEntityKind.Competition, "1"), "Cup")
    private val match = SportsFixture("first", SportsKind.Soccer, "Opening match", league, start,
        day.toString(), true, SportsFixtureStatus.Scheduled)

    @Test fun simultaneousKickoffsAndTimeTbcStayDistinct() {
        val fixtures = listOf(match.copy(id = "unconfirmed", timeConfirmed = false),
            match.copy(id = "second"), match, match.copy(id = "later", startMillis = start + 60 * 60_000),
            match.copy(id = "other-sport", sport = SportsKind.UFC))
        val rows = sportsTimelineRows(fixtures, emptyList(), day, zone, SportsKind.Soccer, "vs")
        assertEquals(listOf(listOf("first", "later"), listOf("second")), rows.map { row -> row.entries.map { it.id } })
        assertTrue(rows.flatMap { it.entries }.all { it.endMillis == null })
        assertEquals(2, rows.map { it.id }.distinct().size)
    }

    @Test fun overnightAiringUsesOriginalBroadcastTimesAndTheActualLocalDayLength() {
        val channel = LiveTvChannel("one", "Sports One", "https://example.invalid/live")
        val program = LiveTvProgram("Overnight coverage", start - 60_000, start + 60_000)
        val event = SportsEvent("broadcast", SportsKind.Soccer, channel, program, emptySet(), emptySet(), SportsEventState.OnNow)
        val rows = sportsTimelineRows(listOf(match.copy(startMillis = end)), listOf(event,
            event.copy(id = "tomorrow", program = program.copy(startMillis = end, endMillis = end + 60_000))),
            day, zone, null, "vs")
        val entry = rows.single().entries.single()
        assertEquals("channel:one", rows.single().id)
        assertEquals(program.startMillis, entry.startMillis)
        assertEquals(program.endMillis, entry.endMillis)
        assertEquals(23 * 60 * 60_000L, end - start)
    }
}
