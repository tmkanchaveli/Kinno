package com.nuvio.tv.ui.screens.player

import androidx.media3.common.MimeTypes
import com.nuvio.tv.domain.model.ProxyHeaders
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.*
import org.junit.Test

class PlayerSourceTransportTest {
    private val hash = "AB".repeat(20)

    @Test fun resolvedDebridHttpTorrentAndServerStartWithOnlyTheirOwnTransportFields() {
        val args = mockk<PlayerNavigationArgs>(relaxed = true) {
            every { streamUrl } returns "HTTPS://fixture.invalid/watch"
            every { infoHash } returns hash
            every { fileIdx } returns 1
            every { filename } returns "movie.mp4"
            every { headersJson } returns null
        }
        val initial = PlayerSourceTransport.initial(args)
        assertNull(initialTorrentHash(hash, initial.url))
        assertEquals(MimeTypes.VIDEO_MP4, initial.mimeType)
        assertEquals("${hash.lowercase()}:1", initial.cacheKey)
        val hints = StreamBehaviorHints(null, null, null, ProxyHeaders(
            mapOf("X-Movie" to "primary"), mapOf("Content-Type" to MimeTypes.APPLICATION_M3U8)
        ))
        val stream = Stream("Movie", null, null, "https://fixture.invalid/play", null, null, null, null, hints, "Local", null)
        val http = PlayerSourceTransport.selected(stream, stream.url!!)
        val torrent = PlayerSourceTransport.torrent(TorrentPlaybackRequest(hash, 3, "pack/episode.mkv", null), "http://127.0.0.1/stream")
        val server = PlayerSourceTransport.server("https://server.invalid/segment.mpd", mapOf("X-Server" to "session"))
        val state = PlayerTransportState(initial)
        for ((from, next) in listOf(http to torrent, torrent to server, server to http, http to server, server to torrent, torrent to http)) {
            state.replace(from)
            val oldOwner = state.owner
            state.replace(next)
            assertFalse(state.amend(oldOwner) { it.withProbedMime(MimeTypes.APPLICATION_SS) })
            assertSame(next, state.current)
        }
        assertEquals(mapOf("X-Movie" to "primary"), http.requestHeaders)
        assertEquals(mapOf("Content-Type" to MimeTypes.APPLICATION_M3U8), http.responseHeaders)
        assertEquals(MimeTypes.APPLICATION_M3U8, http.mimeType)
        assertNull(http.cacheKey)
        assertEquals(emptyMap<String, String>(), torrent.requestHeaders)
        assertEquals(emptyMap<String, String>(), torrent.responseHeaders)
        assertEquals("pack/episode.mkv", torrent.filename)
        assertEquals("${hash.lowercase()}:3", torrent.cacheKey)
        assertEquals(MimeTypes.VIDEO_MATROSKA, torrent.mimeType)
        assertEquals(mapOf("X-Server" to "session"), server.requestHeaders)
        assertEquals(emptyMap<String, String>(), server.responseHeaders)
        assertNull(server.filename)
        assertNull(server.cacheKey)
        assertEquals(MimeTypes.APPLICATION_MPD, server.mimeType)
        assertNull(torrentFileCacheKey(hash, -1))
        assertNull(torrentFileCacheKey(" ", 1))
        assertFalse(http.toString().contains("primary"))
    }

    @Test fun oldProbeAndRedirectCannotAffectAReselectedIdenticalDelivery() {
        val source = PlayerSourceTransport.server("https://fixture.invalid/file", emptyMap())
        val state = PlayerTransportState(source)
        val old = state.owner
        assertTrue(state.amend(old) { it.withProbedMime(MimeTypes.VIDEO_MP4) })
        state.observeRedirect(old, "https://fixture.invalid/status_videos/notice.mp4")
        assertTrue(state.providerStatusVideo)
        state.replace(source)
        state.observeRedirect(old, "https://fixture.invalid/status_videos/notice.mp4")
        assertFalse(state.providerStatusVideo)
        assertFalse(state.amend(old) { it.withProbedMime(MimeTypes.APPLICATION_M3U8) })
        assertNull(state.current.mimeType)
    }
}
