package com.nuvio.tv.core.livetv

import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class LiveTvStreamingHttpTest {
    @Test fun redirectedPlaylistUsesItsFinalDirectoryForChannelsLogosAndGuide() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/list/weekly/index.m3u"))
            server.enqueue(MockResponse().setBody("""
                #EXTM3U url-tvg="../guide.xml"
                #EXTINF:-1 tvg-logo="/logos/news.png",News
                channels/news.ts|User-Agent=Fixture
                #EXTINF:-1,Unsupported transport
                udp://station.invalid/live
                #EXTINF:-1,Incomplete
            """.trimIndent()))
            val client = LiveTvPortalClient(OkHttpLiveTvHttp(OkHttpClient()))
            val result = client.load(LiveTvSource("s", "Weekly", LiveTvSourceType.M3U_URL, server.url("/original").toString()))
            val channel = result.channels.single()
            assertEquals(server.url("/list/weekly/channels/news.ts").toString(), channel.streamUrl)
            assertEquals(server.url("/logos/news.png").toString(), channel.logoUrl)
            assertEquals(listOf(server.url("/list/guide.xml").toString()), result.epgUrls)
            assertEquals("Fixture", channel.headers["User-Agent"])
            assertEquals(2, result.skippedEntries)
        }
    }

    @Test fun streamingResponseParsesWithSaxAndClosesCleanly() = runBlocking {
        MockWebServer().use { server ->
            val xml = "<tv><programme channel=\"fixture\" start=\"20261114080000 +0000\" stop=\"20261114090000 +0000\"><title>Network fixture</title></programme></tv>"
            server.enqueue(MockResponse().setBody(xml))
            val guide = OkHttpLiveTvHttp(OkHttpClient()).readStream(server.url("/guide").toString(), maxBytes = LIVE_TV_EPG_MAX_BYTES) {
                parseXmlTvStream(it)
            }
            assertEquals("Network fixture", guide.programsByChannelId["fixture"]?.single()?.title)
        }
    }

    @Test fun consumerCanReadAStreamPrefixWithoutBufferingTheResponse() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setChunkedBody("x".repeat(8192), 256))
            val first = OkHttpLiveTvHttp(OkHttpClient()).readStream(server.url("/guide").toString(), maxBytes = 1024) { it.read() }
            assertEquals('x'.code, first)
        }
    }

    @Test fun chunkedResponseStillEnforcesTheReadLimit() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setChunkedBody("x".repeat(256), 7))
            val error = runCatching {
                OkHttpLiveTvHttp(OkHttpClient()).readStream(server.url("/guide?private=secret").toString(), maxBytes = 32) {
                    it.readBytes()
                }
            }.exceptionOrNull()
            assertTrue(error is LiveTvException)
            // Coroutine stack-trace recovery may add a copy of the same sanitized exception.
            generateSequence(error) { it.cause }.take(10).forEach { cause ->
                assertTrue(cause is LiveTvException)
                assertFalse(cause.toString().contains("secret"))
                assertFalse(cause.toString().contains("/guide"))
            }
        }
    }

    @Test fun cancellationClosesAnOutstandingStreamingCall() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val client = OkHttpClient()
            val request = async {
                OkHttpLiveTvHttp(client).readStream(server.url("/guide").toString()) { it.read() }
            }
            // Dispatch the coroutine before waiting for the server's request queue.
            kotlinx.coroutines.yield()
            assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            request.cancelAndJoin()
            assertTrue(request.isCancelled)
        }
    }
}
