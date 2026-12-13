package com.nuvio.tv.core.sports

import io.mockk.coEvery
import io.mockk.mockk
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Collections
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class SportsLiveRepositoryTest {
    private val now = Instant.parse("2026-11-15T21:06:00Z").toEpochMilli()
    private val zone = ZoneId.of("Asia/Tbilisi")
    private val today = LocalDate.of(2026, 11, 16)
    private val league = SportsHubCatalog.competition("soccer/eng.1")!!
    private val liverpool = SportsEntity(SportsEntityKey("espn", SportsEntityKind.Team, "soccer:364"), "Liverpool",
        competitionId = league.competitionId, legacyId = "liverpool")

    @Test fun leagueLiveCarryOverDeduplicatesUtcBoundariesAndFinishedMatchLeavesToday() = runTest {
        val transport = mockk<SportsPublicTransport>()
        val ages = Collections.synchronizedList(mutableListOf<Long>())
        val urls = Collections.synchronizedList(mutableListOf<String>())
        var finished = false
        coEvery { transport.get(any(), any(), any()) } coAnswers {
            urls += firstArg<String>(); ages += secondArg<Long>()
            SportsPublicResponse(feed(event("9001", "164", "Spain", finished = finished)), now)
        }
        val repository = SportsDataRepository(transport, { now }, { zone })
        val prefs = SportsPreferences(true, setOf(SportsKind.Soccer), soccerLeagueIds = setOf("premier-league"))
        val live = repository.today(prefs, today)
        assertEquals(listOf("espn:soccer:9001"), live.items.map { it.id })
        assertEquals(SportsFixtureStatus.Live, live.items.single().status)
        assertEquals(2, urls.size)
        assertTrue(urls.all { "/soccer/eng.1/scoreboard?dates=202611" in it })
        finished = true
        assertTrue(repository.today(prefs, today, force = true).items.isEmpty())
        assertEquals(SportsFixtureStatus.Finished, repository.today(prefs, today.minusDays(1)).items.single().status)
        assertTrue(ages.all { it == 60_000L })
    }

    @Test fun globalLiveCarryOverUsesCanonicalFollowAndMinuteFreshnessOnYesterdayToo() = runTest {
        val transport = mockk<SportsPublicTransport>()
        val globalRequests = Collections.synchronizedList(mutableListOf<Pair<String, Long>>())
        coEvery { transport.get(any(), any(), any()) } coAnswers {
            val url = firstArg<String>()
            if ("soccer/all/scoreboard" in url) {
                globalRequests += url to secondArg<Long>()
                SportsPublicResponse(feed(event("9002", "364", "Liverpool")), now)
            } else SportsPublicResponse(feed(), now)
        }
        val repository = SportsDataRepository(transport, { now }, { zone })
        val prefs = SportsPreferences(true, setOf(SportsKind.Soccer), followedEntities = listOf(liverpool))
        val live = repository.today(prefs, today)
        assertEquals(listOf("espn:soccer:9002"), live.items.map { it.id })
        assertNull(live.items.single().competition.competitionId)
        assertEquals(listOf("espn:soccer:9002"), repository.today(prefs, today.minusDays(1)).items.map { it.id })
        assertEquals(4, globalRequests.size)
        assertTrue(globalRequests.all { it.second == 60_000L })
        assertTrue(globalRequests.all { Regex("dates=[0-9]{8}&").containsMatchIn(it.first) })
    }

    @Test fun resolvedLegacyDirectoryKeepsEnglishLiverpoolCupButRejectsUruguayNamesake() = runTest {
        val transport = mockk<SportsPublicTransport>()
        coEvery { transport.get(any(), any(), any()) } coAnswers {
            val url = firstArg<String>()
            SportsPublicResponse(when {
                "/teams?" in url -> """{"sports":[{"leagues":[{"teams":[{"team":{"id":"364","displayName":"Liverpool"}}]}]}]}"""
                "soccer/all/scoreboard" in url -> feed(event("9003", "364", "Liverpool"), event("9004", "5492", "Liverpool"))
                else -> feed()
            }, now)
        }
        val repository = SportsDataRepository(transport, { now }, { zone })
        val prefs = SportsPreferences(true, setOf(SportsKind.Soccer), soccerTeamIds = setOf("liverpool"))
        // No inferred global identity before the supported league directory verifies it.
        assertTrue(repository.today(prefs, today).items.isEmpty())
        repository.teams(league)
        val result = repository.today(prefs, today)
        assertEquals(listOf("espn:soccer:9003"), result.items.map { it.id })
        assertNull(result.items.single().competition.competitionId)
        assertEquals(setOf("liverpool"), prefs.soccerTeamIds)
    }

    @Test fun terminalGlobalFixtureIsAbsentFromTodayButPreservedOnItsExactDate() = runTest {
        val transport = mockk<SportsPublicTransport>()
        coEvery { transport.get(any(), any(), any()) } coAnswers {
            SportsPublicResponse(if ("soccer/all/scoreboard" in firstArg<String>())
                feed(event("9005", "364", "Liverpool", finished = true)) else feed(), now)
        }
        val repository = SportsDataRepository(transport, { now }, { zone })
        val prefs = SportsPreferences(true, setOf(SportsKind.Soccer), followedEntities = listOf(liverpool))
        assertTrue(repository.today(prefs, today).items.isEmpty())
        assertEquals(listOf("espn:soccer:9005"), repository.today(prefs, today.minusDays(1)).items.map { it.id })
    }

    private fun feed(vararg events: String) = """{"events":[${events.joinToString(",")}]}"""
    private fun event(id: String, teamId: String, teamName: String, finished: Boolean = false): String = """
        {"id":"$id","uid":"s:600~l:999999~e:$id","name":"Opponent at $teamName","date":"2026-11-15T19:45Z",
         "competitions":[{"id":"$id","date":"2026-11-15T19:45Z",
          "status":{"type":{"state":"${if (finished) "post" else "in"}","completed":$finished}},
          "competitors":[{"homeAway":"home","team":{"id":"$teamId","displayName":"$teamName"},"score":"0"},
                         {"homeAway":"away","team":{"id":"448","displayName":"Opponent"},"score":"2"}]}]}
    """.trimIndent()
}
