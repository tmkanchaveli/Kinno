package com.nuvio.tv.core.livetv

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class LiveTvStoreSnapshotTest {
    private val source = LiveTvSource("one", "Fixture", LiveTvSourceType.M3U_URL, "https://example.test/list?token=synthetic")
    private val settings = LiveTvSettings(sources = listOf(source))
    private val signature = liveTvSnapshotSignature(settings.sources, settings.epgSources)
    private val snapshot = LiveTvSnapshot(signature, 1000L, emptyList(), emptyMap())

    private class Preferences : LiveTvSettingsPersistence {
        val values = mutableMapOf<Int, String>()
        override fun read(profileId: Int) = values[profileId]
        override fun write(profileId: Int, value: String?) { if (value == null) values.remove(profileId) else values[profileId] = value }
        override fun clear() = values.clear()
    }
    private class Cache : LiveTvSnapshotCache {
        var onRead: () -> Unit = {}
        var onPrepare: () -> Unit = {}
        var result: LiveTvSnapshot? = null
        var commits = 0
        var discards = 0
        val removed = mutableListOf<Int>()
        var clears = 0
        override fun read(profileId: Int, signature: String, nowMillis: Long): LiveTvSnapshot? { onRead(); return result }
        override fun prepareWrite(profileId: Int, snapshot: LiveTvSnapshot): PreparedLiveTvSnapshot {
            onPrepare()
            return object : PreparedLiveTvSnapshot {
                override fun commit(): Boolean { commits++; return true }
                override fun discard() { discards++ }
            }
        }
        override fun removeProfile(profileId: Int) { removed += profileId }
        override fun clear() { clears++ }
    }
    private fun store(cache: Cache, preferences: Preferences = Preferences()): LiveTvStore {
        preferences.values[1] = Json.encodeToString(settings)
        return LiveTvStore(preferences, cache)
    }

    @Test fun `profile deletion during encoding discards pending snapshot and credentials`() {
        val cache = Cache()
        val preferences = Preferences()
        val store = store(cache, preferences)
        cache.onPrepare = { store.removeProfile(1) }
        store.writeSnapshot(1, snapshot, 0) { true }
        assertEquals(0, cache.commits)
        assertEquals(1, cache.discards)
        assertEquals(listOf(1), cache.removed)
        assertTrue(preferences.values.isEmpty())
        assertEquals(1L, store.resetVersion.value)
    }

    @Test fun `source credential change during encoding cannot commit prior account data`() {
        val cache = Cache()
        val store = store(cache)
        cache.onPrepare = { store.write(1, settings.copy(sources = listOf(source.copy(url = "https://example.test/new-account"))), 0) }
        store.writeSnapshot(1, snapshot, 0) { true }
        assertEquals(0, cache.commits)
        assertEquals(1, cache.discards)
        assertEquals(listOf(1), cache.removed)
    }

    @Test fun `superseded refresh is rejected at final atomic commit`() {
        val cache = Cache()
        val store = store(cache)
        var current = true
        cache.onPrepare = { current = false }
        store.writeSnapshot(1, snapshot, 0) { current }
        assertEquals(0, cache.commits)
        assertEquals(1, cache.discards)
    }

    @Test fun `reset during disk read prevents publication`() {
        val cache = Cache().apply { result = snapshot }
        val store = store(cache)
        cache.onRead = { store.clearAllProfiles() }
        assertNull(store.readSnapshot(1, signature, 0, 1000))
        assertEquals(1, cache.clears)
    }

    @Test fun `profile and configuration must match before cache access`() {
        val cache = Cache().apply { result = snapshot; onRead = { error("Must not read unrelated snapshot") } }
        val store = store(cache)
        assertNull(store.readSnapshot(2, signature, 0, 1000))
        assertNull(store.readSnapshot(1, "other-signature", 0, 1000))
        assertNull(store.readSnapshot(1, signature, 1, 1000))
    }

    @Test fun `favorite and recent changes retain cache while guide and enabled changes invalidate it`() {
        val cache = Cache()
        val store = store(cache)
        val favorites = settings.copy(favorites = setOf("id"), recent = listOf("id"))
        store.write(1, favorites, 0)
        assertTrue(cache.removed.isEmpty())
        store.writeSnapshot(1, snapshot, 0) { true }
        assertEquals(1, cache.commits)
        store.write(1, favorites.copy(epgSources = listOf(LiveTvEpgSource("epg", "Guide", "https://example.test/guide"))), 0)
        assertEquals(listOf(1), cache.removed)
        store.write(1, settings.copy(sources = listOf(source.copy(enabled = false))), 0)
        assertEquals(listOf(1, 1), cache.removed)
    }

    @Test fun `cache IO failure does not prevent ordinary profile settings writes`() {
        val cache = Cache().apply { onPrepare = { error("Synthetic disk full") }; onRead = { error("Synthetic corrupted cache") } }
        val store = store(cache)
        assertNull(store.readSnapshot(1, signature, 0, 1000))
        store.writeSnapshot(1, snapshot, 0) { true }
        store.write(1, settings.copy(favorites = setOf("kept")), 0)
        assertEquals(setOf("kept"), store.read(1).favorites)
    }

    @Test fun `presentation order preserves encrypted cache and round trips separately from connection order`() {
        val cache = Cache().apply { result = snapshot }
        val store = store(cache)
        val ordered = settings.copy(sourceOrder = listOf("one"), epgOrder = listOf("manual-guide"))
        store.write(1, ordered, 0)
        assertTrue(cache.removed.isEmpty())
        assertEquals(snapshot, store.readSnapshot(1, signature, 0, 1000))
        assertEquals(ordered, store.read(1))
        store.writeSnapshot(1, snapshot, 0) { true }
        assertEquals(1, cache.commits)
    }
}
