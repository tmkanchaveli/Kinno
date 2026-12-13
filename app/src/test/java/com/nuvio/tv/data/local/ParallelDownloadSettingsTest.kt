package com.nuvio.tv.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import com.nuvio.tv.core.profile.ProfileManager
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParallelDownloadSettingsTest {
    @Test fun existingProfilesKeepTheirEffectiveParallelMode() {
        for (network in listOf(false, true)) {
            for (connections in listOf(false, true)) {
                val settings = PlayerSettings(parallelNetworkEnabled = network, useParallelConnections = connections)
                assertEquals(network && connections, settings.parallelDownloadsEnabled)
            }
        }
    }

    @Test fun switchingUpdatesBothLegacyKeysAndMemoryBudgetInOneWrite() = runTest {
        val migrationFinished = CompletableDeferred<Unit>()
        val prefs = object : DataStore<Preferences> {
            override val data = MutableStateFlow(emptyPreferences())
            var writes = 0
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
                val next = transform(data.value)
                data.value = next
                writes++
                migrationFinished.complete(Unit)
                return next
            }
        }
        val store = PlayerSettingsDataStore(
            mockk<ProfileDataStoreFactory> { every { get(1, "player_settings") } returns prefs },
            mockk<ProfileManager> { every { activeProfileId } returns MutableStateFlow(1) },
            mockk(relaxed = true)
        )
        val network = booleanPreferencesKey("parallel_network_enabled")
        val connections = booleanPreferencesKey("use_parallel_connections")
        val chunk = intPreferencesKey("parallel_chunk_size_kb")
        // PlayerSettingsDataStore migrates the active profile on its IO scope at startup.
        migrationFinished.await()
        val initialWrites = prefs.writes
        store.updateMemorySettings(useParallelConnections = true, parallelChunkSizeKb = 4096)
        assertEquals(initialWrites + 1, prefs.writes)
        assertTrue(prefs.data.value[network] == true && prefs.data.value[connections] == true)
        assertEquals(4096, prefs.data.value[chunk])
        store.updateMemorySettings(useParallelConnections = false)
        assertEquals(initialWrites + 2, prefs.writes)
        assertFalse(prefs.data.value[network] ?: true)
        assertFalse(prefs.data.value[connections] ?: true)
        assertEquals(4096, prefs.data.value[chunk])
    }
}
