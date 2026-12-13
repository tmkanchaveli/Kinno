package com.nuvio.tv.core.livetv

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LiveTvAndroidGuideTest {
    @Test fun nativeXmlParserAndAndroidRegexMatchGuideToPlaylist() {
        val channels = parseM3uPlaylist("""
            #EXTM3U
            #EXTINF:-1 tvg-id="fixture.cinema",Playback check
            http://127.0.0.1/test.mp4
            #EXTINF:-1,World News [East] {HD}
            http://127.0.0.1/news.mp4
        """.trimIndent(), "fixture")
        val guide = parseXmlTv("""
            <?xml version="1.0"?>
            <!DOCTYPE tv SYSTEM "http://127.0.0.1:1/must-not-fetch.dtd">
            <tv>
              <channel id="fixture.cinema"><display-name>Playback check</display-name></channel>
              <channel id="news"><display-name>World News HD</display-name></channel>
              <programme channel="fixture.cinema" start="20261114180000 +0000" stop="20261114190000 +0000"><title>Local &amp; safe</title></programme>
              <programme channel="news" start="20261114180000 +0000" stop="20261114190000 +0000"><title>News</title></programme>
            </tv>
        """.trimIndent())
        val matches = matchEpgToChannels(guide, channels)
        assertEquals(2, matches.size)
        assertEquals("Local & safe", matches.getValue(channels[0].id).single().title)
        assertEquals("News", matches.getValue(channels[1].id).single().title)
    }
}
