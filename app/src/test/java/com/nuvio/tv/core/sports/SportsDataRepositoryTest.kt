package com.nuvio.tv.core.sports

import io.mockk.coEvery
import io.mockk.mockk
import java.time.YearMonth
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class SportsDataRepositoryTest {
    private val league = SportsHubCatalog.competition("soccer/eng.1")!!
    private val team = SportsEntity(SportsEntityKey("espn", SportsEntityKind.Team, "soccer:364"), "Liverpool",
        competitionId = league.competitionId, legacyId = "liverpool")

    @Test fun partialScheduleFailureKeepsVerifiedFixturesAndMarksFreshnessIncomplete() = runTest {
        val transport = mockk<SportsPublicTransport>()
        coEvery { transport.get(any(), any(), any()) } coAnswers {
            val url = firstArg<String>()
            when {
                "standings" in url -> SportsPublicResponse("""{"children":[]}""", 100L)
                "fixture=true" in url -> throw SportsDataUnavailableException()
                else -> SportsPublicResponse(EVENT, 200L)
            }
        }
        coEvery { transport.getInteractive(any(), any(), any()) } coAnswers {
            transport.get(firstArg(), secondArg(), thirdArg())
        }
        val detail = SportsDataRepository(transport).detail(team, YearMonth.of(2026, 11))
        assertEquals(listOf("espn:soccer:9001"), detail.fixtures.map { it.id })
        assertTrue(detail.stale)
        assertNotNull(detail.error)
        assertNull(detail.facts) // No invented manager/stadium from an event venue.
    }

    @Test fun verifiedCompetitionLogoIsReusedForLegacyFollowEvenOnAnEmptyDay() = runTest {
        val transport = mockk<SportsPublicTransport>()
        coEvery { transport.get(any(), any(), any()) } returns SportsPublicResponse(
            """{"leagues":[{"id":"700","slug":"eng.1","uid":"s:600~l:700","logos":[{"href":"https://a.espncdn.com/league.png"}]}],"events":[]}""", 100L)
        val repo = SportsDataRepository(transport)
        val prefs = SportsPreferences(true, setOf(SportsKind.Soccer), soccerLeagueIds = setOf("premier-league"))
        repo.today(prefs, java.time.LocalDate.of(2026, 11, 15))
        val followed = repo.followed(prefs).second.single()
        assertEquals(league.key, followed.key)
        assertEquals("https://a.espncdn.com/league.png", followed.logoUrl)
    }

    @Test fun countrySearchUsesCompetitionMembershipWithoutInventingClubNationality() = runTest {
        val transport = mockk<SportsPublicTransport>()
        coEvery { transport.get(any(), any(), any()) } returns SportsPublicResponse(
            """{"sports":[{"leagues":[{"teams":[{"team":{"id":"364","displayName":"Liverpool"}}]}]}]}""", 100L)
        val repo = SportsDataRepository(transport)
        val england = SportsHubCatalog.countries.first { it.countryCode == "GB-ENG" }
        val result = repo.search("", england)
        assertTrue(result.complete)
        assertEquals(listOf("Liverpool"), result.teams.map { it.name })
        assertNull(result.teams.single().countryCode)
        assertTrue(result.competitions.all { it.countryCode == "GB-ENG" })
    }

    @Test fun followedClubReceivesCupFixtureFromBoundedGlobalDayWithoutFollowingThatCup() = runTest {
        val transport = mockk<SportsPublicTransport>()
        val global = EVENT.replaceFirst("\"id\":\"9001\"", "\"id\":\"9001\",\"uid\":\"s:600~l:999999~e:9001\"")
        coEvery { transport.get(any(), any(), any()) } coAnswers {
            SportsPublicResponse(if ("soccer/all/scoreboard" in firstArg<String>()) global else """{"events":[]}""", 100L)
        }
        val prefs = SportsPreferences(true, setOf(SportsKind.Soccer), followedEntities = listOf(team))
        val day = java.time.Instant.parse("2026-11-15T12:00:00Z").atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        val page = SportsDataRepository(transport).today(prefs, day)
        assertEquals(listOf("espn:soccer:9001"), page.items.map { it.id })
        assertEquals("Soccer", page.items.single().competition.name)
        assertNull(page.items.single().competition.competitionId)
        assertEquals("soccer:league:999999", page.items.single().competition.key.id)
    }

    @Test fun legacyFavoriteReceivesVerifiedProviderIdentityAndBadgeWithoutChangingSavedSlug() = runTest {
        val transport = mockk<SportsPublicTransport>()
        coEvery { transport.get(any(), any(), any()) } returns SportsPublicResponse(
            """{"sports":[{"leagues":[{"teams":[{"team":{"id":"364","displayName":"Liverpool","logos":[{"href":"https://a.espncdn.com/liverpool.png"}]}}]}]}]}""", 100L)
        val repo = SportsDataRepository(transport)
        val prefs = SportsPreferences(true, setOf(SportsKind.Soccer), soccerTeamIds = setOf("liverpool"))
        assertEquals("local", repo.followed(prefs).first.single().key.provider)
        val progress = mutableListOf<SportsEntity>()
        repo.enrichLegacyFollows(prefs) { progress += it.first }
        assertEquals("soccer:364", progress.last().key.id)
        assertEquals("https://a.espncdn.com/liverpool.png", progress.last().logoUrl)
        assertEquals(setOf("liverpool"), prefs.soccerTeamIds)
        io.mockk.coVerify(exactly = 1) { transport.get(any(), any(), any()) }
    }

    @Test fun todayUsesOnlyProviderSupportedSingleDayKeysAndDeduplicatesBoundaryResults() = runTest {
        val transport = mockk<SportsPublicTransport>()
        val requested = java.util.Collections.synchronizedList(mutableListOf<String>())
        coEvery { transport.get(any(), any(), any()) } coAnswers {
            requested += firstArg<String>()
            SportsPublicResponse(EVENT, 100L)
        }
        val prefs = SportsPreferences(true, setOf(SportsKind.Soccer), soccerLeagueIds = setOf("premier-league"))
        val day = java.time.Instant.parse("2026-11-15T12:00:00Z").atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        val page = SportsDataRepository(transport).today(prefs, day)
        assertTrue(requested.isNotEmpty())
        assertTrue(requested.all { Regex("[?&]dates=[0-9]{8}&").containsMatchIn(it) })
        assertEquals(scoreboardUtcDates(day).size, requested.size)
        assertEquals(listOf("espn:soccer:9001"), page.items.map { it.id })
    }

    @Test fun competitionMonthUsesMonthKeysRatherThanThirtyOneDailyCallsOrUnsupportedRanges() = runTest {
        val transport = mockk<SportsPublicTransport>()
        val requested = java.util.Collections.synchronizedList(mutableListOf<String>())
        coEvery { transport.getInteractive(any(), any(), any()) } coAnswers {
            val url = firstArg<String>()
            requested += url
            SportsPublicResponse(if ("standings" in url) """{"children":[]}""" else EVENT, 100L)
        }
        val month = YearMonth.of(2026, 11)
        val detail = SportsDataRepository(transport).detail(league, month)
        val scheduleCalls = requested.filter { "scoreboard" in it }
        assertTrue(scheduleCalls.size in 1..2)
        assertTrue(scheduleCalls.all { Regex("[?&]dates=[0-9]{6}&").containsMatchIn(it) })
        assertEquals(scoreboardUtcMonths(month).size, scheduleCalls.size)
        assertEquals(listOf("espn:soccer:9001"), detail.fixtures.map { it.id })
    }

    companion object {
        private const val EVENT = """{"events":[{"id":"9001","name":"Liverpool vs Arsenal","date":"2026-11-15T12:00Z","competitions":[{"id":"9001","date":"2026-11-15T12:00Z","status":{"type":{"state":"post","completed":true}},"competitors":[{"team":{"id":"364","displayName":"Liverpool"},"score":"2"},{"team":{"id":"359","displayName":"Arsenal"},"score":"1"}]}]}]}"""
    }
}
