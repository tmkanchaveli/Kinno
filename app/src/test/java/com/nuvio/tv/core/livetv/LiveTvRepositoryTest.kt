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
class LiveTvRepositoryTest {
    private class MemoryStore : LiveTvStorage {
        override val resetVersion = MutableStateFlow(0L)
        val values = mutableMapOf<Int, LiveTvSettings>()
        override fun read(profileId: Int) = values[profileId] ?: LiveTvSettings()
        override fun write(profileId: Int, settings: LiveTvSettings, expectedResetVersion: Long) {
            check(resetVersion.value == expectedResetVersion)
            values[profileId] = settings
        }
    }

    private fun source(id: String) = LiveTvSource(id, id, LiveTvSourceType.M3U_URL, "https://example.test/$id.m3u")
    private fun playlist(name: String) = LiveTvHttpResponse(200,
        "#EXTM3U\n#EXTINF:-1 tvg-id=\"$name\",$name\nhttps://example.test/$name.ts\n".toByteArray())

    @Test fun channelHistoryRequiresConfirmedPlaybackAndKeepsTheLaunchingProfile() = runTest {
        val profiles = MutableStateFlow(1)
        val store = MemoryStore().apply { values[1] = LiveTvSettings(sources = listOf(source("one"))) }
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int) = playlist("Station")
        }
        val repo = LiveTvRepository(profiles, store, http, { "" }, backgroundScope)
        runCurrent()
        val channel = repo.state.value.channels.single()
        val media = repo.preparePlayback(channel, 1)
        val first = requireNotNull(repo.onPlaybackStarted(1, channel.id, media.streamUrl))
        assertTrue(store.read(1).recent.isEmpty())
        assertNull(repo.onPlaybackStarted(2, channel.id, media.streamUrl))
        assertNull(repo.onPlaybackStarted(1, channel.id, "https://other.invalid/"))
        repo.preparePlayback(channel, 1)
        first()
        runCurrent()
        assertTrue(store.read(1).recent.isEmpty())
        val current = requireNotNull(repo.onPlaybackStarted(1, channel.id, media.streamUrl))
        current()
        runCurrent()
        assertEquals(listOf(channel.id), store.read(1).recent)
        profiles.value = 2
        runCurrent()
        current()
        runCurrent()
        assertTrue(store.read(2).recent.isEmpty())
    }

    @Test fun fastChannelsCanPlayAndBeFavoritedWhileAnEarlierProviderIsPending() = runTest {
        val slow = source("slow")
        val fast = source("fast")
        val store = MemoryStore().apply { values[1] = LiveTvSettings(sources = listOf(slow, fast)) }
        val pending = CompletableDeferred<LiveTvHttpResponse>()
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int) =
                if (url == slow.url) pending.await() else playlist("Ready")
        }
        val repo = LiveTvRepository(MutableStateFlow(1), store, http, { "" }, backgroundScope)
        runCurrent()
        assertTrue(repo.state.value.refreshing)
        val first = repo.state.value.channels.single()
        assertEquals("Ready", first.name)
        assertEquals(first, repo.preparePlayback(first, 1))
        repo.toggleFavorite(first.id, 1)
        pending.complete(playlist("Delayed"))
        runCurrent()
        assertFalse(repo.state.value.refreshing)
        assertEquals(listOf("Delayed", "Ready"), repo.state.value.channels.map { it.name })
        assertEquals(setOf(first.id), repo.state.value.settings.favorites)
        assertEquals(setOf(first.id), store.read(1).favorites)
    }

    @Test fun unusablePlaylistKeepsAvailableChannelsAndReportsTheSkippedCountUntilFixed() = runTest {
        val source = source("one")
        val store = MemoryStore().apply { values[1] = LiveTvSettings(sources = listOf(source)) }
        var response = playlist("Station")
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int) = response
        }
        val repo = LiveTvRepository(MutableStateFlow(1), store, http, { "" }, backgroundScope)
        runCurrent()
        response = LiveTvHttpResponse(200, "#EXTM3U\n#EXTINF:-1,Unsupported\nfile:///unavailable.ts".toByteArray())
        repo.refresh()
        runCurrent()
        assertEquals("Station", repo.state.value.channels.single().name)
        assertEquals(setOf(source.id), repo.state.value.failedSourceIds)
        assertEquals(mapOf(source.id to 1), repo.state.value.skippedPlaylistEntries)
        response = playlist("Recovered")
        repo.refresh()
        runCurrent()
        assertTrue(repo.state.value.failedSourceIds.isEmpty())
        assertTrue(repo.state.value.skippedPlaylistEntries.isEmpty())
        assertEquals("Recovered", repo.state.value.channels.single().name)
    }

    @Test fun allExplicitlyEnabledGuidesAreReadPastSixteen() = runTest {
        val guides = (1..17).map { LiveTvEpgSource("g$it", "Guide $it", "https://example.test/g$it") }
        val store = MemoryStore().apply { values[1] = LiveTvSettings(sources = listOf(source("one")), epgSources = guides) }
        val requested = mutableListOf<String>()
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): LiveTvHttpResponse {
                if (url.endsWith(".m3u")) return playlist("Station")
                requested += url
                return LiveTvHttpResponse(200, "<tv/>".toByteArray())
            }
        }
        val repo = LiveTvRepository(MutableStateFlow(1), store, http, { "" }, backgroundScope)
        runCurrent()
        assertEquals(guides.map { it.url }, requested)
        assertFalse(repo.state.value.guideFailed)
    }

    @Test fun portalPlaybackClientBelongsToOnePreparedChannelAndProfile() = runTest {
        val profiles = MutableStateFlow(1)
        val source = LiveTvSource("portal", "Portal", LiveTvSourceType.STALKER, "https://portal.invalid", macAddress = "00:00:00:00:00:00")
        val store = MemoryStore().apply { values[1] = LiveTvSettings(sources = listOf(source)) }
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): LiveTvHttpResponse =
                error("Unexpected ordinary request")
            override suspend fun getPortal(url: String, headers: Map<String, String>, maxBytes: Int): LiveTvHttpResponse {
                val body = when {
                    "action=handshake" in url -> """{"js":{"token":"fixture"}}"""
                    "action=get_genres" in url -> """{"js":[]}"""
                    "action=get_ordered_list" in url -> """{"js":{"total_items":1,"data":[{"id":"1","name":"Station","cmd":"local"}]}}"""
                    "action=create_link" in url -> """{"js":{"url":"https://portal.invalid/master.m3u8"}}"""
                    else -> """{"js":{"data":{}}}"""
                }
                return LiveTvHttpResponse(200, body.toByteArray())
            }
        }
        val repo = LiveTvRepository(profiles, store, http, { "" }, backgroundScope)
        runCurrent()
        val channel = repo.state.value.channels.single()
        val media = repo.preparePlayback(channel, 1)
        assertFalse(media.headers.containsKey("Authorization"))
        assertFalse(channel.headers.containsKey("Cookie"))
        val client = requireNotNull(repo.portalMediaClient(1, channel.id, media.streamUrl))
        assertNull(repo.portalMediaClient(2, channel.id, media.streamUrl))
        assertNull(repo.portalMediaClient(1, "other", media.streamUrl))
        assertNull(repo.portalMediaClient(1, channel.id, media.streamUrl + "?other"))
        // Run the actual session interceptor independently of network I/O.
        fun requestHeaders(destination: String): okhttp3.Headers {
            val request = okhttp3.Request.Builder().url(destination).build()
            val chain = java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(okhttp3.Interceptor.Chain::class.java)) { _, method, args ->
                when (method.name) {
                    "request" -> request
                    "proceed" -> okhttp3.Response.Builder().request(args[0] as okhttp3.Request)
                        .protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("fixture").build()
                    else -> error("Unexpected call")
                }
            } as okhttp3.Interceptor.Chain
            return client.networkInterceptors.single().intercept(chain).request.headers
        }
        assertNotNull(requestHeaders("https://portal.invalid/segment").get("Authorization"))
        assertNull(requestHeaders("https://cdn.invalid/segment").get("Cookie"))
        profiles.value = 2
        runCurrent()
        assertNull(requestHeaders("https://portal.invalid/segment").get("Authorization"))
        assertNull(repo.portalMediaClient(1, channel.id, media.streamUrl))
    }

    @Test fun automaticGuidesRespectTheirOwnersAndExplicitGuidesStillApplyGlobally() = runTest {
        val sources = listOf("east", "west", "partner").map(::source)
        val global = LiveTvEpgSource("global", "Global", "https://example.test/global.xml")
        val store = MemoryStore().apply { values[1] = LiveTvSettings(sources = sources, epgSources = listOf(global)) }
        val requests = mutableListOf<String>()
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): LiveTvHttpResponse {
                requests += url
                val name = url.substringAfterLast('/').substringBefore('.')
                val body = if (url.endsWith(".m3u")) {
                    val guide = if (name == "partner") "east" else name
                    "#EXTM3U url-tvg=\"https://example.test/$guide.xml\"\n#EXTINF:-1 tvg-id=\"1\",$name\nhttps://example.test/$name.ts"
                } else {
                    val hour = if (name == "global") "13" else "12"
                    """<tv><programme channel="1" start="20261123${hour}0000 +0000"><title>$name</title></programme></tv>"""
                }
                return LiveTvHttpResponse(200, body.toByteArray())
            }
        }
        val repo = LiveTvRepository(MutableStateFlow(1), store, http, { "" }, backgroundScope) { parseXmlTvTime("20261123123000")!! }
        runCurrent()
        val state = repo.state.value
        val schedules = state.channels.associate { it.name to state.programs.getValue(it.id).map { show -> show.title } }
        assertEquals(mapOf("east" to listOf("east", "global"), "partner" to listOf("east", "global"),
            "west" to listOf("west", "global")), schedules)
        assertEquals(1, requests.count { it == "https://example.test/east.xml" })
        // A viewer can explicitly apply a provider's feed to every source as well.
        repo.saveEpgSource(global.copy(url = "https://example.test/east.xml"), 1)
        runCurrent()
        val updated = repo.state.value
        assertEquals(setOf("west", "east"), updated.programs.getValue(updated.channels.single { it.name == "west" }.id).map { it.title }.toSet())
        assertEquals(2, requests.count { it == "https://example.test/east.xml" })
    }

    @Test fun failedFeedKeepsMissingCoverageForItsChannelsWhileFreshListingsWin() = runTest {
        val store = MemoryStore().apply { values[1] = LiveTvSettings(sources = listOf(source("east"), source("west"))) }
        var round = 0
        fun programme(title: String, start: Int, end: Int) =
            """<programme channel="station" start="20261123${start}0000" stop="20261123${end}0000"><title>$title</title></programme>"""
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): LiveTvHttpResponse {
                val body = when {
                    url.endsWith(".m3u") -> {
                        val guides = if (url.endsWith("east.m3u")) "east-a,east-b" else "west"
                        val feedUrls = guides.split(",").joinToString(",") { "https://guide.invalid/$it" }
                        "#EXTM3U url-tvg=\"$feedUrls\"\n#EXTINF:-1 tvg-id=\"station\",Station\nhttps://guide.invalid/video"
                    }
                    url.endsWith("east-b") && round == 1 -> return LiveTvHttpResponse(503, byteArrayOf())
                    url.endsWith("east-a") -> "<tv>" + programme(if (round == 0) "Originally scheduled" else "Updated", 12, 13) + "</tv>"
                    round == 0 -> "<tv>" + programme("Later", 13, 14) + "</tv>"
                    else -> "<tv/>"
                }
                return LiveTvHttpResponse(200, body.toByteArray())
            }
        }
        val repo = LiveTvRepository(MutableStateFlow(1), store, http, { "" }, backgroundScope) { parseXmlTvTime("20261123123000")!! }
        fun schedule(source: String): List<String> {
            val state = repo.state.value
            return state.programs[state.channels.single { it.sourceId == source }.id].orEmpty().map { it.title }
        }
        runCurrent()
        assertEquals(listOf("Originally scheduled", "Later"), schedule("east"))
        assertEquals(listOf("Later"), schedule("west"))
        round = 1
        repo.refresh()
        runCurrent()
        assertTrue(repo.state.value.guideFailed)
        assertEquals(listOf("Updated", "Later"), schedule("east"))
        assertEquals(emptyList<String>(), schedule("west"))
        round = 2
        repo.refresh()
        runCurrent()
        assertFalse(repo.state.value.guideFailed)
        assertEquals(listOf("Updated"), schedule("east"))
    }

    @Test fun `profile switch discards a late response and keeps favorites separate`() = runTest {
        val profiles = MutableStateFlow(1)
        val store = MemoryStore().apply {
            values[1] = LiveTvSettings(sources = listOf(source("one")), favorites = setOf("private-favorite"))
            values[2] = LiveTvSettings(sources = listOf(source("two")))
        }
        val delayed = CompletableDeferred<LiveTvHttpResponse>()
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int) =
                if (url.endsWith("one.m3u")) withContext(NonCancellable) { delayed.await() } else playlist("Two")
        }
        val repository = LiveTvRepository(profiles, store, http, { error("No local files") }, backgroundScope)
        runCurrent()
        profiles.value = 2
        runCurrent()
        assertEquals(listOf("Two"), repository.state.value.channels.map { it.name })
        assertTrue(repository.state.value.settings.favorites.isEmpty())
        delayed.complete(playlist("One"))
        runCurrent()
        assertEquals(2, repository.state.value.profileId)
        assertEquals(listOf("Two"), repository.state.value.channels.map { it.name })
        repository.toggleFavorite("two-favorite", 2)
        assertEquals(setOf("private-favorite"), store.values[1]?.favorites)
        assertEquals(setOf("two-favorite"), store.values[2]?.favorites)
    }

    @Test fun `failed refresh retains only current profile channels`() = runTest {
        val profiles = MutableStateFlow(1)
        val store = MemoryStore().apply { values[1] = LiveTvSettings(sources = listOf(source("one"))) }
        var fail = false
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): LiveTvHttpResponse {
                if (fail) throw LiveTvException("Unavailable")
                return playlist("One")
            }
        }
        val repository = LiveTvRepository(profiles, store, http, { error("No local files") }, backgroundScope)
        runCurrent()
        assertEquals(1, repository.state.value.channels.size)
        fail = true
        repository.refresh()
        runCurrent()
        assertEquals(1, repository.state.value.channels.size)
        assertEquals(setOf("one"), repository.state.value.failedSourceIds)
        profiles.value = 2
        runCurrent()
        assertTrue(repository.state.value.channels.isEmpty())
        assertTrue(repository.state.value.failedSourceIds.isEmpty())
    }

    @Test fun `stale profile edit cannot write into another profile`() = runTest {
        val profiles = MutableStateFlow(1)
        val store = MemoryStore()
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int) = playlist("Unused")
        }
        val repository = LiveTvRepository(profiles, store, http, { "" }, backgroundScope)
        runCurrent()
        profiles.value = 2
        runCurrent()
        val result = runCatching { repository.saveSource(source("one"), 1) }
        assertTrue(result.isFailure)
        assertTrue(store.values.isEmpty())
    }

    @Test fun `changing source account discards old streams even when replacement fails`() = runTest {
        val original = source("same-id")
        val store = MemoryStore().apply { values[1] = LiveTvSettings(sources = listOf(original)) }
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): LiveTvHttpResponse {
                if (url != original.url) throw LiveTvException("Unavailable")
                return playlist("OldAccount")
            }
        }
        val repository = LiveTvRepository(MutableStateFlow(1), store, http, { "" }, backgroundScope)
        runCurrent()
        val oldChannel = repository.state.value.channels.single()
        repository.saveSource(original.copy(url = "https://example.test/new-account.m3u"), 1)
        runCurrent()
        assertTrue(repository.state.value.channels.isEmpty())
        assertEquals(setOf(original.id), repository.state.value.failedSourceIds)
        assertTrue(runCatching { repository.preparePlayback(oldChannel, 1) }.isFailure)
    }

    @Test fun `local playlist read uses file seam`() = runTest {
        val store = MemoryStore().apply { values[1] = LiveTvSettings(sources = listOf(
            LiveTvSource("file", "Local", LiveTvSourceType.M3U_FILE, "content://playlist/1"))) }
        var reads = 0
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): LiveTvHttpResponse = error("No network required")
        }
        val repository = LiveTvRepository(MutableStateFlow(1), store, http, {
            assertEquals("content://playlist/1", it)
            reads++
            playlist("Local").text()
        }, backgroundScope)
        runCurrent()
        assertEquals(1, reads)
        assertEquals("Local", repository.state.value.channels.single().name)
    }

    @Test fun `failed storage write preserves previously saved sources`() = runTest {
        val saved = LiveTvSettings(sources = listOf(source("original")))
        val store = object : LiveTvStorage {
            override val resetVersion = MutableStateFlow(0L)
            override fun read(profileId: Int) = saved
            override fun write(profileId: Int, settings: LiveTvSettings, expectedResetVersion: Long) { throw java.io.IOException("Unavailable") }
        }
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int) = playlist("Original")
        }
        val repository = LiveTvRepository(MutableStateFlow(1), store, http, { "" }, backgroundScope)
        runCurrent()
        assertTrue(runCatching { repository.saveSource(source("new"), 1) }.isFailure)
        assertEquals(saved, repository.state.value.settings)
    }

    @Test fun `account reset clears memory even when active profile stays primary`() = runTest {
        val store = MemoryStore().apply { values[1] = LiveTvSettings(sources = listOf(source("private"))) }
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int) = playlist("Private")
        }
        val repository = LiveTvRepository(MutableStateFlow(1), store, http, { "" }, backgroundScope)
        runCurrent()
        val channel = repository.state.value.channels.single()
        val oldVersion = repository.state.value.storageVersion
        store.values.clear()
        store.resetVersion.value++
        // The write guard applies synchronously, even before the reset collector runs.
        assertTrue(runCatching { repository.toggleFavorite(channel.id, 1) }.isFailure)
        assertTrue(runCatching { repository.preparePlayback(channel, 1) }.isFailure)
        runCurrent()
        assertTrue(repository.state.value.channels.isEmpty())
        assertTrue(repository.state.value.settings.sources.isEmpty())
        assertTrue(runCatching { repository.saveSource(source("private"), 1, oldVersion) }.isFailure)
        assertTrue(store.values.isEmpty())
    }

    @Test fun `validation accepts LAN HTTP and rejects unrelated URI schemes`() {
        assertTrue(isLiveTvHttpUrl("http://192.168.1.2:8080/channels.m3u"))
        assertTrue(isLiveTvHttpUrl("https://example.test/playlist?token=secret"))
        assertFalse(isLiveTvHttpUrl("file:///etc/passwd"))
        assertFalse(isLiveTvHttpUrl("https:///no-host"))
        assertTrue(runCatching { validateLiveTvSource(source("ok").copy(type = LiveTvSourceType.STALKER)) }.isFailure)
    }

    @Test fun `guide uses streaming transport with its own cap while playlists keep the smaller cap`() = runTest {
        val store = MemoryStore().apply { values[1] = LiveTvSettings(sources = listOf(source("one"))) }
        var streamed = false
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): LiveTvHttpResponse {
                assertTrue(url.endsWith("one.m3u"))
                assertEquals(LIVE_TV_MAX_BYTES, maxBytes)
                return LiveTvHttpResponse(200, ("#EXTM3U url-tvg=\"https://example.test/guide.xml\"\n" +
                    "#EXTINF:-1 tvg-id=\"one\",One\nhttps://example.test/video.ts\n").toByteArray())
            }
            override suspend fun <T> readStream(url: String, headers: Map<String, String>, maxBytes: Int, consume: (java.io.InputStream) -> T): T {
                assertEquals("https://example.test/guide.xml", url)
                assertEquals(LIVE_TV_EPG_MAX_BYTES, maxBytes)
                streamed = true
                return "<tv/>".byteInputStream().use(consume)
            }
        }
        val repository = LiveTvRepository(MutableStateFlow(1), store, http, { "" }, backgroundScope)
        runCurrent()
        assertTrue(streamed)
        assertEquals(1, repository.state.value.channels.size)
        assertFalse(repository.state.value.guideFailed)
    }
}
