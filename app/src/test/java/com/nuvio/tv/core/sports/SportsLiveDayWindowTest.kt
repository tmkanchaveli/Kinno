package com.nuvio.tv.core.sports

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class SportsLiveDayWindowTest {
    private val zone = ZoneId.of("Asia/Tbilisi")
    private val now = Instant.parse("2026-11-15T21:06:00Z").toEpochMilli()
    private val today = LocalDate.of(2026, 11, 16)
    private val live = SportsFixture("401861175", SportsKind.Soccer, "England at Spain",
        SportsHubCatalog.competition("soccer/uefa.nations")!!, Instant.parse("2026-11-15T19:45:00Z").toEpochMilli(),
        "2026-11-15", true, SportsFixtureStatus.Live)

    @Test fun liveSpainEnglandRemainsInTodayAfterTbilisiMidnight() {
        assertTrue(fixtureInDayWindow(live, today, now, zone))
        assertTrue(fixtureInDayWindow(live, today.minusDays(1), now, zone))
        assertEquals(LocalDate.of(2026, 11, 15), fixtureDate(live, zone))
    }

    @Test fun completedPostponedCancelledAndScheduledFixturesNeverCarryOver() {
        SportsFixtureStatus.entries.filter { it != SportsFixtureStatus.Live }.forEach {
            assertFalse(it.name, fixtureInDayWindow(live.copy(status = it), today, now, zone))
        }
    }

    @Test fun oldOrUnconfirmedLiveFixtureCannotRemainForever() {
        assertFalse(fixtureInDayWindow(live.copy(startMillis = now - SPORTS_LIVE_CARRY_MILLIS - 1), today, now, zone))
        assertFalse(fixtureInDayWindow(live.copy(timeConfirmed = false), today, now, zone))
        assertFalse(fixtureInDayWindow(live.copy(startMillis = null), today, now, zone))
    }

    @Test fun explicitHistoricalAndFutureViewsStayExact() {
        assertFalse(fixtureInDayWindow(live, today.minusDays(2), now, zone))
        assertFalse(fixtureInDayWindow(live, today.plusDays(1), now, zone))
        assertTrue(fixtureInDayWindow(live.copy(status = SportsFixtureStatus.Finished), today.minusDays(1), now, zone))
    }

    @Test fun carryWindowAddsOnlyMissingUtcDayAndRemainsBounded() {
        assertEquals(listOf(today.minusDays(1), today), scoreboardRequestDates(today, now, zone))
        val utcNow = Instant.parse("2026-11-16T00:30:00Z").toEpochMilli()
        assertEquals(listOf(today.minusDays(1), today), scoreboardRequestDates(today, utcNow, ZoneId.of("UTC")))
        assertEquals(listOf(today.minusDays(1)), scoreboardRequestDates(today.minusDays(1), utcNow, ZoneId.of("UTC")))
        val easternNow = Instant.parse("2026-11-15T10:30:00Z").toEpochMilli()
        assertEquals(listOf(today.minusDays(2), today.minusDays(1), today),
            scoreboardRequestDates(today, easternNow, ZoneId.of("Pacific/Kiritimati")))
    }

    @Test fun currentAndPreviousDayHaveMinuteCacheFreshnessButOlderDatesDoNotPollAsLive() {
        assertEquals(60_000L, scoreboardRefreshAge(today, today))
        assertEquals(60_000L, scoreboardRefreshAge(today.minusDays(1), today))
        assertEquals(3_600_000L, scoreboardRefreshAge(today.minusDays(2), today))
        assertEquals(3_600_000L, scoreboardRefreshAge(today.plusDays(1), today))
    }
}
