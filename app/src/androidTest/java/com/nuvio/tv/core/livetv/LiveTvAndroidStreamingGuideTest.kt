package com.nuvio.tv.core.livetv

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test
import org.junit.Assume.assumeTrue
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LiveTvAndroidStreamingGuideTest {
    @Test fun optionalLoopbackFixtureExercisesTheFullRepositoryRefresh() = runBlocking {
        val url = InstrumentationRegistry.getArguments().getString("liveTvFixtureUrl").orEmpty()
        assumeTrue("Requires an explicitly supplied local fixture", url.isNotBlank())
        require(java.net.URI(url).host in setOf("127.0.0.1", "10.0.2.2", "localhost"))
        val fixtureSettings = LiveTvSettings(sources = listOf(LiveTvSource("fixture", "Fixture", LiveTvSourceType.M3U_URL, url)))
        val storage = object : LiveTvStorage {
            override val resetVersion = MutableStateFlow(0L)
            override fun read(profileId: Int) = fixtureSettings
            override fun write(profileId: Int, settings: LiveTvSettings, expectedResetVersion: Long) = Unit
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val repository = LiveTvRepository(MutableStateFlow(1), storage, OkHttpLiveTvHttp(OkHttpClient()), { error("No files") }, scope)
            val state = withTimeout(20_000) {
                repository.state.first { it.ready && !it.refreshing && it.channels.isNotEmpty() }
            }
            assertTrue("Playlist source failed", state.failedSourceIds.isEmpty())
            assertFalse("Fixture guide refresh failed", state.guideFailed)
            assertTrue("Fixture guide has no matched programmes", state.programs.values.sumOf { it.size } > 0)
        } finally {
            scope.cancel()
        }
    }

    @Test fun nativeHttpStreamFeedsSaxWithoutBufferingOrLeakingTheResponse() = runBlocking {
        val xml = "<tv><channel id=\"fixture\"><display-name>Fixture</display-name></channel>" +
            "<programme channel=\"fixture\" start=\"20261114080000 +0000\" stop=\"20261114090000 +0000\">" +
            "<title>Network fixture</title></programme></tv>"
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 10_000
            val responder = thread(isDaemon = true, name = "xmltv-native-test") {
                server.accept().use { socket ->
                    val request = socket.getInputStream().bufferedReader()
                    while (request.readLine()?.takeIf(String::isNotEmpty) != null) Unit
                    val bytes = xml.toByteArray()
                    val output = socket.getOutputStream()
                    output.write(("HTTP/1.1 200 OK\r\nContent-Type: application/xml\r\n" +
                        "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray())
                    output.write(bytes)
                    output.flush()
                }
            }
            val context = currentCoroutineContext()
            val channel = LiveTvChannel("selected", "Fixture", "http://fixture/video", epgId = "fixture")
            val guide = OkHttpLiveTvHttp(OkHttpClient()).readStream("http://127.0.0.1:${server.localPort}/guide.xml",
                maxBytes = LIVE_TV_EPG_MAX_BYTES) {
                parseXmlTvStream(it, channels = listOf(channel), checkCancelled = { context.ensureActive() })
            }
            assertEquals("Network fixture", matchEpgToChannels(guide, listOf(channel))[channel.id]?.single()?.title)
            responder.join(5_000)
            assertFalse(responder.isAlive)
        }
    }

    @Test fun nativeStreamingParserSkipsProviderWideDataAndRetainsFuzzyMatchedChannel() {
        val header = "<tv><channel id=\"irrelevant\"><display-name>Other</display-name></channel>" +
            "<channel id=\"world.us\"><display-name>World News HD</display-name></channel>"
        val repeated = "<programme channel=\"irrelevant\" start=\"20261114080000 +0000\" stop=\"20261114090000 +0000\">" +
            "<title>Other</title><desc>${"x".repeat(200)}</desc></programme>"
        val tail = "<programme channel=\"world.us\" start=\"20261114080000 +0000\" stop=\"20261114090000 +0000\">" +
            "<title>Selected news</title></programme></tv>"
        val chunks = arrayOf(header.toByteArray(), repeated.toByteArray(), tail.toByteArray())
        val repetitions = 110_000
        val size = chunks[0].size.toLong() + chunks[1].size.toLong() * repetitions + chunks[2].size
        assertTrue(size > LIVE_TV_MAX_BYTES)
        val input = object : InputStream() {
            var part = 0
            var iteration = 0
            var offset = 0
            override fun read(): Int {
                val byte = ByteArray(1)
                return if (read(byte, 0, 1) < 0) -1 else byte[0].toInt() and 0xff
            }
            override fun read(buffer: ByteArray, start: Int, length: Int): Int {
                if (length == 0) return 0
                var copied = 0
                while (copied < length && part < chunks.size) {
                    val chunk = chunks[part]
                    val count = minOf(length - copied, chunk.size - offset)
                    chunk.copyInto(buffer, start + copied, offset, offset + count)
                    offset += count
                    copied += count
                    if (offset == chunk.size) {
                        offset = 0
                        if (part != 1 || ++iteration >= repetitions) part++
                    }
                }
                return if (copied == 0) -1 else copied
            }
        }
        val channel = LiveTvChannel("selected", "World News [East] {HD}", "http://fixture/video")
        val guide = parseXmlTvStream(input, channels = listOf(channel))
        assertEquals(setOf("world.us"), guide.programsByChannelId.keys)
        assertEquals(1, guide.programsByChannelId.values.sumOf { it.size })
        assertEquals("Selected news", matchEpgToChannels(guide, listOf(channel))[channel.id]?.single()?.title)
    }
}
