package com.nuvio.tv.ui.screens.player

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class HlsSeekImageIndexTest {
    private val base = "https://media.example/catalog/thumbnails.m3u8".toHttpUrl()
    private fun images(vararg lines: String) =
        (listOf("#EXTM3U", "#EXT-X-IMAGES-ONLY", "#EXT-X-TARGETDURATION:30") + lines + "#EXT-X-ENDLIST").joinToString("\n")

    @Test fun tilesUseFractionalDurationsRepeatTheLastAndHonorPartialFinalSheets() {
        val index = requireNotNull(HlsSeekImageIndex.parse(base, images(
            "#EXTINF:14.5,", "#EXT-X-TILES:RESOLUTION=160x90,LAYOUT=2x2,DURATION=3.003", "s0.jpg",
            "#EXTINF:6.006,", "#EXT-X-TILES:RESOLUTION=160x90,LAYOUT=2x2,DURATION=3.003", "s1.jpg",
        )))
        val a = SeekImageTile(base.resolve("s0.jpg")!!, 0, 0, 160, 90)
        val b = a.copy(url = base.resolve("s1.jpg")!!)
        assertEquals(a, index.tileAt(3002))
        assertEquals(a.copy(x = 160), index.tileAt(3003))
        assertEquals(a.copy(y = 90), index.tileAt(6006))
        assertEquals(a.copy(x = 160, y = 90), index.tileAt(14499))
        assertEquals(b, index.tileAt(14500))
        assertEquals(b.copy(x = 160), index.tileAt(20506))
        assertNull(index.tileAt(20507))
        assertNull(index.tileAt(-1))
    }

    @Test fun gapsAndUnsupportedSegmentsKeepFollowingImagesAligned() {
        val index = requireNotNull(HlsSeekImageIndex.parse(base, images(
            "#EXTINF:3,", "#EXT-X-GAP", "missing.jpg",
            "#EXTINF:3,", "#EXT-X-TILES:LAYOUT=0x8", "malformed.jpg",
            "#EXTINF:3,", "#EXT-X-BYTERANGE:12@0", "range.jpg",
            "#EXT-X-KEY:METHOD=AES-128,URI=\"key\"", "#EXTINF:3,", "protected.jpg",
            "#EXT-X-KEY:METHOD=NONE", "#EXTINF:3,", "../good.jpg",
        )))
        for (pos in listOf(1L, 3000L, 6000L, 9000L)) assertNull(index.tileAt(pos))
        assertEquals("https://media.example/good.jpg", index.tileAt(12000)?.url.toString())
        assertNull(HlsSeekImageIndex.parse(base, images("#EXTINF:3,", "a.jpg").substringBefore("#EXT-X-ENDLIST")))
    }

    @Test fun discoversOnlyAnAdvertisedJpegRenditionAtTheAppropriateSize() {
        val master = """
            #EXTM3U
            #EXT-X-I-FRAME-STREAM-INF:BANDWIDTH=20000,URI="video.m3u8"
            #EXT-X-IMAGE-STREAM-INF:BANDWIDTH=70,RESOLUTION=240x135,CODECS="avif",URI="other.m3u8"
            #EXT-X-IMAGE-STREAM-INF:BANDWIDTH=50,RESOLUTION=640x360,CODECS="jpeg",URI="large.m3u8"
            #EXT-X-IMAGE-STREAM-INF:BANDWIDTH=20,RESOLUTION=240x135,CODECS="jpeg",URI="small.m3u8?tag=a,b"
        """.trimIndent()
        assertEquals(base.resolve("small.m3u8?tag=a,b"), HlsSeekImageIndex.rendition(base, master))
        assertNull(HlsSeekImageIndex.rendition(base, "#EXTM3U\n#EXTINF:3,\nmovie.ts"))
        assertNull(PlayerSeekArtworkSession.forStream("https://server.example/movie.mkv", emptyMap()))
        assertNotNull(PlayerSeekArtworkSession.forStream("https://server.example/play", emptyMap(), isHls = true))
    }

    @Test fun publicCdnGetsNoSourceCredentialsAndRevisitingASheetUsesMemory() = runBlocking {
        MockWebServer().use { origin -> MockWebServer().use { cdn ->
            val playlist = cdn.url("/tiles/images.m3u8")
            origin.enqueue(MockResponse().setBody("#EXTM3U\n#EXT-X-IMAGE-STREAM-INF:CODECS=\"jpeg\",URI=\"thumbs.m3u8\""))
            origin.enqueue(MockResponse().setResponseCode(302).setHeader("Location", playlist.toString()))
            cdn.enqueue(MockResponse().setBody(images("#EXTINF:20,", "sheet.jpg")))
            cdn.enqueue(MockResponse().setBody(Buffer().write(byteArrayOf(-1, -40, -1, 1))))
            val session = requireNotNull(PlayerSeekArtworkSession.forStream(origin.url("/movie.m3u8").toString(),
                mapOf("X-Test-Auth" to "test-only", "Cookie" to "fixture")))
            val tile = requireNotNull(session.loadIndex()?.tileAt(12000))
            val bytes = requireNotNull(session.loadSheet(tile.url))
            assertSame(bytes, session.loadSheet(tile.url))
            assertEquals(2, origin.requestCount)
            assertEquals(2, cdn.requestCount)
            repeat(2) { assertEquals("test-only", origin.takeRequest().getHeader("X-Test-Auth")) }
            repeat(2) {
                val request = cdn.takeRequest()
                assertNull(request.getHeader("Cookie"))
                assertNull(request.getHeader("X-Test-Auth"))
            }
            assertEquals(cdn.url("/tiles/sheet.jpg"), tile.url)
        } }
    }

    @Test fun explicitServerImagePlaylistsCannotRedirectCredentialedTilesOffOrigin() = runBlocking {
        MockWebServer().use { server -> MockWebServer().use { foreign ->
            val track = server.url("/selected-version/tiles.m3u8").toString()
            server.enqueue(MockResponse().setBody(images("#EXTINF:20,", "0.jpg?api_key=test-only")))
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", foreign.url("/0.jpg?api_key=test-only").toString()))
            val session = requireNotNull(PlayerSeekArtworkSession.forStream("https://stream.example/movie.mkv",
                mapOf("Authorization" to "fixture"), imagePlaylistUrl = track))
            val tile = requireNotNull(session.loadIndex()?.tileAt(0))
            assertNull(session.loadSheet(tile.url))
            assertEquals(0, foreign.requestCount)
            assertEquals("/selected-version/tiles.m3u8", server.takeRequest().path)
            assertEquals("fixture", server.takeRequest().getHeader("Authorization"))
        } }
    }

    @Test fun closedPlaylistSocketIsRecoveredAndIndexSurvivesRepeatedBrowsing() = runBlocking {
        MockWebServer().use { server ->
            val master = "#EXTM3U\r\n#EXT-X-IMAGE-STREAM-INF:BANDWIDTH=8000,RESOLUTION=160x90,CODECS=\"jpeg\",URI=\"images.m3u8\"\r\n"
            server.enqueue(MockResponse().setStatus("HTTP/1.0 200 OK")
                .setBody(master).setSocketPolicy(SocketPolicy.DISCONNECT_AT_END))
            server.enqueue(MockResponse().setBody(images("#EXTINF:10,", "a.jpg")))
            val session = requireNotNull(PlayerSeekArtworkSession.forStream(server.url("/movie.m3u8").toString(), emptyMap()))
            val index = requireNotNull(session.loadIndex())
            assertEquals(server.url("/a.jpg"), index.tileAt(5000)?.url)
            session.releaseSheet()
            assertSame(index, session.loadIndex())
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun imageLessMasterIsProbedOnceButAFailedRequestCanRecover() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(MockResponse().setBody("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1000000\nvideo.m3u8"))
            val session = requireNotNull(PlayerSeekArtworkSession.forStream(server.url("/movie.m3u8").toString(), emptyMap()))
            assertNull(session.loadIndex())
            assertNull(session.loadIndex())
            assertNull(session.loadIndex())
            assertEquals(2, server.requestCount)
        }
    }
}
