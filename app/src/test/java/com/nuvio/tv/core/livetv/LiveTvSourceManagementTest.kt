package com.nuvio.tv.core.livetv

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LiveTvSourceManagementTest {
    private class MemoryStore(initial: LiveTvSettings) : LiveTvStorage {
        override val resetVersion = MutableStateFlow(0L)
        val values = mutableMapOf(1 to initial)
        var writes = 0
        override fun read(profileId: Int) = values[profileId] ?: LiveTvSettings()
        override fun write(profileId: Int, settings: LiveTvSettings, expectedResetVersion: Long) {
            check(resetVersion.value == expectedResetVersion)
            writes++
            values[profileId] = settings
        }
    }
    private fun source(id: String) = LiveTvSource(id, id, LiveTvSourceType.M3U_URL,
        "https://example.test/$id.m3u?token=synthetic", username = "synthetic-user", password = "synthetic-password")
    private fun playlist(name: String) = LiveTvHttpResponse(200,
        "#EXTM3U\n#EXTINF:-1 tvg-id=\"$name\",$name\nhttps://example.test/$name.ts\n".toByteArray())

    @Test fun `enable actions preserve credentials and history and require explicit refresh`() = runTest {
        val original = source("one")
        val store = MemoryStore(LiveTvSettings(sources = listOf(original), favorites = setOf("saved"), recent = listOf("saved")))
        var requests = 0
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): LiveTvHttpResponse {
                requests++; return playlist("One")
            }
        }
        val repository = LiveTvRepository(MutableStateFlow(1), store, http, { "" }, backgroundScope)
        runCurrent()
        val channel = repository.state.value.channels.single()
        repository.setSourceEnabled("one", false, 1)
        runCurrent()
        assertEquals(1, requests)
        assertTrue(repository.state.value.channels.isEmpty())
        assertTrue(repository.state.value.refreshNeeded)
        assertFalse(repository.isPlaybackCurrent(channel.id, 1, 0, original))
        assertTrue(runCatching { repository.preparePlayback(channel, 1) }.isFailure)
        assertEquals(original.copy(enabled = false), store.values[1]!!.sources.single())
        assertEquals(setOf("saved"), store.values[1]!!.favorites)
        assertEquals(listOf("saved"), store.values[1]!!.recent)
        repository.setSourceEnabled("one", true, 1)
        runCurrent()
        assertEquals(1, requests)
        assertTrue(repository.state.value.channels.isEmpty())
        repository.refresh()
        runCurrent()
        assertEquals(2, requests)
        assertEquals(listOf("One"), repository.state.value.channels.map { it.name })
        assertFalse(repository.state.value.refreshNeeded)
    }

    @Test fun `source and guide reorder change presentation only without requests or lost data`() = runTest {
        val initial = LiveTvSettings(sources = listOf(source("one"), source("two")), epgSources = listOf(
            LiveTvEpgSource("g1", "First guide", "https://example.test/g1.xml"),
            LiveTvEpgSource("g2", "Second guide", "https://example.test/g2.xml")))
        val store = MemoryStore(initial)
        val calls = mutableListOf<String>()
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): LiveTvHttpResponse {
                calls += url
                return if (url.contains("one.m3u")) playlist("One") else playlist("Two")
            }
            override suspend fun <T> readStream(url: String, headers: Map<String, String>, maxBytes: Int, consume: (java.io.InputStream) -> T): T {
                calls += url
                return ("<tv><channel id=\"One\"/><programme channel=\"One\" start=\"20261115100000 +0000\" stop=\"20261115110000 +0000\"><title>Fixture</title></programme></tv>")
                    .byteInputStream().use(consume)
            }
        }
        val now = java.time.Instant.parse("2026-11-15T10:30:00Z").toEpochMilli()
        val repository = LiveTvRepository(MutableStateFlow(1), store, http, { "" }, backgroundScope, { now })
        runCurrent()
        val before = repository.state.value
        assertTrue(before.programs.isNotEmpty())
        val count = calls.size
        repository.moveSource("two", -1, 1)
        repository.moveEpgSource("g2", -1, 1)
        runCurrent()
        val after = repository.state.value
        assertEquals(count, calls.size)
        assertEquals(initial.sources, after.settings.sources)
        assertEquals(initial.epgSources, after.settings.epgSources)
        assertEquals(listOf("two", "one"), after.settings.orderedSources().map { it.id })
        assertEquals(listOf("g2", "g1"), after.settings.orderedEpgSources().map { it.id })
        assertEquals(listOf("Two", "One"), after.channels.map { it.name })
        assertEquals(before.programs, after.programs)
        assertEquals(before.lastRefreshMillis, after.lastRefreshMillis)
        assertFalse(after.refreshNeeded)
        assertEquals(liveTvSnapshotSignature(initial.sources, initial.epgSources),
            liveTvSnapshotSignature(after.settings.sources, after.settings.epgSources))
        repository.refresh()
        runCurrent()
        assertEquals(calls.take(count), calls.drop(count)) // original provider/guide precedence
        assertEquals(listOf("Two", "One"), repository.state.value.channels.map { it.name })
    }

    @Test fun `editing disabled records preserves their index and explicit display order`() = runTest {
        val original = source("one").copy(enabled = false)
        val guide = LiveTvEpgSource("g1", "Guide", "https://example.test/g1.xml", enabled = false)
        val store = MemoryStore(LiveTvSettings(sources = listOf(original, source("two")),
            epgSources = listOf(guide, guide.copy(id = "g2")), sourceOrder = listOf("two", "one"), epgOrder = listOf("g2", "g1")))
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int) = playlist("Two")
        }
        val repository = LiveTvRepository(MutableStateFlow(1), store, http, { "" }, backgroundScope)
        runCurrent()
        // An editor opened before Disable may still submit its former enabled value.
        repository.saveSource(original.copy(name = "Renamed", enabled = true), 1)
        repository.saveEpgSource(guide.copy(name = "Renamed guide", enabled = true), 1)
        runCurrent()
        val saved = store.values[1]!!
        assertEquals(listOf("one", "two"), saved.sources.map { it.id })
        assertEquals(original.copy(name = "Renamed"), saved.sources.first())
        assertEquals(listOf("g1", "g2"), saved.epgSources.map { it.id })
        assertFalse(saved.epgSources.first().enabled)
        assertEquals(listOf("two", "one"), saved.sourceOrder)
        assertEquals(listOf("g2", "g1"), saved.epgOrder)
    }

    @Test fun `manual guide enable changes clear obsolete programmes and do not fetch until refresh`() = runTest {
        val guide = LiveTvEpgSource("g1", "Synthetic guide", "https://example.test/g1.xml?token=synthetic")
        val store = MemoryStore(LiveTvSettings(sources = listOf(source("one")), epgSources = listOf(guide)))
        var guideRequests = 0
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int) = playlist("One")
            override suspend fun <T> readStream(url: String, headers: Map<String, String>, maxBytes: Int, consume: (java.io.InputStream) -> T): T {
                guideRequests++
                return "<tv><programme channel=\"One\" start=\"20261115100000 +0000\" stop=\"20261115110000 +0000\"><title>Fixture guide</title></programme></tv>"
                    .byteInputStream().use(consume)
            }
        }
        val now = java.time.Instant.parse("2026-11-15T10:30:00Z").toEpochMilli()
        val repository = LiveTvRepository(MutableStateFlow(1), store, http, { "" }, backgroundScope, { now })
        runCurrent()
        assertTrue(repository.state.value.programs.isNotEmpty())
        repository.setEpgEnabled("g1", false, 1)
        runCurrent()
        assertTrue(repository.state.value.programs.isEmpty())
        assertEquals(1, guideRequests)
        repository.refresh()
        runCurrent()
        assertEquals(1, guideRequests)
        repository.setEpgEnabled("g1", true, 1)
        runCurrent()
        assertEquals(1, guideRequests)
        assertEquals(guide, store.values[1]!!.epgSources.single())
        repository.refresh()
        runCurrent()
        assertEquals(2, guideRequests)
        assertTrue(repository.state.value.programs.isNotEmpty())
    }

    @Test fun `boundary and repeated actions do not write while stale profile and reset actions fail`() = runTest {
        val profiles = MutableStateFlow(1)
        val store = MemoryStore(LiveTvSettings(sources = listOf(source("one"))))
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int) = playlist("One")
        }
        val repository = LiveTvRepository(profiles, store, http, { "" }, backgroundScope)
        runCurrent()
        repository.moveSource("one", -1, 1)
        repository.moveSource("one", 1, 1)
        repository.moveSource("missing", -1, 1)
        repository.setSourceEnabled("one", true, 1)
        assertEquals(0, store.writes)
        profiles.value = 2
        runCurrent()
        assertTrue(runCatching { repository.moveSource("one", -1, 1) }.isFailure)
        assertTrue(runCatching { repository.setSourceEnabled("one", false, 1) }.isFailure)
        store.resetVersion.value++
        assertTrue(runCatching { repository.setEpgEnabled("g1", false, 2, 0) }.isFailure)
        assertEquals(0, store.writes)
    }

    @Test fun `disabled source rejects a late uncancellable refresh completion`() = runTest {
        val store = MemoryStore(LiveTvSettings(sources = listOf(source("one"))))
        val pending = CompletableDeferred<LiveTvHttpResponse>()
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int) =
                withContext(NonCancellable) { pending.await() }
        }
        val repository = LiveTvRepository(MutableStateFlow(1), store, http, { "" }, backgroundScope)
        runCurrent()
        repository.setSourceEnabled("one", false, 1)
        pending.complete(playlist("Obsolete"))
        runCurrent()
        assertTrue(repository.state.value.channels.isEmpty())
        assertFalse(repository.state.value.refreshing)
        assertFalse(repository.state.value.settings.sources.single().enabled)
    }

    @Test fun `in flight refresh survives display reorder and publishes latest channel order`() = runTest {
        val store = MemoryStore(LiveTvSettings(sources = listOf(source("one"), source("two"))))
        val pending = CompletableDeferred<LiveTvHttpResponse>()
        var requests = 0
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): LiveTvHttpResponse {
                requests++
                return if (url.contains("one.m3u")) pending.await() else playlist("Two")
            }
        }
        val repository = LiveTvRepository(MutableStateFlow(1), store, http, { "" }, backgroundScope)
        runCurrent()
        repository.moveSource("two", -1, 1)
        assertTrue(repository.state.value.refreshing)
        pending.complete(playlist("One"))
        runCurrent()
        assertEquals(2, requests)
        assertEquals(listOf("Two", "One"), repository.state.value.channels.map { it.name })
    }
}
