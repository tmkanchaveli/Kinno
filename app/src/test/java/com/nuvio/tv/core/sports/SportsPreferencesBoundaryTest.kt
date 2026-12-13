package com.nuvio.tv.core.sports

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class SportsPreferencesBoundaryTest {
    @Test fun providerFavoritesBeyondOldLimitSurviveReopenAlongsideLegacyFavorites() = runBlocking {
        val memory = MemoryPreferences()
        val store = SportsPreferencesStore({ memory })
        val favorites = (1..128).map { team(it).copy(
            logoUrl = "https://a.espncdn.com/" + "a".repeat(200) + "/$it.png",
            aliases = setOf("Team number $it", "Longer alternate supported team name number $it"),
        ) }
        val prefs = SportsPreferences(sports = setOf(SportsKind.Soccer), soccerTeamIds = setOf("liverpool"),
            soccerLeagueIds = setOf("premier-league"), followedEntities = favorites)
        assertTrue(Json.encodeToString(prefs).length > 32_768)
        store.save(1, prefs)
        val reopened = SportsPreferencesStore({ memory }).observe(1).first()
        assertEquals(favorites, reopened.followedEntities)
        assertEquals(setOf("liverpool"), reopened.soccerTeamIds)
        assertEquals(setOf("premier-league"), reopened.soccerLeagueIds)
        assertTrue(reopened.completed)
    }

    @Test fun oversizedEncodedSaveCannotReplaceExistingProfilePreferences() = runBlocking {
        val memory = MemoryPreferences()
        val store = SportsPreferencesStore({ memory })
        store.save(1, SportsPreferences(sports = setOf(SportsKind.Soccer), soccerTeamIds = setOf("liverpool")))
        val before = memory.data.value
        val large = SportsPreferences(sports = setOf(SportsKind.Soccer), followedEntities = (1..128).map { id ->
            team(id).copy(aliases = (1..16).map { n -> "$n:" + "a".repeat(155) }.toSet())
        })
        assertTrue(Json.encodeToString(large).toByteArray().size > MAX_SPORTS_PREFERENCES_BYTES)
        try { store.save(1, large); fail("Oversized data was saved") } catch (_: IllegalArgumentException) { }
        assertEquals(before, memory.data.value)
        assertEquals(setOf("liverpool"), store.observe(1).first().soccerTeamIds)
    }

    @Test fun payloadByteLimitAlsoAppliesToMultibyteNames() {
        val valid = SportsPreferences(true, setOf(SportsKind.Soccer), followedEntities = listOf(team(1)))
        val raw = Json.encodeToString(valid).dropLast(1) + ",\"ignored\":\"" + "界".repeat(90_000) + "\"}"
        assertTrue(raw.length < MAX_SPORTS_PREFERENCES_BYTES)
        assertTrue(raw.toByteArray(Charsets.UTF_8).size > MAX_SPORTS_PREFERENCES_BYTES)
        assertEquals(SportsPreferences(), decodeSportsPreferences(raw))
    }

    @Test fun addingBeyondFavoriteCapacityDoesNotSilentlyDropTheRequestedFavorite() = runBlocking {
        val memory = MemoryPreferences()
        val store = SportsPreferencesStore({ memory })
        val full = SportsPreferences(sports = setOf(SportsKind.Soccer), followedEntities = (1..128).map(::team))
        store.save(1, full)
        val before = memory.data.value
        try { store.save(1, full.copy(followedEntities = full.followedEntities + team(129))); fail("Excess favorite was silently dropped") }
        catch (_: IllegalArgumentException) { }
        assertEquals(before, memory.data.value)
        assertEquals(128, store.observe(1).first().followedEntities.size)
    }

    @Test fun invalidNewFavoriteMustNotSilentlyBroadenAnExistingSoccerSelection() {
        val invalid = team(1).copy(logoUrl = "x".repeat(2_049))
        val normalized = SportsPreferences(true, setOf(SportsKind.Soccer), followedEntities = listOf(invalid)).normalized()
        assertFalse(normalized.completed)
        assertTrue(normalized.followedEntities.isEmpty())
        assertEquals(setOf(SportsKind.Soccer), normalized.sports)
    }

    @Test fun remainingValidLegacyIntentAndUnknownNamespacedIdentityArePreserved() {
        val future = team(2).copy(key = SportsEntityKey("future-provider", SportsEntityKind.Team, "stable-remote-identity"))
        val invalid = team(1).copy(countryName = "x".repeat(161))
        val prefs = SportsPreferences(true, setOf(SportsKind.Soccer), soccerTeamIds = setOf("liverpool"),
            followedEntities = listOf(invalid, future)).normalized()
        assertTrue(prefs.completed)
        assertEquals(listOf(future), prefs.followedEntities)
        assertEquals(setOf("liverpool"), prefs.soccerTeamIds)
    }

    @Test fun optionalProviderStringsAreBoundedAndAllLostNonSoccerFollowsReopenSetup() {
        val broken = SportsEntity(SportsEntityKey("espn", SportsEntityKind.Competition, "racing/f1"), "Formula 1", SportsKind.F1,
            competitionId = "x".repeat(129))
        val prefs = SportsPreferences(true, setOf(SportsKind.F1), followedEntities = listOf(broken)).normalized()
        assertFalse(prefs.completed)
        assertTrue(prefs.followedEntities.isEmpty())
    }

    private fun team(id: Int) = SportsEntity(SportsEntityKey("espn", SportsEntityKind.Team, "soccer:$id"), "Team $id",
        competitionId = "soccer/eng.1", countryCode = "GB-ENG", countryName = "England")

    private class MemoryPreferences : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            transform(data.value).also { data.value = it }
    }
}
