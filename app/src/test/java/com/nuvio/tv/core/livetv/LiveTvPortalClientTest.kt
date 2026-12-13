/* Native TV provider tests for behavior adapted from luqmanfadlli/NuvioMobile-Enhanced
 * (GPL-3.0), commit 30da4fe36902b014416bede9d0c7e986d28cfb06. No external requests. */
package com.nuvio.tv.core.livetv

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class LiveTvPortalClientTest {
    private class FakeHttp(val reply: (HttpUrl, Map<String, String>) -> String) : LiveTvHttp {
        val calls = mutableListOf<HttpUrl>()
        override suspend fun getPortal(url: String, headers: Map<String, String>, maxBytes: Int) = get(url, headers, maxBytes)
        override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): LiveTvHttpResponse {
            val parsed = url.toHttpUrl()
            calls += parsed
            return LiveTvHttpResponse(200, reply(parsed, headers).toByteArray())
        }
    }

    @Test fun xtreamUsesAllowedOutputAndEncodesCredentialsForPanelAndGuide() = runTest {
        val http = FakeHttp { url, _ ->
            when (url.queryParameter("action")) {
                null -> """{"user_info":{"auth":1,"allowed_output_formats":["m3u8"]}}"""
                "get_live_categories" -> """[{"category_id":"3","category_name":"News"}]"""
                "get_live_streams" -> """[{"stream_id":17,"name":"World","category_id":"3","epg_channel_id":"world","direct_source":"https://unusable.example/private","container_extension":"mp4"}]"""
                else -> error("Unexpected action")
            }
        }
        val source = LiveTvSource("a", "Provider", LiveTvSourceType.XTREAM, "https://panel.example/sub/player_api.php", "a+b", "p/a&ss")
        val result = LiveTvPortalClient(http).load(source)
        val channel = result.channels.single()
        assertEquals(listOf("sub", "live", "a+b", "p/a&ss", "17.m3u8"), channel.streamUrl.toHttpUrl().pathSegments)
        assertEquals("m3u8", channel.streamType)
        assertEquals("News", channel.group)
        assertEquals("world", channel.epgId)
        assertEquals("a+b", result.epgUrls.single().toHttpUrl().queryParameter("username"))
        assertEquals("p/a&ss", result.epgUrls.single().toHttpUrl().queryParameter("password"))
        assertTrue(http.calls.all { it.queryParameter("password") == "p/a&ss" })
    }

    @Test fun xtreamAuthenticationFailureDoesNotReturnMisleadingEmptyLibrary() = runTest {
        val http = FakeHttp { _, _ -> """{"user_info":{"auth":0}}""" }
        val error = runCatching { LiveTvPortalClient(http).load(LiveTvSource("s", "Name", LiveTvSourceType.XTREAM, "https://x", "user", "private-password")) }.exceptionOrNull()
        assertTrue(error is LiveTvException)
        assertFalse(error.toString().contains("private-password"))
        assertEquals(1, http.calls.size)
    }

    @Test fun stalkerLoadsPagesGuideAndResolvesPlaybackWithFreshAuthorization() = runTest {
        var handshakes = 0
        val http = FakeHttp { url, headers ->
            assertEquals("/portal.php", url.encodedPath)
            assertTrue(headers.getValue("Cookie").contains("00:1A:79:00:00:01"))
            when (url.queryParameter("action")) {
                "handshake" -> """{"js":{"token":"token-${++handshakes}"}}"""
                "get_genres" -> """{"js":[{"id":"2","title":"News"}]}"""
                "get_ordered_list" -> {
                    assertEquals("Bearer token-1", headers["Authorization"])
                    val page = url.queryParameter("p")!!.toInt()
                    """{"js":{"total_items":2,"data":[{"id":"$page","name":"Channel $page","cmd":"ffmpeg http://localhost/ch/$page","tv_genre_id":"2"}]}}"""
                }
                "get_epg_info" -> """{"js":{"data":{"1":[{"name":"Morning","start_timestamp":100,"stop_timestamp":200}]}}}"""
                "create_link" -> {
                    assertEquals("Bearer token-2", headers["Authorization"])
                    assertEquals("ffmpeg http://localhost/ch/1", url.queryParameter("cmd"))
                    """{"js":{"cmd":"ffmpeg https://cdn.example/live?token=private"}}"""
                }
                else -> error("Unexpected action")
            }
        }
        val source = LiveTvSource("source", "Portal", LiveTvSourceType.STALKER, "https://portal.example/c/", macAddress = "00:1a:79:00:00:01")
        val client = LiveTvPortalClient(http)
        val result = client.load(source)
        assertEquals(2, result.channels.size)
        val first = result.channels.first()
        assertEquals("News", first.group)
        assertEquals("Morning", result.guide!!.programsByChannelId[first.id]!!.single().title)
        assertFalse(first.headers.containsKey("Authorization"))
        val prepared = client.prepare(first, source)
        assertEquals("https://cdn.example/live?token=private", prepared.streamUrl)
        assertEquals(setOf("User-Agent", "Accept", "X-User-Agent"), prepared.headers.keys)
        assertFalse(first.headers.containsKey("Cookie"))
        assertEquals(2, handshakes)
        assertFalse(prepared.toString().contains("private"))
    }

    @Test fun onlyTheMatchingOriginCanUseAnInMemoryMediaAuthorization() = runTest {
        val source = LiveTvSource("s", "Portal", LiveTvSourceType.STALKER, "https://portal.invalid/c/", macAddress = "00:00:00:00:00:00")
        val channel = LiveTvChannel("test", "Test", "", sourceId = "s",
            headers = mapOf("cOoKiE" to "old", "AUTHORIZATION" to "old"), stalkerCommand = "local")
        val destinations = listOf("https://portal.invalid:443", "https://cdn.invalid", "http://portal.invalid", "https://portal.invalid:8443")
        for ((index, destination) in destinations.withIndex()) {
            val client = LiveTvPortalClient(FakeHttp { url, _ ->
                if (url.queryParameter("action") == "handshake") """{"js":{"token":"fixture"}}"""
                else """{"js":{"url":"$destination/master.m3u8"}}"""
            })
            var authorization: PortalMediaAuthorization? = null
            val resolved = client.prepare(channel, source) { authorization = it }
            assertEquals(setOf("User-Agent", "Accept", "X-User-Agent"), resolved.headers.keys)
            assertEquals(index == 0, authorization != null)
            authorization?.let { grant ->
                val same = okhttp3.Request.Builder().url("$destination/part.ts").build()
                val allowed = grant.requestFor(same, active = true)
                assertTrue(allowed.header("Authorization") != null && allowed.header("Cookie") != null)
                val revoked = grant.requestFor(allowed, active = false)
                assertNull(revoked.header("Authorization"))
                assertNull(revoked.header("Cookie"))
                destinations.drop(1).forEach { outside ->
                    val redirected = grant.requestFor(allowed.newBuilder().url("$outside/part.ts").build(), active = true)
                    listOf("Cookie", "Authorization", "Referer").forEach { assertNull(redirected.header(it)) }
                }
            }
            val direct = client.prepare(channel.copy(stalkerCommand = null), source) { error("Unexpected grant") }
            assertEquals(resolved.headers, direct.headers)
        }
    }

    @Test fun portalTransportFollowsOnlySameOriginRedirects() = runTest {
        for (location in listOf("/resolved", "https://portal.invalid:443/resolved", "https://elsewhere.invalid/r",
                "http://portal.invalid/r", "https://portal.invalid:8443/r")) {
            val paths = mutableListOf<String>()
            // In-process response adapter: these fixture URLs never reach DNS or a socket.
            val client = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
                paths += chain.request().url.encodedPath
                val first = paths.size == 1
                okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(if (first) 302 else 200).message("fixture")
                    .apply { if (first) header("Location", location) }
                    .body(okhttp3.ResponseBody.create(null, byteArrayOf())).build()
            }.build()
            val result = runCatching { OkHttpLiveTvHttp(client).getPortal("https://portal.invalid/rpc", emptyMap(), 512) }
            if (location.endsWith("resolved")) {
                assertEquals(200, result.getOrThrow().statusCode)
                assertEquals(listOf("/rpc", "/resolved"), paths)
            } else {
                assertTrue(result.exceptionOrNull() is LiveTvException)
                assertEquals(listOf("/rpc"), paths)
                assertFalse(result.exceptionOrNull().toString().contains("invalid/r"))
            }
        }
    }

    @Test fun stalledPaginationStopsInsteadOfRepeatingForever() = runTest {
        val http = FakeHttp { url, _ -> when (url.queryParameter("action")) {
            "handshake" -> """{"js":{"token":"token"}}"""
            "get_genres" -> """{"js":[]}"""
            "get_ordered_list" -> """{"js":{"data":[{"id":"1","name":"A","cmd":"http://localhost/a"}]}}"""
            "get_epg_info" -> """{"js":{"data":{}}}"""
            else -> error("Unexpected action")
        } }
        val result = LiveTvPortalClient(http).load(LiveTvSource("s", "Portal", LiveTvSourceType.STALKER, "https://x", macAddress = "00:1A:79:00:00:01"))
        assertEquals(1, result.channels.size)
        assertEquals(2, http.calls.count { it.queryParameter("action") == "get_ordered_list" })
    }

    @Test fun malformedProviderErrorsDoNotExposeServerBodyOrCredentials() = runTest {
        val http = FakeHttp { _, _ -> "<html>private-password https://private.example</html>" }
        val error = runCatching { LiveTvPortalClient(http).load(LiveTvSource("s", "Name", LiveTvSourceType.XTREAM, "https://private.example", "u", "private-password")) }.exceptionOrNull()
        assertTrue(error is LiveTvException)
        assertFalse(error.toString().contains("private-password"))
        assertFalse(error.toString().contains("private.example"))
        assertNull(error?.cause)
    }

    @Test fun cancellationReachesTransportInsteadOfBecomingAnErrorMessage() = runTest {
        val entered = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): LiveTvHttpResponse {
                entered.complete(Unit)
                try { awaitCancellation() } finally { cancelled.complete(Unit) }
            }
        }
        val job = async { LiveTvPortalClient(http).load(LiveTvSource("s", "Name", LiveTvSourceType.M3U_URL, "https://x")) }
        entered.await()
        job.cancel()
        assertTrue(runCatching { job.await() }.exceptionOrNull() is CancellationException)
        cancelled.await()
    }
}
