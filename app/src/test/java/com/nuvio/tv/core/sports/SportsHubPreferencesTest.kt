package com.nuvio.tv.core.sports

import com.nuvio.tv.core.livetv.LiveTvChannel
import com.nuvio.tv.core.livetv.LiveTvProgram
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SportsHubPreferencesTest {
    private val now = 1_800_000_000_000L
    private val soccer = setOf(SportsKind.Soccer)
    private val liverpool = team("364", "Liverpool", legacyId = "liverpool")
    private val arsenal = team("359", "Arsenal", legacyId = "arsenal")
    private val newClub = team("fixture-new", "Northbridge Athletic", aliases = setOf("Northbridge AFC"))

    @Test fun resolvedLegacyFavoriteCanBeUnfollowedWithoutChangingOtherSelections() {
        val original = SportsPreferences(true, soccer, setOf("premier-league"), setOf("liverpool", "arsenal"), listOf(newClub))
        assertTrue(original.follows(liverpool))

        val changed = original.toggled(liverpool).normalized()

        assertFalse(changed.follows(liverpool))
        assertTrue(changed.follows(arsenal))
        assertEquals(setOf("premier-league"), changed.soccerLeagueIds)
        assertEquals(listOf(newClub), changed.followedEntities)
        assertTrue(changed.completed)
    }

    @Test fun unfollowRemovesDuplicateLegacyAndProviderRepresentationsOfOnlyThatEntity() {
        val migrated = liverpool.copy(key = liverpool.key.copy(provider = "other"))
        val original = SportsPreferences(true, soccer, soccerTeamIds = setOf("liverpool", "arsenal"),
            followedEntities = listOf(liverpool, migrated, newClub))

        val changed = original.toggled(liverpool)

        assertEquals(setOf("arsenal"), changed.soccerTeamIds)
        assertEquals(listOf(newClub), changed.followedEntities)
        assertFalse(changed.follows(migrated))
        assertTrue(changed.follows(arsenal))
    }

    @Test fun followingNewProviderEntityPreservesLegacySetsAndAddsOnlyItsSport() {
        val formulaOne = checkNotNull(SportsHubCatalog.competition("racing/f1"))
        val original = SportsPreferences(true, soccer, setOf("premier-league"), setOf("liverpool"), listOf(newClub))

        val changed = original.toggled(formulaOne).normalized()

        assertEquals(soccer + SportsKind.F1, changed.sports)
        assertEquals(original.soccerLeagueIds, changed.soccerLeagueIds)
        assertEquals(original.soccerTeamIds, changed.soccerTeamIds)
        assertEquals(listOf(newClub, formulaOne), changed.followedEntities)
        assertEquals(original.followedEntities, changed.toggled(formulaOne).followedEntities)
    }

    @Test fun providerNamespaceAndEntityKindPreventUnrelatedIdCollisions() {
        val otherProvider = newClub.copy(key = newClub.key.copy(provider = "another"))
        val competition = newClub.copy(key = newClub.key.copy(kind = SportsEntityKind.Competition), name = "Northern Cup")
        val original = SportsPreferences(true, soccer, followedEntities = listOf(newClub, otherProvider, competition))

        val changed = original.toggled(newClub).normalized()

        assertEquals(listOf(otherProvider, competition), changed.followedEntities)
        assertFalse(changed.follows(newClub))
        assertTrue(changed.follows(otherProvider))
        assertTrue(changed.follows(competition))
    }

    @Test fun countriesAreSearchGroupsAndNeverBecomeFollowedSportsPreferences() {
        val original = SportsPreferences(true, soccer, soccerTeamIds = setOf("liverpool"))
        val country = SportsHubCatalog.countries.first()
        assertEquals(original, original.toggled(country))
        assertFalse(original.follows(country))
    }

    @Test fun namespacedTeamRestrictsGuideEventsAndChannelCandidatesInsteadOfBroadeningToSoccer() {
        val interests = SportsPreferences(true, soccer, followedEntities = listOf(newClub)).normalized()
        val channel = channel("guide", "Entertainment")
        val included = program("Football: Northbridge AFC vs Liverpool")
        val unrelated = program("Premier League: Arsenal vs Chelsea")
        val generic = program("Football: Live match")
        val teamChannel = channel("club", "Northbridge Athletic TV")
        val leagueChannel = channel("league", "Sky Sports Premier League")
        val genericChannel = channel("generic", "Sky Sports Football")

        val result = matchSportsGuide(listOf(channel, teamChannel, leagueChannel, genericChannel),
            mapOf(channel.id to listOf(included, unrelated, generic)), interests, now)

        assertEquals(listOf(included), result.events.map { it.program })
        assertEquals(listOf("club"), result.candidates.map { it.channel.id })
        assertTrue(newClub.key.storageKey in result.events.single().matchedTeamIds)
    }

    @Test fun namespacedCompetitionAndLegacyTeamUseUnionWithoutUnrelatedLeagueMatches() {
        val newLeague = SportsEntity(SportsEntityKey("espn", SportsEntityKind.Competition, "soccer/fixture-cup"),
            "Northern Cup", aliases = setOf("Northern Football Cup"))
        val preferences = SportsPreferences(true, soccer, soccerTeamIds = setOf("liverpool"), followedEntities = listOf(newLeague))
        val channel = channel("guide", "Entertainment")
        val leagueMatch = program("Northern Football Cup: Eastbridge vs Westbridge")
        val teamMatch = program("UEFA Champions League: Liverpool vs Paris Saint-Germain")
        val unrelated = program("Premier League: Arsenal vs Chelsea")

        val result = matchSportsGuide(listOf(channel), mapOf(channel.id to listOf(leagueMatch, teamMatch, unrelated)), preferences, now)

        assertEquals(setOf(leagueMatch, teamMatch), result.events.map { it.program }.toSet())
        assertTrue(result.events.any { newLeague.key.storageKey in it.matchedLeagueIds })
    }

    @Test fun newTeamFullPhraseDoesNotMatchDifferentClubWithSharedSuffix() {
        val preferences = SportsPreferences(true, soccer, followedEntities = listOf(newClub))
        val channel = channel("guide", "Entertainment")
        val other = program("Football: Southbridge Athletic vs Liverpool")
        val substring = program("Football: Northbridge Athleticville vs Liverpool")
        assertTrue(matchSportsGuide(listOf(channel), mapOf(channel.id to listOf(other, substring)), preferences, now).events.isEmpty())
    }

    @Test fun genericProviderAliasesNeverBroadenAClubFavorite() {
        val club = newClub.copy(aliases = setOf("Athletic", "FC", "Club", "Northbridge AFC"))
        val preferences = SportsPreferences(true, soccer, followedEntities = listOf(club))
        val channel = channel("guide", "Entertainment")
        val unrelated = program("Football: Other Athletic vs Another Club")
        assertTrue(matchSportsGuide(listOf(channel), mapOf(channel.id to listOf(unrelated)), preferences, now).events.isEmpty())
    }

    private fun team(id: String, name: String, legacyId: String? = null, aliases: Set<String> = emptySet()) =
        SportsEntity(SportsEntityKey("espn", SportsEntityKind.Team, id), name, legacyId = legacyId, aliases = aliases)

    private fun channel(id: String, name: String) = LiveTvChannel(id, name, "https://fixture.invalid/$id")
    private fun program(title: String) = LiveTvProgram(title, now, now + 3_600_000L)
}
