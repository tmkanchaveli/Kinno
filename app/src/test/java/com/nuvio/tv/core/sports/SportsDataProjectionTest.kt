package com.nuvio.tv.core.sports

import io.mockk.mockk
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class SportsDataProjectionTest {
    private val league = SportsHubCatalog.competitions.first()
    private val liverpool = SportsEntity(SportsEntityKey("espn", SportsEntityKind.Team, "soccer:364"), "Liverpool",
        competitionId = league.competitionId, legacyId = "liverpool")
    private val arsenal = liverpool.copy(key = liverpool.key.copy(id = "soccer:359"), name = "Arsenal", legacyId = "arsenal")
    private val other = liverpool.copy(key = liverpool.key.copy(id = "soccer:other"), name = "Another club", legacyId = null)
    private fun match(team: SportsEntity = liverpool, competition: SportsEntity = league) = SportsFixture(
        "fixture", SportsKind.Soccer, "Match", competition, Instant.parse("2026-11-15T23:30:00Z").toEpochMilli(),
        "2026-11-15", true, SportsFixtureStatus.Scheduled, participants = listOf(SportsParticipant(team), SportsParticipant(other)))

    @Test fun teamFavoriteDoesNotImplicitlyFollowItsWholeLeague() {
        val prefs = SportsPreferences(true, setOf(SportsKind.Soccer), followedEntities = listOf(liverpool))
        assertTrue(prefs.includesFixture(match()))
        assertFalse(prefs.includesFixture(match(arsenal)))
    }

    @Test fun explicitCompetitionAndTeamFavoritesAreAUnion() {
        val champions = SportsHubCatalog.competition("soccer/uefa.champions")!!
        val prefs = SportsPreferences(true, setOf(SportsKind.Soccer), followedEntities = listOf(liverpool, champions))
        assertTrue(prefs.includesFixture(match()))
        assertTrue(prefs.includesFixture(match(arsenal, champions)))
        assertFalse(prefs.includesFixture(match(arsenal)))
    }

    @Test fun legacyTeamAliasStillFiltersBeforeRemoteDirectoryResolution() {
        val prefs = SportsPreferences(true, setOf(SportsKind.Soccer), soccerTeamIds = setOf("liverpool"))
        assertTrue(prefs.includesFixture(match(liverpool.copy(legacyId = null, aliases = setOf("Liverpool")))))
        assertFalse(prefs.includesFixture(match(arsenal)))
    }

    @Test fun canonicalFavoriteRejectsSameNamedClubEvenWithAnOldLegacyAlias() {
        val prefs = SportsPreferences(true, setOf(SportsKind.Soccer), soccerTeamIds = setOf("liverpool"),
            followedEntities = listOf(liverpool))
        val uruguay = liverpool.copy(key = liverpool.key.copy(id = "soccer:5492"))
        assertFalse(prefs.includesFixture(match(uruguay)))
        assertTrue(prefs.includesFixture(match(liverpool)))
    }

    @Test fun resolvedLegacyIdentityMatchesCorrectClubAcrossUnknownCupsButNotNamesake() {
        val unknownCup = league.copy(key = league.key.copy(id = "soccer:league:999999"), competitionId = null, legacyId = null)
        val prefs = SportsPreferences(true, setOf(SportsKind.Soccer), soccerTeamIds = setOf("liverpool"))
        val verified = liverpool.copy(competitionId = null, legacyId = null)
        val namesake = verified.copy(key = verified.key.copy(id = "soccer:5492"))
        val identities = mapOf("liverpool" to liverpool.key)
        assertTrue(prefs.includesFixture(match(verified, unknownCup), identities))
        assertFalse(prefs.includesFixture(match(namesake, unknownCup), identities))
        assertFalse(prefs.includesFixture(match(verified, unknownCup)))
        assertFalse(prefs.includesFixture(match(namesake, unknownCup)))
    }

    @Test fun noFavoritesUsesBrowsingCoverageButUnknownFavoritesNeverBroaden() {
        assertTrue(SportsPreferences(true, setOf(SportsKind.Soccer)).includesFixture(match()))
        val unknown = liverpool.copy(key = liverpool.key.copy(provider = "other", id = "unknown"), legacyId = null)
        assertFalse(SportsPreferences(true, setOf(SportsKind.Soccer), followedEntities = listOf(unknown)).includesFixture(match()))
    }

    @Test fun legacyTeamCoverageIsNotSuppressedByFollowingACup() {
        val repo = SportsDataRepository(mockk())
        val prefs = SportsPreferences(true, setOf(SportsKind.Soccer), soccerLeagueIds = setOf("champions-league"), soccerTeamIds = setOf("liverpool"))
        val paths = repo.activeCompetitions(prefs).map { it.competitionId }
        assertTrue("soccer/eng.1" in paths)
        assertTrue("soccer/uefa.champions" in paths)
        assertFalse("racing/f1" in paths)
        assertEquals(paths.distinct(), paths)
    }

    @Test fun todayUsesDeviceDateForConfirmedTimeAndPreservesUnknownProviderDate() {
        assertEquals(LocalDate.parse("2026-11-16"), fixtureDate(match(), ZoneId.of("Asia/Tbilisi")))
        assertEquals(LocalDate.parse("2026-11-15"), fixtureDate(match().copy(startMillis = null, timeConfirmed = false), ZoneId.of("Asia/Tbilisi")))
    }

    @Test fun onlyCompletedFootballScoresProduceForm() {
        val win = match().copy(status = SportsFixtureStatus.Finished,
            participants = listOf(SportsParticipant(liverpool, "2"), SportsParticipant(other, "1")))
        val upcoming = win.copy(id = "next", status = SportsFixtureStatus.Scheduled)
        val unknown = win.copy(id = "unknown", participants = listOf(SportsParticipant(liverpool), SportsParticipant(other)))
        assertEquals(listOf("W"), teamForm(listOf(win, upcoming, unknown), liverpool.key))
    }

    @Test fun scoreboardDaysCoverLocalMidnightAndDstWithoutFetchingWholeWeeks() {
        val day = LocalDate.of(2026, 11, 16)
        assertEquals(listOf(day.minusDays(1), day), scoreboardUtcDates(day, ZoneId.of("Asia/Tbilisi")))
        assertEquals(listOf(day), scoreboardUtcDates(day, ZoneId.of("UTC")))
        val autumn = LocalDate.of(2026, 11, 1)
        assertEquals(listOf(autumn, autumn.plusDays(1)), scoreboardUtcDates(autumn, ZoneId.of("America/New_York")))
    }

    @Test fun scoreboardMonthsCoverBothLocalBoundariesWithAtMostTwoProviderMonthKeys() {
        val month = java.time.YearMonth.of(2026, 11)
        assertEquals(listOf("202610", "202611"), scoreboardUtcMonths(month, ZoneId.of("Asia/Tbilisi")))
        assertEquals(listOf("202611"), scoreboardUtcMonths(month, ZoneId.of("UTC")))
        assertEquals(listOf("202611", "202612"), scoreboardUtcMonths(month, ZoneId.of("America/New_York")))
    }
}
