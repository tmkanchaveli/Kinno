/* Header cases adapted from luqmanfadlli/NuvioMobile-Enhanced (GPL-3.0),
 * commit 30da4fe36902b014416bede9d0c7e986d28cfb06; additional native TV tests. */
package com.nuvio.tv.core.livetv

import org.junit.Assert.*
import org.junit.Test

class LiveTvM3uTest {
    @Test fun remoteReferencesUseHttpOnlyAndLocalFilesNeverGuessAnOrigin() {
        val content = """
            #EXTM3U
            #EXTINF:-1,Shared transport
            https://example.test/absolute.ts
            #EXTINF:-1,Relative transport
            ../relative.ts
            #EXTINF:-1,Invalid transport
            file:///unavailable.ts
        """.trimIndent()
        val local = parseM3uSource(content, "s")
        assertEquals(listOf("https://example.test/absolute.ts"), local.channels.map { it.streamUrl })
        assertEquals(2, local.skippedEntries)
        val remote = parseM3uSource(content, "s", playlistUrl = "https://example.test/lists/channels.m3u?listing=1")
        assertEquals(listOf("https://example.test/absolute.ts", "https://example.test/relative.ts"), remote.channels.map { it.streamUrl })
        assertEquals(1, remote.skippedEntries)
        assertTrue(parseM3uSource("Temporary error", "s", playlistUrl = "https://example.test/channels.m3u").channels.isEmpty())
    }

    @Test fun remoteHlsManifestIsOnePlayableStationRatherThanAListOfSegments() {
        val url = "https://example.test/station/live.m3u8"
        val result = parseM3uSource("#EXTM3U\n#EXT-X-TARGETDURATION:10\n#EXTINF:10,\npart.ts", "s", "News", url,
            finalUrl = "https://example.test/temporary/today.m3u8")
        assertEquals("News", result.channels.single().name)
        assertEquals("hls", result.channels.single().streamType)
        assertEquals(url, result.channels.single().streamUrl)
        assertEquals(0, result.skippedEntries)
    }

    @Test fun sharedUrlsUseEffectiveHeadersAndPreserveStationBookmarks() {
        fun entry(station: String, token: String, header: String = "X-Station") =
            "#EXTINF:-1 tvg-id=\"1\",News\nhttps://stream.example/mux?sig=$token|$header=$station\n"
        val old = parseM3uPlaylist(entry("east", "first"), "source").single()
        val variants = parseM3uPlaylist(entry("west", "next") + entry("east", "next") + entry("east", "next", "x-station"), "source")
        assertEquals(2, variants.size)
        assertEquals(2, variants.map { it.id }.distinct().size)
        val fresh = parseM3uPlaylist(entry("east", "last") + entry("west", "last"), "source")
        assertEquals(variants.map { it.id }.reversed(), fresh.map { it.id })
        assertEquals(mapOf(old.id to fresh.first().id), m3uBookmarkAliases("source", setOf(old.id), listOf(old), fresh))
        val ambiguous = liveTvChannelId("source", "m3u", fresh.first().streamUrl)
        assertTrue(m3uBookmarkAliases("source", setOf(ambiguous), emptyList(), fresh).isEmpty())
        val originalPair = parseM3uPlaylist(entry("east", "a") + entry("east", "b"), "source")
        val withThird = parseM3uPlaylist(entry("east", "a") + entry("east", "b") + entry("west", "a"), "source")
        val aliases = m3uBookmarkAliases("source", originalPair.mapTo(mutableSetOf()) { it.id }, originalPair, withThird)
        assertEquals(originalPair.map { it.id }.zip(withThird.take(2).map { it.id }).toMap(), aliases)
        val remaining = parseM3uPlaylist(entry("west", "later"), "source").single()
        assertEquals(mapOf(fresh.last().id to remaining.id),
            m3uBookmarkAliases("source", fresh.mapTo(mutableSetOf()) { it.id }, fresh, listOf(remaining)))
    }

    @Test fun signedPlaybackRotationKeepsDistinctVariantsAndSourceBoundaries() {
        fun stations(source: String, token: String) = parseM3uPlaylist("""
            #EXTM3U
            #EXTINF:-1 tvg-id="abc",News
            https://stream.example/live?quality=hd&sig=$token
            #EXTINF:-1 tvg-id="abc",News
            https://stream.example/live?quality=sd&sig=$token
        """.trimIndent(), source)
        fun numberedName(path: String) = parseM3uPlaylist("#EXTINF:-1,Channel 4\nhttps://stream.example/$path", "one").single().id
        assertEquals(numberedName("old-location"), numberedName("new-location"))
        val first = stations("one", "before")
        val second = stations("one", "after")
        assertEquals(2, first.map { it.id }.distinct().size)
        assertEquals(first.map { it.id }, second.map { it.id })
        assertNotEquals(first.first().streamUrl, second.first().streamUrl)
        assertNotEquals(first.first().id, stations("two", "after").first().id)
        val legacy = liveTvChannelId("one", "m3u", second.first().streamUrl)
        assertEquals(mapOf(legacy to second.first().id), m3uBookmarkAliases("one", setOf(legacy), emptyList(), second))
    }

    @Test fun parsesQuotedMetadataAndGuideAliases() {
        val content = "\uFEFF" + """
            #EXTM3U url-tvg="https://guide.example/a.xml, https://guide.example/b.xml.gz" x-tvg-url='https://guide.example/a.xml'
            #EXTINF:-1 tvg-id="news.us" tvg-logo="https://img.example/a,b.png" group-title="News, World",World News
            https://stream.example/1.ts
        """.trimIndent()
        val channel = parseM3uPlaylist(content, "source").single()
        assertEquals("World News", channel.name)
        assertEquals("News, World", channel.group)
        assertEquals("https://img.example/a,b.png", channel.logoUrl)
        assertEquals("news.us", channel.epgId)
        assertEquals(listOf("https://guide.example/a.xml", "https://guide.example/b.xml.gz"), detectM3uEpgUrls(content))
        assertEquals(mapOf("User-Agent" to LIVE_TV_STREAM_USER_AGENT), channel.headers)
    }

    @Test fun headerPrecedenceAndMimeApplyOnlyToTheFollowingStream() {
        val channels = parseM3uPlaylist("""
            #EXTM3U
            #EXTINF:-1 http-user-agent="Metadata Agent",First
            #EXTVLCOPT:http-user-agent=VLC override
            #EXTVLCOPT:http-referrer=https://ref.example/
            #EXTHTTP:{"origin":"https://origin.example","Cookie":"session=test"}
            #KODIPROP:inputstream.adaptive.manifest_type=mpd
            #KODIPROP:inputstream.adaptive.stream_headers=User-Agent=Kodi%20Agent&X-Test=one%2Btwo
            https://stream.example/first.mpd|user-agent=URL%20Agent&Authorization=Bearer%20token
            #EXTINF:-1,Second
            https://stream.example/second.ts
        """.trimIndent(), "s")
        assertEquals("https://stream.example/first.mpd", channels[0].streamUrl)
        assertEquals("URL Agent", channels[0].headers["User-Agent"])
        assertEquals("https://ref.example/", channels[0].headers["Referer"])
        assertEquals("https://origin.example", channels[0].headers["Origin"])
        assertEquals("one+two", channels[0].headers["X-Test"])
        assertEquals("Bearer token", channels[0].headers["Authorization"])
        assertEquals("dash", channels[0].streamType)
        assertEquals(mapOf("User-Agent" to LIVE_TV_STREAM_USER_AGENT), channels[1].headers)
        assertNull(channels[1].streamType)
    }

    @Test fun malformedEntryDoesNotPassHeadersToTheNextEntry() {
        val channel = parseM3uPlaylist("""
            #EXTM3U
            #EXTINF:-1,Broken
            #EXTVLCOPT:http-cookie=private
            #EXTINF:-1 tvg-name='Fallback Name'
            https://stream.example/valid
        """.trimIndent(), "s").single()
        assertEquals("Fallback Name", channel.name)
        assertFalse(channel.headers.containsKey("Cookie"))
    }

    @Test fun idsAreStableAcrossReorderingAndSeparateSources() {
        val first = "#EXTM3U\n#EXTINF:-1,A\nhttps://example.test/a\n#EXTINF:-1,B\nhttps://example.test/b"
        val reordered = "#EXTM3U\n#EXTINF:-1,B\nhttps://example.test/b\n#EXTINF:-1,A\nhttps://example.test/a"
        assertEquals(parseM3uPlaylist(first, "one")[0].id, parseM3uPlaylist(reordered, "one")[1].id)
        assertNotEquals(parseM3uPlaylist(first, "one")[0].id, parseM3uPlaylist(first, "two")[0].id)
    }

    @Test fun ignoresHeaderInjectionAndDeduplicatesStreams() {
        val channels = parseM3uPlaylist("""
            #EXTM3U
            #EXTINF:-1,A
            https://example.test/a|Cookie=ok%0D%0AX-Injected%3Ayes&Bad%20Name=value
            #EXTINF:-1,Again
            https://example.test/a
        """.trimIndent(), "s")
        assertEquals(1, channels.size)
        assertEquals(mapOf("User-Agent" to LIVE_TV_STREAM_USER_AGENT), channels.single().headers)
    }

    @Test fun connectionModelsDoNotPrintCredentials() {
        val secret = "do-not-log-secret"
        val source = LiveTvSource(secret, secret, LiveTvSourceType.XTREAM, "https://x/$secret", secret, secret)
        val channel = LiveTvChannel(secret, secret, "https://x/$secret", headers = mapOf("Authorization" to secret), stalkerCommand = secret)
        val epg = LiveTvEpgSource(secret, secret, "https://x/$secret")
        assertFalse(source.toString().contains(secret))
        assertFalse(channel.toString().contains(secret))
        assertFalse(epg.toString().contains(secret))
        assertFalse(LiveTvSourceResult(listOf(channel), listOf("https://x/$secret")).toString().contains(secret))
    }
}
