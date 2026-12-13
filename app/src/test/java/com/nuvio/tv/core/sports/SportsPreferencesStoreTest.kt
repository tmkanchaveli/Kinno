package com.nuvio.tv.core.sports

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SportsPreferencesStoreTest {
    @Test fun explicitSaveIsProfileLocalAndPersistsWithoutSelectingDefaults() = runBlocking {
        val files = mutableMapOf<Int, MemoryPreferences>()
        val store = SportsPreferencesStore({ files.getOrPut(it) { MemoryPreferences() } })
        assertEquals(SportsPreferences(), store.observe(1).first())
        assertEquals(SportsPreferences(), store.observe(2).first())
        store.save(1, SportsPreferences(sports = setOf(SportsKind.Soccer, SportsKind.F1), soccerTeamIds = setOf("liverpool")))
        store.save(2, SportsPreferences(sports = setOf(SportsKind.UFC)))
        val reopened = SportsPreferencesStore({ files.getValue(it) })
        assertEquals(SportsPreferences(true, setOf(SportsKind.Soccer, SportsKind.F1), soccerTeamIds = setOf("liverpool")), reopened.observe(1).first())
        assertEquals(SportsPreferences(true, setOf(SportsKind.UFC)), reopened.observe(2).first())
        assertEquals(setOf(1, 2), files.keys)
    }

    @Test fun emptySelectionAndDeletedProfileCannotBeSaved() = runBlocking {
        val memory = MemoryPreferences()
        val store = SportsPreferencesStore({ memory })
        try { store.save(1, SportsPreferences()); fail("Empty selection saved") } catch (_: IllegalArgumentException) { }
        try {
            store.save(1, SportsPreferences(sports = setOf(SportsKind.Soccer), soccerTeamIds = setOf("removed-club")))
            fail("Unknown favorites broadened to all soccer")
        } catch (_: IllegalArgumentException) { }
        val deleted = SportsPreferencesStore({ memory }, { true })
        try { deleted.save(2, SportsPreferences(sports = setOf(SportsKind.F1))); fail("Deleted profile saved") } catch (_: IllegalStateException) { }
        assertEquals(emptyPreferences(), memory.data.value)
    }

    @Test fun invalidOrObsoleteStoredPreferencesReopenSetupInsteadOfFollowingEverything() {
        assertEquals(SportsPreferences(), decodeSportsPreferences("not json"))
        assertEquals(SportsPreferences(), decodeSportsPreferences("x".repeat(32_769)))
        assertEquals(SportsPreferences(), decodeSportsPreferences("""{"completed":true,"sports":["Cricket"]}"""))
        val stale = decodeSportsPreferences("""{"completed":true,"sports":["Soccer"],"soccerTeamIds":["removed-club"]}""")
        assertFalse(stale.completed)
        assertTrue(stale.soccerTeamIds.isEmpty())
        assertEquals(setOf(SportsKind.Soccer), stale.sports)
    }

    private class MemoryPreferences : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
            return transform(data.value).also { data.value = it }
        }
    }
}
