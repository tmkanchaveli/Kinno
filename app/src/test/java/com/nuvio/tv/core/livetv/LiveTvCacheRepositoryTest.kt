package com.nuvio.tv.core.livetv

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LiveTvCacheRepositoryTest {
    private val now = 1_800_000_000_000L
    private val source = LiveTvSource("one", "Local fixture", LiveTvSourceType.M3U_URL, "https://example.test/one.m3u")
    private val settings = LiveTvSettings(sources = listOf(source))
    private val channel = LiveTvChannel("cached-id", "Cached", "https://example.test/cached", sourceId = source.id)
    private val programme = LiveTvProgram("Current fixture", now - 1000, now + 100_000)
    private val staleSavedAt = now - 13 * 60 * 60 * 1000L
    private fun cached(at: Long = staleSavedAt) = LiveTvSnapshot(liveTvSnapshotSignature(settings.sources, settings.epgSources), at,
        listOf(channel), mapOf(channel.id to listOf(programme)))
    private fun playlist() = LiveTvHttpResponse(200,
        "#EXTM3U\n#EXTINF:-1,Fresh\nhttps://example.test/fresh\n".toByteArray())

    private class Storage : LiveTvStorage {
        override val resetVersion = MutableStateFlow(0L)
        val settings = mutableMapOf<Int, LiveTvSettings>()
        val cached = mutableMapOf<Int, LiveTvSnapshot>()
        val writes = mutableListOf<Pair<Int, LiveTvSnapshot>>()
        var failRead = false
        var failWrite = false
        override fun read(profileId: Int) = settings[profileId] ?: LiveTvSettings()
        override fun write(profileId: Int, settings: LiveTvSettings, expectedResetVersion: Long) {
            check(resetVersion.value == expectedResetVersion)
            this.settings[profileId] = settings
        }
        override fun readSnapshot(profileId: Int, signature: String, expectedResetVersion: Long, nowMillis: Long): LiveTvSnapshot? {
            if (failRead) error("Synthetic cache failure")
            return cached[profileId]?.takeIf { it.configSignature == signature }
        }
        override fun writeSnapshot(profileId: Int, snapshot: LiveTvSnapshot, expectedResetVersion: Long, isCurrent: () -> Boolean) {
            if (failWrite) error("Synthetic cache failure")
            if (isCurrent() && expectedResetVersion == resetVersion.value) writes += profileId to snapshot
        }
    }

    @Test fun `upgrading signed playlist migrates saved favorites and recent entries`() = runTest {
        val oldUrl = "https://example.test/station?sig=old"
        val old = channel.copy(id = liveTvChannelId(source.id, "m3u", oldUrl), name = "Fresh", streamUrl = oldUrl)
        val storage = Storage().apply {
            settings[1] = this@LiveTvCacheRepositoryTest.settings.copy(favorites = setOf(old.id, "unmatched"), recent = listOf(old.id))
            cached[1] = cached().copy(channels = listOf(old), programs = emptyMap())
        }
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int) =
                LiveTvHttpResponse(200, "#EXTM3U\n#EXTINF:-1,Fresh\nhttps://example.test/station?sig=new".toByteArray())
        }
        val repository = LiveTvRepository(MutableStateFlow(1), storage, http, { "" }, backgroundScope) { now }
        runCurrent()
        val id = repository.state.value.channels.single().id
        assertNotEquals(old.id, id)
        assertEquals(setOf(id, "unmatched"), storage.read(1).favorites)
        assertEquals(listOf(id), storage.read(1).recent)
        assertEquals(storage.read(1), repository.state.value.settings)
    }

    @Test fun `return to guide rechecks stale coverage and shares an in-flight refresh`() = runTest {
        var clock = now
        var requests = 0
        val pending = CompletableDeferred<LiveTvHttpResponse>()
        val storage = Storage().apply {
            settings[1] = this@LiveTvCacheRepositoryTest.settings
            cached[1] = cached(now - 1_000)
        }
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): LiveTvHttpResponse {
                requests++
                return pending.await()
            }
        }
        val repository = LiveTvRepository(MutableStateFlow(1), storage, http, { "" }, backgroundScope) { clock }
        runCurrent()
        repository.refreshIfStale()
        runCurrent()
        assertEquals(0, requests)
        clock = programme.endMillis
        repository.refreshIfStale()
        repository.refreshIfStale()
        runCurrent()
        repository.refreshIfStale()
        assertEquals(1, requests)
        pending.complete(playlist())
        runCurrent()
        repository.refreshIfStale()
        runCurrent()
        assertEquals(1, requests)
        assertFalse(repository.state.value.refreshing)
    }

    @Test fun `portal guide errors retain programmes without renewing the snapshot`() = runTest {
        val portal = source.copy(type = LiveTvSourceType.STALKER, url = "https://example.test/c/", macAddress = "00:1A:79:00:00:01")
        val known = channel.copy(id = liveTvChannelId(source.id, "stalker", "1"))
        val storage = Storage().apply {
            settings[1] = LiveTvSettings(sources = listOf(portal))
            cached[1] = cached().copy(configSignature = liveTvSnapshotSignature(listOf(portal), emptyList()),
                channels = listOf(known), programs = mapOf(known.id to listOf(programme)))
        }
        val guideResponses = ArrayDeque(listOf(
            LiveTvHttpResponse(503, byteArrayOf()),
            LiveTvHttpResponse(200, """{"js":{"error":"unavailable"}}""".toByteArray()),
            LiveTvHttpResponse(200, """{"js":{"error":"unavailable","data":{}}}""".toByteArray()),
            LiveTvHttpResponse(200, """{"js":{"data":{}}}""".toByteArray()),
        ))
        val http = object : LiveTvHttp {
            override suspend fun getPortal(url: String, headers: Map<String, String>, maxBytes: Int) = get(url, headers, maxBytes)
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): LiveTvHttpResponse {
                val body = when {
                    "action=handshake" in url -> """{"js":{"token":"test"}}"""
                    "action=get_genres" in url -> """{"js":[]}"""
                    "action=get_ordered_list" in url -> """{"js":{"total_items":1,"data":[{"id":"1","name":"Updated","cmd":"http://localhost/ch/1"}]}}"""
                    "action=get_epg_info" in url -> return guideResponses.removeFirst()
                    else -> error("Unexpected test request")
                }
                return LiveTvHttpResponse(200, body.toByteArray())
            }
        }
        val repository = LiveTvRepository(MutableStateFlow(1), storage, http, { "" }, backgroundScope) { now }
        runCurrent()
        assertTrue(repository.state.value.guideFailed)
        assertTrue(repository.state.value.failedSourceIds.isEmpty())
        assertEquals("Updated", repository.state.value.channels.single().name)
        assertEquals(listOf(programme), repository.state.value.programs[known.id])
        assertTrue(storage.writes.isEmpty())
        repeat(2) {
            repository.refreshIfStale()
            runCurrent()
            assertTrue(repository.state.value.refreshNeeded)
            assertTrue(repository.state.value.guideFailed)
            assertEquals(listOf(programme), repository.state.value.programs[known.id])
            assertTrue(storage.writes.isEmpty())
        }
        repository.refreshIfStale()
        runCurrent()
        assertFalse(repository.state.value.guideFailed)
        assertTrue(repository.state.value.programs.isEmpty())
        assertEquals(1, storage.writes.size)
    }

    @Test fun `cached channels and actual guide are available while network is pending`() = runTest {
        val pending = CompletableDeferred<LiveTvHttpResponse>()
        val storage = Storage().apply { settings[1] = this@LiveTvCacheRepositoryTest.settings; cached[1] = cached() }
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int) = pending.await()
        }
        val repository = LiveTvRepository(MutableStateFlow(1), storage, http, { "" }, backgroundScope) { now }
        runCurrent()
        assertTrue(repository.state.value.ready)
        assertTrue(repository.state.value.refreshing)
        assertEquals(listOf(channel), repository.state.value.channels)
        assertEquals(programme, repository.state.value.programs[channel.id]?.single())
        assertEquals(staleSavedAt, repository.state.value.lastRefreshMillis)
        pending.complete(playlist())
        runCurrent()
        assertEquals("Fresh", repository.state.value.channels.single().name)
        assertEquals(now, storage.writes.single().second.savedAtMillis)
    }

    @Test fun `failed refresh keeps cache without extending its age`() = runTest {
        val storage = Storage().apply { settings[1] = this@LiveTvCacheRepositoryTest.settings; cached[1] = cached() }
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): LiveTvHttpResponse =
                throw LiveTvException("Unavailable")
        }
        val repository = LiveTvRepository(MutableStateFlow(1), storage, http, { "" }, backgroundScope) { now }
        runCurrent()
        assertEquals(listOf(channel), repository.state.value.channels)
        assertEquals(programme, repository.state.value.programs[channel.id]?.single())
        assertEquals(setOf(source.id), repository.state.value.failedSourceIds)
        assertTrue(storage.writes.isEmpty())
        assertEquals(staleSavedAt, storage.cached[1]?.savedAtMillis)
    }

    @Test fun `guide failure does not overwrite the last successful snapshot`() = runTest {
        val configured = settings.copy(epgSources = listOf(LiveTvEpgSource("guide", "Guide", "https://example.test/guide.xml")))
        val storage = Storage().apply { settings[1] = configured }
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): LiveTvHttpResponse =
                if (url.endsWith("m3u")) playlist() else throw LiveTvException("Unavailable")
        }
        val repository = LiveTvRepository(MutableStateFlow(1), storage, http, { "" }, backgroundScope) { now }
        runCurrent()
        assertEquals("Fresh", repository.state.value.channels.single().name)
        assertTrue(repository.state.value.guideFailed)
        assertTrue(storage.writes.isEmpty())
    }

    @Test fun `cache failure never blocks live data or changes settings storage health`() = runTest {
        val storage = Storage().apply { settings[1] = this@LiveTvCacheRepositoryTest.settings; failRead = true; failWrite = true }
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int) = playlist()
        }
        val repository = LiveTvRepository(MutableStateFlow(1), storage, http, { "" }, backgroundScope) { now }
        runCurrent()
        assertEquals("Fresh", repository.state.value.channels.single().name)
        assertTrue(repository.state.value.ready)
        assertFalse(repository.state.value.storageFailed)
        assertFalse(repository.state.value.refreshing)
    }

    @Test fun `late old profile refresh never writes a snapshot or publishes private data`() = runTest {
        val profiles = MutableStateFlow(1)
        val pending = CompletableDeferred<LiveTvHttpResponse>()
        val storage = Storage().apply { settings[1] = this@LiveTvCacheRepositoryTest.settings; cached[1] = cached() }
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int) =
                withContext(NonCancellable) { pending.await() }
        }
        val repository = LiveTvRepository(profiles, storage, http, { "" }, backgroundScope) { now }
        runCurrent()
        profiles.value = 2
        runCurrent()
        pending.complete(playlist())
        runCurrent()
        assertEquals(2, repository.state.value.profileId)
        assertTrue(repository.state.value.channels.isEmpty())
        assertTrue(repository.state.value.programs.isEmpty())
        assertTrue(storage.writes.none { it.first == 1 })
    }

    @Test fun `changing guide account clears old guide before failed replacement`() = runTest {
        val pending = CompletableDeferred<LiveTvHttpResponse>()
        val storage = Storage().apply { settings[1] = this@LiveTvCacheRepositoryTest.settings; cached[1] = cached() }
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int) = pending.await()
        }
        val repository = LiveTvRepository(MutableStateFlow(1), storage, http, { "" }, backgroundScope) { now }
        runCurrent()
        repository.saveEpgSource(LiveTvEpgSource("new", "Replacement", "https://example.test/new.xml"), 1)
        assertTrue(repository.state.value.programs.isEmpty())
        assertEquals(listOf(channel), repository.state.value.channels)
    }

    @Test fun `publishing new guide configuration first invalidates a concurrently completing old refresh`() = runTest {
        val oldResponse = CompletableDeferred<LiveTvHttpResponse>()
        val replacementResponse = CompletableDeferred<LiveTvHttpResponse>()
        val storage = Storage().apply { settings[1] = this@LiveTvCacheRepositoryTest.settings }
        var requests = 0
        val xmlTime = java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z").withZone(java.time.ZoneOffset.UTC)
        val start = xmlTime.format(java.time.Instant.ofEpochMilli(now - 1000))
        val end = xmlTime.format(java.time.Instant.ofEpochMilli(now + 100_000))
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): LiveTvHttpResponse =
                if (++requests == 1) oldResponse.await() else replacementResponse.await()
            override suspend fun <T> readStream(url: String, headers: Map<String, String>, maxBytes: Int, consume: (java.io.InputStream) -> T): T =
                "<tv><programme channel=\"old\" start=\"$start\" stop=\"$end\"><title>Previous account guide</title></programme></tv>"
                    .byteInputStream().use(consume)
        }
        val eagerScope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))
        val repository = LiveTvRepository(MutableStateFlow(1), storage, http, { "" }, eagerScope) { now }
        var observedNewConfiguration = false
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            repository.state.collect { state ->
                if (!observedNewConfiguration && state.settings.epgSources.isNotEmpty()) {
                    observedNewConfiguration = true
                    oldResponse.complete(LiveTvHttpResponse(200, (
                        "#EXTM3U url-tvg=\"https://example.test/old-guide.xml\"\n" +
                        "#EXTINF:-1 tvg-id=\"old\",Old channel\nhttps://example.test/old.ts\n").toByteArray()))
                }
            }
        }
        repository.saveEpgSource(LiveTvEpgSource("new", "Replacement", "https://example.test/new-guide.xml"), 1)
        assertTrue(observedNewConfiguration)
        assertTrue(repository.state.value.programs.isEmpty())
        assertTrue(storage.writes.isEmpty())
    }

    @Test fun `fresh startup skips network but explicit refresh still replaces the snapshot`() = runTest {
        val storage = Storage().apply { settings[1] = this@LiveTvCacheRepositoryTest.settings; cached[1] = cached(now - 60_000) }
        var requests = 0
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): LiveTvHttpResponse {
                requests++
                return playlist()
            }
        }
        val repository = LiveTvRepository(MutableStateFlow(1), storage, http, { "" }, backgroundScope) { now }
        runCurrent()
        assertEquals(0, requests)
        assertFalse(repository.state.value.refreshing)
        assertEquals(listOf(channel), repository.state.value.channels)
        assertTrue(storage.writes.isEmpty())
        repository.refresh()
        runCurrent()
        assertEquals(1, requests)
        assertEquals("Fresh", repository.state.value.channels.single().name)
        assertEquals(now, storage.writes.single().second.savedAtMillis)
    }

    @Test fun `fresh snapshot with known expired guide refreshes automatically`() = runTest {
        val storage = Storage().apply {
            settings[1] = this@LiveTvCacheRepositoryTest.settings
            cached[1] = cached(now - 60_000).copy(programs = emptyMap(), guideCoverageEndMillis = now - 1)
        }
        var requests = 0
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): LiveTvHttpResponse {
                requests++
                return playlist()
            }
        }
        val repository = LiveTvRepository(MutableStateFlow(1), storage, http, { "" }, backgroundScope) { now }
        runCurrent()
        assertEquals(1, requests)
        assertEquals("Fresh", repository.state.value.channels.single().name)
    }

    @Test fun `freshness is profile scoped and configuration edits still fetch`() = runTest {
        val profiles = MutableStateFlow(1)
        val storage = Storage().apply {
            settings[1] = this@LiveTvCacheRepositoryTest.settings
            settings[2] = this@LiveTvCacheRepositoryTest.settings
            cached[1] = cached(now - 60_000)
        }
        var requests = 0
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): LiveTvHttpResponse {
                requests++
                return playlist()
            }
        }
        val repository = LiveTvRepository(profiles, storage, http, { "" }, backgroundScope) { now }
        runCurrent()
        assertEquals(0, requests)
        profiles.value = 2
        runCurrent()
        assertEquals(1, requests)
        assertEquals(2, repository.state.value.profileId)
        assertEquals("Fresh", repository.state.value.channels.single().name)
        profiles.value = 1
        runCurrent()
        assertEquals(1, requests)
        assertEquals(listOf(channel), repository.state.value.channels)
        repository.saveSource(source.copy(url = "https://example.test/replacement.m3u"), 1)
        runCurrent()
        assertEquals(2, requests)
        assertEquals("Fresh", repository.state.value.channels.single().name)
    }
}
