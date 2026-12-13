package com.nuvio.tv.core.sync

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.google.gson.Gson
import com.nuvio.tv.TestPreferencesStore
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.core.profile.ProtectedProfilePreferences
import com.nuvio.tv.domain.model.ServerConfiguration
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.WatchedItem
import com.nuvio.tv.domain.model.WatchedMutationKey
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchStateMutationStoreTest {
    @Test
    fun `old optimized queues retain mutations across a new write and individual acknowledgements`() = runTest {
        val harness = harness()
        val first = progress("first", 100L)
        val show = watched("show", 200L)
        val key = WatchedMutationKey("show", 1, 2)
        val gson = Gson()
        val raw = harness.factory.get(1, "watch_state_pending_mutations")
        raw.edit {
            it[stringSetPreferencesKey("progress_upserts")] = setOf("""{"a":"first","b":${gson.toJson(first)}}""")
            it[stringSetPreferencesKey("watched_upserts")] = setOf("""{"a":${gson.toJson(key)},"b":${gson.toJson(show)}}""")
        }

        val second = progress("second", 300L)
        val otherShow = watched("other", 400L)
        harness.store.queueProgressUpserts(mapOf("second" to second), 1)
        harness.store.queueWatchedUpserts(listOf(otherShow), 1)
        val reopened = WatchStateMutationStore(harness.factory)
        assertEquals(mapOf("first" to first, "second" to second), reopened.pendingProgressUpserts(1))
        assertEquals(setOf(show, otherShow), reopened.pendingWatchedUpserts(1).values.toSet())
        val stored = reopened.snapshot(1)
        assertTrue(stored.progressUpserts.all { Json.parseToJsonElement(it).jsonObject.keys == setOf("key", "progress") })
        assertTrue(stored.watchedUpserts.all { Json.parseToJsonElement(it).jsonObject.keys == setOf("key", "item") })

        reopened.acknowledgeProgressUpserts(mapOf("first" to first), 1)
        reopened.acknowledgeWatchedUpserts(listOf(show), 1)
        assertEquals(mapOf("second" to second), reopened.pendingProgressUpserts(1))
        assertEquals(listOf(otherShow), reopened.pendingWatchedUpserts(1).values.toList())
    }

    @Test
    fun `progress mutations stay isolated by profile`() = runTest {
        val harness = harness()
        val first = progress("first", 100L)
        val second = progress("second", 200L)

        harness.store.queueProgressUpserts(mapOf("first" to first), 1)
        harness.store.queueProgressUpserts(mapOf("second" to second), 2)

        assertEquals(mapOf("first" to first), harness.store.pendingProgressUpserts(1))
        assertEquals(mapOf("second" to second), harness.store.pendingProgressUpserts(2))
    }

    @Test
    fun `stale progress acknowledgement cannot clear a newer write`() = runTest {
        val harness = harness()
        val older = progress("item", 100L)
        val newer = progress("item", 200L)

        harness.store.queueProgressUpserts(mapOf("item" to older), 1)
        harness.store.queueProgressUpserts(mapOf("item" to newer), 1)
        harness.store.acknowledgeProgressUpserts(mapOf("item" to older), 1)

        assertEquals(mapOf("item" to newer), harness.store.pendingProgressUpserts(1))
    }

    @Test
    fun `progress delete and upsert supersede each other`() = runTest {
        val harness = harness()
        val item = progress("item", 100L)

        harness.store.queueProgressUpserts(mapOf("item" to item), 1)
        harness.store.queueProgressDeletes(listOf("item"), 1)

        assertTrue(harness.store.pendingProgressUpserts(1).isEmpty())
        assertEquals(setOf("item"), harness.store.pendingProgressDeletes(1))

        harness.store.queueProgressUpserts(mapOf("item" to item), 1)

        assertEquals(mapOf("item" to item), harness.store.pendingProgressUpserts(1))
        assertTrue(harness.store.pendingProgressDeletes(1).isEmpty())
    }

    @Test
    fun `stale watched acknowledgement cannot clear a newer write`() = runTest {
        val harness = harness()
        val older = watched("show", watchedAt = 100L)
        val newer = watched("show", watchedAt = 200L)

        harness.store.queueWatchedUpserts(listOf(older), 1)
        harness.store.queueWatchedUpserts(listOf(newer), 1)
        harness.store.acknowledgeWatchedUpserts(listOf(older), 1)

        assertEquals(listOf(newer), harness.store.pendingWatchedUpserts(1).values.toList())
    }

    @Test
    fun `watched delete and upsert supersede each other`() = runTest {
        val harness = harness()
        val item = watched("show", watchedAt = 100L)
        val key = WatchedMutationKey("show", 1, 2)

        harness.store.queueWatchedUpserts(listOf(item), 1)
        harness.store.queueWatchedDeletes(listOf(key), 1)

        assertTrue(harness.store.pendingWatchedUpserts(1).isEmpty())
        assertEquals(setOf(key), harness.store.pendingWatchedDeletes(1))

        harness.store.queueWatchedUpserts(listOf(item), 1)

        assertEquals(item, harness.store.pendingWatchedUpserts(1)[key])
        assertTrue(harness.store.pendingWatchedDeletes(1).isEmpty())
    }

    @Test
    fun `pending mutations survive store recreation and clear only after acknowledgement`() = runTest {
        val harness = harness()
        val item = progress("item", 100L)
        val watched = watched("show", watchedAt = 100L)
        harness.store.queueProgressUpserts(mapOf("item" to item), 1)
        harness.store.queueWatchedUpserts(listOf(watched), 1)

        val recreated = WatchStateMutationStore(harness.factory)

        assertTrue(recreated.hasPendingProgressMutations(1))
        assertTrue(recreated.hasPendingWatchedMutations(1))
        recreated.acknowledgeProgressUpserts(mapOf("item" to item), 1)
        recreated.acknowledgeWatchedUpserts(listOf(watched), 1)
        assertFalse(recreated.hasPendingProgressMutations(1))
        assertFalse(recreated.hasPendingWatchedMutations(1))
    }

    private fun harness(): Harness {
        val stores = mutableMapOf<Int, TestPreferencesStore>()
        val factory = mockk<ProfileDataStoreFactory>()
        every { factory.get(any(), any()) } answers {
            stores.getOrPut(firstArg()) { TestPreferencesStore() }
        }
        return Harness(WatchStateMutationStore(factory), factory)
    }

    @Test fun logoutArchiveWaitsForMatchingBackendAccountAndRemoteRow() = runTest {
        val old = harness().store
        old.queueProgressDeletes(listOf("film"), 2)
        old.queueWatchedUpserts(listOf(watched("show", 1)), 3)
        old.queueProgressDeletes(listOf("unconfirmed"), 4)
        val saved = mutableMapOf<Pair<String, Int>, String>()
        val persistence: (String) -> ProtectedProfilePreferences = { namespace ->
            mockk<ProtectedProfilePreferences>().also { prefs ->
                every { prefs.read(any(), false) } answers { saved[namespace to firstArg<Int>()] }
                every { prefs.write(any(), any()) } answers {
                    val key = namespace to firstArg<Int>()
                    val value = secondArg<String?>()
                    if (value == null) saved.remove(key) else saved[key] = value
                    Unit
                }
            }
        }
        fun server(url: String) = mockk<ServerConfiguration>().also { every { it.backendUrl } returns url }
        val first = server("https://first.example")
        val owner = watchRecoveryNamespace(first.backendUrl, "account-a")
        val oldRecovery = WatchQueueRecovery(old, first, persistence)
        oldRecovery.preserve(owner, mapOf(2 to "row-a", 3 to "original-row"))
        oldRecovery.preserve(owner, mapOf(2 to "row-a", 3 to "original-row"))
        val fresh = harness().store
        val recovery = WatchQueueRecovery(fresh, first, persistence)
        WatchQueueRecovery(fresh, server("https://other.example"), persistence).restore("account-a", mapOf(2 to "row-a"))
        recovery.restore("account-b", mapOf(2 to "row-a"))
        assertFalse(fresh.hasPendingProgressMutations(2))
        recovery.restore("account-a", mapOf(2 to "row-a", 3 to "replacement-row", 4 to "new-row"))
        assertEquals(setOf("film"), fresh.pendingProgressDeletes(2))
        assertFalse(fresh.hasPendingWatchedMutations(3))
        assertFalse(fresh.hasPendingProgressMutations(4))
        fun quarantined(slot: Int) = Json.decodeFromString<List<UnresolvedWatchQueue>>(saved.getValue("$owner.unresolved" to slot))
        assertEquals("original-row", quarantined(3).single().priorRowId)
        assertEquals(setOf("unconfirmed"), quarantined(4).single().queue.progressDeletes)
        assertEquals(2, saved.size)

        // Legacy installs have a profile owner but no durable backend binding. Even matching row IDs cannot claim it.
        oldRecovery.preserve(oldRecovery.legacyNamespace("account-a"), emptyMap())
        recovery.restore("account-a", mapOf(2 to "row-a", 3 to "original-row", 4 to "new-row"))
        assertTrue(saved.containsKey(oldRecovery.legacyNamespace("account-a") + ".unresolved" to 2))
        assertFalse(fresh.hasPendingWatchedMutations(3))
    }

    @Test fun restorePrefersNewerLocalActionsAndCannotReplayAnAcknowledgedBackupAfterRestart() = runTest {
        val old = harness().store
        old.queueProgressUpserts(mapOf("film" to progress("film", 10L)), 2)
        old.queueWatchedDeletes(listOf(WatchedMutationKey("show", 1, 2)), 2)
        old.queueProgressDeletes(listOf("removed"), 2)
        val archive = WatchQueueArchive("archive", "row", old.snapshot(2))
        val fresh = harness()
        val item = watched("show", 500L)
        fresh.store.queueProgressDeletes(listOf("film"), 2)
        fresh.store.queueWatchedUpserts(listOf(item), 2)
        fresh.store.restore(2, archive)
        assertTrue(fresh.store.pendingProgressUpserts(2).isEmpty())
        assertEquals(setOf("removed", "film"), fresh.store.pendingProgressDeletes(2))
        assertTrue(fresh.store.pendingWatchedDeletes(2).isEmpty())
        assertEquals(listOf(item), fresh.store.pendingWatchedUpserts(2).values.toList())
        fresh.store.acknowledgeProgressDeletes(listOf("removed"), 2)
        WatchStateMutationStore(fresh.factory).restore(2, archive)
        assertEquals(setOf("film"), fresh.store.pendingProgressDeletes(2))
    }

    private fun progress(contentId: String, lastWatched: Long) = WatchProgress(
        contentId = contentId,
        contentType = "movie",
        name = contentId,
        poster = null,
        backdrop = null,
        logo = null,
        videoId = contentId,
        season = null,
        episode = null,
        episodeTitle = null,
        position = 1_000L,
        duration = 10_000L,
        lastWatched = lastWatched
    )

    private fun watched(contentId: String, watchedAt: Long) = WatchedItem(
        contentId = contentId,
        contentType = "series",
        title = contentId,
        season = 1,
        episode = 2,
        watchedAt = watchedAt
    )

    private data class Harness(
        val store: WatchStateMutationStore,
        val factory: ProfileDataStoreFactory
    )
}
