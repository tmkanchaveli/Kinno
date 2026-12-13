package com.nuvio.tv.core.sports

import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class EspnSportsParserTest {
    private val soccer = competition(SportsKind.Soccer, "soccer/eng.1")
    private val f1 = competition(SportsKind.F1, "racing/f1")
    private val ufc = competition(SportsKind.UFC, "mma/ufc")

    @Test fun genuineLeagueBadgeOnlyEnrichesTheSuppliedIdentity() {
        val raw = """{"leagues":[{"id":"700","uid":"s:600~l:700","slug":"eng.1","name":"Untrusted rename","logos":[{"href":"https://a.espncdn.com/i/leaguelogos/soccer/500/23.png","width":500,"rel":["default"]}]}]}"""
        val enriched = parseEspnCompetition(raw, soccer)
        assertEquals("https://a.espncdn.com/i/leaguelogos/soccer/500/23.png", enriched.logoUrl)
        assertEquals(soccer, enriched.copy(logoUrl = soccer.logoUrl))
    }

    @Test fun leagueBadgeRejectsWrongSlugSportAndConflictingProviderIdentity() {
        fun league(slug: String, uid: String, id: String = "700") =
            """{"id":"$id","uid":"$uid","slug":"$slug","logos":[{"href":"https://example.org/logo.png"}]}"""
        for (row in listOf(league("esp.1", "s:600~l:700"), league("eng.1", "s:3301~l:700"), league("eng.1", "s:600~l:701"))) {
            assertSame(soccer, parseEspnCompetition("""{"leagues":[$row]}""", soccer))
        }
        val ambiguous = """{"leagues":[${league("eng.1", "s:600~l:700")},${league("eng.1", "s:600~l:701", "701")}]}"""
        assertSame(soccer, parseEspnCompetition(ambiguous, soccer))
        assertSame(soccer, parseEspnCompetition("{}", soccer))
    }

    @Test fun leagueBadgeKeepsHttpsCombinerAndRejectsCredentials() {
        val url = "https://a.espncdn.com/combiner/i?img=/i/teamlogos/leagues/500/f1.png"
        val raw = """{"leagues":[{"id":"2030","uid":"s:2000~l:2030","slug":"f1","logos":[{"href":"https://user:password@example.org/secret.png","width":500,"rel":["default"]},{"href":"$url","width":500}]}]}"""
        assertEquals(url, parseEspnCompetition(raw, f1).logoUrl)
    }

    @Test fun fixturesShareOneEnrichedCompetitionWithoutRemappingEveryItem() {
        val event = soccerEvent("pre", "STATUS_SCHEDULED", "0", "0").removePrefix("{\"events\":[").removeSuffix("]}")
        val raw = """{"leagues":[{"id":"700","uid":"s:600~l:700","slug":"eng.1","logos":[{"href":"https://example.org/badge.png"}]}],"events":[$event,${event.replace("event1", "event2")}]}"""
        val fixtures = parseEspnFixtures(raw, soccer)
        assertEquals(2, fixtures.size)
        assertEquals("https://example.org/badge.png", fixtures[0].competition.logoUrl)
        assertSame(fixtures[0].competition, fixtures[1].competition)
        assertNull(soccer.logoUrl)
    }

    @Test fun teamIdentitySurvivesCompetitionChangeAndResolvesExistingFavoriteWithoutGuessingCountry() {
        val raw = """{"sports":[{"leagues":[{"teams":[{"team":{"id":"364","displayName":"Liverpool","abbreviation":"LIV","logos":[{"href":"https://example.org/large.png","width":4096},{"href":"https://example.org/default.png","width":500,"rel":["default"]}]}}]}]}]}"""
        val premier = parseEspnTeams(raw, soccer).single()
        val europe = parseEspnTeams(raw, competition(SportsKind.Soccer, "soccer/uefa.champions")).single()
        assertEquals(SportsEntityKey("espn", SportsEntityKind.Team, "soccer:364"), premier.key)
        assertEquals(premier.key, europe.key)
        assertNotEquals(premier.competitionId, europe.competitionId)
        assertEquals("liverpool", premier.legacyId)
        assertEquals("https://example.org/default.png", premier.logoUrl)
        assertNull("Competition country does not establish club country", premier.countryCode)
    }

    @Test fun untrustedImageSchemesAndEmbeddedCredentialsAreNotUsed() {
        val raw = """{"sports":[{"leagues":[{"teams":[{"team":{"id":"1","displayName":"Club","logos":[{"href":"http://example.org/image.png"},{"href":"https://user:password@example.org/image.png"},{"href":"file:///image.png"}]}}]}]}]}"""
        assertNull(parseEspnTeams(raw, soccer).single().logoUrl)
    }

    @Test fun familiarClubNameOutsideSupportedCompetitionsDoesNotAcquireLegacyFavorite() {
        val raw = """{"sports":[{"leagues":[{"teams":[{"team":{"id":"uruguay-liverpool","displayName":"Liverpool"}}]}]}]}"""
        val otherClub = parseEspnTeams(raw, competition(SportsKind.Soccer, "soccer/uru.1")).single()
        assertEquals("Liverpool", otherClub.name)
        assertEquals("soccer:uruguay-liverpool", otherClub.key.id)
        assertEquals("soccer/uru.1", otherClub.competitionId)
        assertNull("A matching name in an unsupported league must not inherit the English club's favorite", otherClub.legacyId)
    }

    @Test fun upcomingScoreIsAbsentAndKnownKickoffIsUtc() {
        val fixture = parseEspnFixtures(soccerEvent("pre", "STATUS_SCHEDULED", "0", "0"), soccer).single()
        assertEquals(SportsFixtureStatus.Scheduled, fixture.status)
        assertEquals(Instant.parse("2026-11-22T16:30:00Z").toEpochMilli(), fixture.startMillis)
        assertTrue(fixture.timeConfirmed)
        assertEquals("2026-11-22", fixture.date)
        assertTrue(fixture.participants.all { it.score == null && it.winner == null })
        assertEquals(listOf(true, false), fixture.participants.map { it.home })
        assertEquals("Anfield", fixture.eventVenue)
        assertTrue(fixture.watchOptions.isEmpty())
    }

    @Test fun liveAndFinishedScoresRemainProviderValuesIncludingRealZero() {
        val live = parseEspnFixtures(soccerEvent("in", "STATUS_IN_PROGRESS", "2", "0"), soccer).single()
        assertEquals(SportsFixtureStatus.Live, live.status)
        assertEquals(listOf("2", "0"), live.participants.map { it.score })
        val final = parseEspnFixtures(soccerEvent("post", "STATUS_FULL_TIME", "2", "1"), soccer).single()
        assertEquals(SportsFixtureStatus.Finished, final.status)
        assertEquals(listOf("2", "1"), final.participants.map { it.score })
        assertEquals(true, final.participants.first().winner)
    }

    @Test fun minutePrecisionAndExplicitOffsetsRemainConfirmedInstants() {
        val raw = soccerEvent("pre", "STATUS_SCHEDULED", "0", "0")
        val minute = parseEspnFixtures(raw.replace("2026-11-22T16:30:00Z", "2026-11-22T16:30Z"), soccer).single()
        val offset = parseEspnFixtures(raw.replace("2026-11-22T16:30:00Z", "2026-11-22T18:30+02:00"), soccer).single()
        assertTrue(minute.timeConfirmed && offset.timeConfirmed)
        assertEquals(Instant.parse("2026-11-22T16:30:00Z").toEpochMilli(), minute.startMillis)
        assertEquals(minute.startMillis, offset.startMillis)
    }

    @Test fun nullAndMalformedScoresAreNotFabricated() {
        val raw = soccerEvent("in", "STATUS_IN_PROGRESS", "2", "1")
            .replace("\"score\":\"2\"", "\"score\":null")
            .replace("\"score\":\"1\"", "\"score\":\"unknown\"")
        assertTrue(parseEspnFixtures(raw, soccer).single().participants.all { it.score == null })
    }

    @Test fun structuredScheduleScoresAreParsedWithoutUsingMissingValues() {
        val raw = soccerEvent("post", "STATUS_FULL_TIME", "2", "1")
            .replace("\"score\":\"2\"", "\"score\":{\"value\":2.0,\"displayValue\":\"2\"}")
            .replace("\"score\":\"1\"", "\"score\":{\"value\":1.0}")
        assertEquals(listOf("2", "1"), parseEspnFixtures(raw, soccer).single().participants.map { it.score })
    }

    @Test fun explicitUnknownTimeKeepsDateButNeverTurnsMidnightIntoKickoff() {
        val raw = soccerEvent("pre", "STATUS_SCHEDULED", "0", "0")
            .replace("\"timeValid\":true", "\"timeValid\":false")
        val fixture = parseEspnFixtures(raw, soccer).single()
        assertNull(fixture.startMillis)
        assertFalse(fixture.timeConfirmed)
        assertEquals("2026-11-22", fixture.date)
        val dateOnly = parseEspnFixtures(raw.replace("2026-11-22T16:30:00Z", "2026-11-22"), soccer).single()
        assertNull(dateOnly.startMillis)
        assertEquals("2026-11-22", dateOnly.date)
    }

    @Test fun postponedAndCancelledOverrideGenericPreOrPostState() {
        assertEquals(SportsFixtureStatus.Postponed,
            parseEspnFixtures(soccerEvent("pre", "STATUS_POSTPONED", "0", "0"), soccer).single().status)
        val cancelled = parseEspnFixtures(soccerEvent("post", "STATUS_CANCELED", "0", "0"), soccer).single()
        assertEquals(SportsFixtureStatus.Cancelled, cancelled.status)
        assertTrue(cancelled.participants.all { it.score == null })
    }

    @Test fun f1UsesSeparateSessionTimesAndDoesNotInventRaceFromWeekendEnvelope() {
        val raw = """{"events":[{"id":"weekend","name":"Las Vegas Grand Prix","date":"2026-11-20T00:30:00Z","competitions":[
          {"id":"practice","date":"2026-11-20T00:30:00Z","type":{"text":"Practice 1"},"status":{"type":{"state":"post"}}},
          {"id":"race","date":"2026-11-22T04:00:00Z","type":{"text":"Race"},"status":{"type":{"state":"pre"}}},
          {"id":"unknown","type":{"text":"Qualifying"},"status":{"type":{"state":"pre"}}}
        ]}]}"""
        val fixtures = parseEspnFixtures(raw, f1)
        assertEquals(2, fixtures.size)
        assertEquals(listOf("Practice 1", "Race"), fixtures.map { it.kind })
        assertEquals(Instant.parse("2026-11-22T04:00:00Z").toEpochMilli(), fixtures[1].startMillis)
        assertEquals(SportsFixtureStatus.Finished, fixtures[0].status)
        assertEquals(SportsFixtureStatus.Scheduled, fixtures[1].status)
        assertNotEquals(fixtures[0].id, fixtures[1].id)
    }

    @Test fun ufcKeepsCardAndExplicitBoutSeparateWithoutFootballScores() {
        val raw = """{"events":[{"id":"card1","name":"UFC Card","date":"2026-11-14T22:00:00Z","status":{"type":{"state":"post"}},"competitions":[
          {"id":"bout1","date":"2026-11-15T02:00:00Z","type":{"text":"Fight"},"status":{"type":{"state":"post"}},"competitors":[
            {"athlete":{"id":"a","displayName":"Fighter A"},"score":"30","winner":true},
            {"athlete":{"id":"b","displayName":"Fighter B"},"score":"27","winner":false}]},
          {"id":"ambiguous","date":"2026-11-15T01:00:00Z","competitors":[]}
        ]}]}"""
        val fixtures = parseEspnFixtures(raw, ufc)
        assertEquals(2, fixtures.size)
        assertEquals("card", fixtures[0].kind)
        assertTrue(fixtures[0].participants.isEmpty())
        assertEquals("bout", fixtures[1].kind)
        assertEquals("Fighter A vs Fighter B", fixtures[1].title)
        assertEquals(2, fixtures[1].participants.size)
        assertTrue(fixtures[1].participants.all { it.score == null })
        assertEquals(true, fixtures[1].participants[0].winner)
    }

    @Test fun standingsReadNamedStatsRatherThanProviderArrayOrder() {
        val raw = """{"children":[{"standings":{"entries":[{"team":{"id":"364","displayName":"Liverpool"},"stats":[
          {"name":"wins","value":5.0},{"name":"rank","value":4.0},{"name":"gamesPlayed","value":10.0},
          {"name":"ties","value":3.0},{"name":"losses","value":2.0},{"name":"points","value":18.0},
          {"name":"pointsFor","value":14.0},{"name":"pointsAgainst","value":10.0}
        ]}]}}]}"""
        val row = parseEspnStandings(raw, soccer).single()
        assertEquals(4, row.rank)
        assertEquals(10, row.played)
        assertEquals(5, row.wins)
        assertEquals(3, row.draws)
        assertEquals(2, row.losses)
        assertEquals(18, row.points)
        assertEquals(14, row.goalsFor)
        assertEquals(10, row.goalsAgainst)
    }

    @Test fun emptyValidResponsesRemainEmptyButMalformedShapesFailSafely() {
        assertTrue(parseEspnFixtures("""{"events":[]}""", soccer).isEmpty())
        assertTrue(parseEspnTeams("""{"sports":[]}""", soccer).isEmpty())
        assertTrue(parseEspnStandings("""{"standings":{"entries":[]}}""", soccer).isEmpty())
        for (parse in listOf<(String) -> Any>(
            { parseEspnFixtures(it, soccer) }, { parseEspnTeams(it, soccer) }, { parseEspnStandings(it, soccer) },
        )) for (bad in listOf("private-token malformed", "{}", "[]")) {
            try { parse(bad); fail("Malformed data became an empty success") }
            catch (expected: IllegalArgumentException) { assertEquals("Sports data is unavailable", expected.message) }
        }
    }

    @Test fun badRecordsAreSkippedAndDuplicateFixturesKeepOneStableIdentity() {
        val event = soccerEvent("in", "STATUS_IN_PROGRESS", "2", "0").removePrefix("{\"events\":[").removeSuffix("]}")
        val raw = """{"events":[null,{"id":"bad","name":"Bad","competitions":"not-an-array"},$event,$event]}"""
        assertEquals(1, parseEspnFixtures(raw, soccer).size)
        assertEquals("espn:soccer:event1", parseEspnFixtures(raw, soccer).single().id)
    }

    private fun soccerEvent(state: String, status: String, homeScore: String, awayScore: String) =
        """{"events":[{"id":"event1","name":"Liverpool v Manchester United","date":"2026-11-22T16:30:00Z","competitions":[{"id":"event1","date":"2026-11-22T16:30:00Z","timeValid":true,"venue":{"fullName":"Anfield"},"status":{"type":{"state":"$state","name":"$status"}},"competitors":[{"team":{"id":"364","displayName":"Liverpool"},"homeAway":"home","score":"$homeScore","winner":true},{"team":{"id":"360","displayName":"Manchester United"},"homeAway":"away","score":"$awayScore","winner":false}]}]}]}"""

    private fun competition(sport: SportsKind, path: String) = SportsEntity(
        SportsEntityKey("espn", SportsEntityKind.Competition, path), path, sport,
        countryCode = "GB", countryName = "England", competitionId = path,
    )
}
