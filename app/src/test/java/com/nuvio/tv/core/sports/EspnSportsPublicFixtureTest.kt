package com.nuvio.tv.core.sports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Recorded public ESPN responses exercise the real payload shape without network-dependent tests. */
class EspnSportsPublicFixtureTest {
    private val premierLeague = SportsEntity(
        key = SportsEntityKey("espn", SportsEntityKind.Competition, "soccer/eng.1"),
        name = "Premier League",
        competitionId = "soccer/eng.1",
        legacyId = "premier-league",
    )

    @Test fun actualPremierLeagueTeamsResolveExistingLiverpoolFavoriteAndDefaultBadge() {
        val teams = parseEspnTeams(fixture("espn-eng1-teams-20261116.json"), premierLeague)
        assertEquals(20, teams.size)
        assertEquals(teams.size, teams.map { it.key }.toSet().size)
        val liverpool = teams.single { it.key == SportsEntityKey("espn", SportsEntityKind.Team, "soccer:364") }
        assertEquals("Liverpool", liverpool.name)
        assertEquals("liverpool", liverpool.legacyId)
        assertEquals("soccer/eng.1", liverpool.competitionId)
        assertEquals("https://a.espncdn.com/i/teamlogos/soccer/500/364.png", liverpool.logoUrl)
        assertTrue("Liverpool" in liverpool.aliases)
        assertTrue("LIV" in liverpool.aliases)
    }

    @Test fun actualEmptyDayIsSuccessfulAndStillEnrichesGenuineLeagueBadge() {
        val raw = fixture("espn-eng1-scoreboard-20261116.json")
        val competition = parseEspnCompetition(raw, premierLeague)
        assertEquals("https://a.espncdn.com/i/leaguelogos/soccer/500/23.png", competition.logoUrl)
        assertEquals(premierLeague, competition.copy(logoUrl = null))
        assertTrue("A valid no-match day must not become an unavailable or invented fixture", parseEspnFixtures(raw, premierLeague).isEmpty())
    }

    private fun fixture(name: String): String = requireNotNull(javaClass.getResourceAsStream("/sports/$name")) {
        "Missing recorded sports fixture: $name"
    }.bufferedReader(Charsets.UTF_8).use { it.readText() }
}
