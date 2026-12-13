package com.nuvio.tv.core.player

import com.nuvio.tv.data.repository.supportsSubtitleRequest
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonResource
import com.nuvio.tv.domain.model.Subtitle
import com.nuvio.tv.ui.screens.player.PlayerRuntimeController
import com.nuvio.tv.ui.screens.player.PlayerUiState
import com.nuvio.tv.ui.screens.player.fetchAddonSubtitlesNow
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class SubtitleMediaProbeTest {
    private val addon = Addon("fixture", "Fixture", version = "1", description = null, logo = null,
        baseUrl = "https://fixture.invalid", catalogs = emptyList(), types = emptyList(),
        resources = listOf(AddonResource("Subtitle", listOf("series"), listOf("tt"))))

    @Test fun eligibleProviderUsesEnabledResourceTypeAndPrefix() {
        assertTrue(addon.supportsSubtitleRequest("tv", "tt1"))
        assertFalse(addon.supportsSubtitleRequest("movie", "tt1"))
        assertFalse(addon.supportsSubtitleRequest("series", "other:1"))
        assertFalse(addon.copy(enabled = false).supportsSubtitleRequest("series", "tt1"))
        val universal = addon.copy(resources = listOf(AddonResource("subtitles", emptyList(), null)))
        assertTrue(universal.supportsSubtitleRequest("movie", "other:1"))
        assertFalse(universal.copy(idPrefixes = listOf("tt")).supportsSubtitleRequest("series", "other:1"))
        assertFalse(addon.copy(resources = listOf(AddonResource("stream", emptyList(), null))).supportsSubtitleRequest("series", "tt1"))
    }

    @Test fun knownSizeAndAdaptiveSourcesNeverProbeWithoutSubtitleProvider() = runBlocking {
        MockWebServer().use { server ->
            val url = server.url("/media").toString()
            val client = OkHttpClient()
            assertNull(OpenSubtitlesHasher.inspect(url, emptyMap(), false, 200000L, "video/mp4", client))
            assertNull(OpenSubtitlesHasher.inspect(url, emptyMap(), false, null, "application/x-mpegURL", client))
            assertNull(OpenSubtitlesHasher.inspect(url, emptyMap(), true, null, "application/dash+xml", client))
            assertEquals(0, server.requestCount)
        }
    }

    @Test fun realFetchKeepsPreferredEmbeddedSidecarsWithOnlyACatalogAddon() = runBlocking {
        MockWebServer().use { server ->
            val controller = mockk<PlayerRuntimeController>(relaxed = true)
            val english = Subtitle("1", "https://fixture.invalid/en.vtt", "eng", "Source", null, true)
            val french = english.copy(id = "2", url = "https://fixture.invalid/fr.vtt", lang = "fra")
            val initial = PlayerUiState()
            val ui = MutableStateFlow(initial.copy(subtitleStyle = initial.subtitleStyle.copy(
                showOnlyPreferredLanguages = true, preferredLanguage = "en", secondaryPreferredLanguage = null)))
            every { controller._uiState } returns ui
            every { controller.contentType } returns "series"
            every { controller.contentId } returns "tt1"
            every { controller.currentVideoId } returns "tt1:1:1"
            every { controller.currentStreamUrl } returns server.url("/media").toString()
            every { controller.currentVideoSize } returns 200000L
            every { controller.currentVideoHash } returns null
            every { controller.addonRepository.getInstalledAddons() } returns flowOf(listOf(
                addon.copy(resources = listOf(AddonResource("catalog", emptyList(), null)))))
            every { controller.streamSubtitles } returns listOf(english, french)
            assertEquals(listOf(english), controller.fetchAddonSubtitlesNow())
            assertEquals(listOf("Fixture"), ui.value.installedSubtitleAddonOrder)
            assertEquals(0, server.requestCount)
        }
    }

    @Test fun unknownProgressiveSizeWithoutProviderNeedsOnlyOneHead() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(206)
                .addHeader("Content-Length", "1").addHeader("Content-Range", "bytes 0-0/200000"))
            val result = OpenSubtitlesHasher.inspect(server.url("/media").toString(), emptyMap(), false, null, null, OkHttpClient())
            assertEquals(OpenSubtitlesHasher.Result(null, 200000), result)
            assertEquals("HEAD", server.takeRequest().method)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun encodedPartialOrOpaqueManifestResponsesNeverBecomeWholeFileSizes() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(206).addHeader("Content-Length", "7"))
            server.enqueue(MockResponse().addHeader("Content-Encoding", "gzip").addHeader("Content-Length", "7"))
            server.enqueue(MockResponse().addHeader("Content-Type", "application/vnd.apple.mpegurl").addHeader("Content-Length", "250000"))
            val url = server.url("/opaque").toString()
            val client = OkHttpClient()
            repeat(3) { assertNull(OpenSubtitlesHasher.inspect(url, emptyMap(), false, null, null, client)) }
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun applicableProviderGetsOriginalHashAndBothRanges() = runBlocking {
        MockWebServer().use { server ->
            val size = 196608
            server.enqueue(MockResponse().addHeader("Content-Length", size))
            repeat(2) { server.enqueue(MockResponse().setResponseCode(206).setBody(Buffer().write(ByteArray(65536)))) }
            val result = OpenSubtitlesHasher.inspect(server.url("/file").toString(), emptyMap(),
                addon.supportsSubtitleRequest("series", "tt1"), null, "video/mp4", OkHttpClient())
            assertEquals(OpenSubtitlesHasher.Result("0000000000030000", size.toLong()), result)
            assertEquals("HEAD", server.takeRequest().method)
            assertEquals("bytes=0-65535", server.takeRequest().getHeader("Range"))
            assertEquals("bytes=131072-196607", server.takeRequest().getHeader("Range"))
            assertEquals(3, server.requestCount)
        }
    }
}
