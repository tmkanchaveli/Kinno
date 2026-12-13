package com.nuvio.tv.ui.screens.sports

import com.nuvio.tv.core.sports.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

class SportsHubDateLabelsTest {
    private val competition = SportsEntity(SportsEntityKey("fixture", SportsEntityKind.Competition, "league"), "Synthetic league")
    private fun fixture(confirmed: Boolean, millis: Long?, date: String?) = SportsFixture(
        "synthetic", SportsKind.Soccer, "Synthetic match", competition, millis, date, confirmed, SportsFixtureStatus.Scheduled)

    @Test fun dateOnlyFixtureKeepsProviderCalendarDayAcrossTimezones() {
        val labels = SportsHubDateLabels(Locale.US, ZoneId.of("America/Los_Angeles"))
        assertEquals(LocalDate.of(2026, 11, 15), labels.fixtureDay(fixture(false,
            Instant.parse("2026-11-15T00:00:00Z").toEpochMilli(), "2026-11-15")))
    }

    @Test fun confirmedKickoffUsesViewerLocalDay() {
        val instant = Instant.parse("2026-11-15T23:30:00Z").toEpochMilli()
        assertEquals(LocalDate.of(2026, 11, 16), SportsHubDateLabels(Locale.UK, ZoneId.of("Asia/Tbilisi"))
            .fixtureDay(fixture(true, instant, "2026-11-15")))
        assertEquals(LocalDate.of(2026, 11, 15), SportsHubDateLabels(Locale.UK, ZoneId.of("UTC"))
            .fixtureDay(fixture(true, instant, "2026-11-15")))
    }

    @Test fun missingOrMalformedDateNeverInventsToday() {
        val labels = SportsHubDateLabels(Locale.US, ZoneId.of("UTC"))
        assertNull(labels.fixtureDay(fixture(false, null, null)))
        assertNull(labels.fixtureDay(fixture(false, null, "not a date")))
    }
}
