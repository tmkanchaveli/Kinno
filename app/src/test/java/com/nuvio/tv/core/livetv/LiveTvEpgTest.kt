/* Native TV regression tests for the XMLTV behavior adapted from
 * luqmanfadlli/NuvioMobile-Enhanced (GPL-3.0), commit 30da4fe36902b014416bede9d0c7e986d28cfb06. */
package com.nuvio.tv.core.livetv

import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.zip.GZIPOutputStream
import org.junit.Assert.*
import org.junit.Test

class LiveTvEpgTest {
    @Test fun acceptsStandardXmlTvDoctypeWithoutFetchingExternalDtd() {
        val guide = parseXmlTv("""
            <?xml version="1.0"?>
            <!DOCTYPE tv SYSTEM "http://127.0.0.1:1/must-not-be-requested.dtd">
            <tv><programme channel="news" start="20261114080000 +0000" stop="20261114090000 +0000"><title>News &amp; Weather</title></programme></tv>
        """.trimIndent())
        assertEquals("News & Weather", guide.programsByChannelId.getValue("news").single().title)
    }

    @Test fun programmeArtworkUsesOnlyProgrammeHttpIcons() {
        val guide = parseXmlTv("""
            <tv>
              <channel id="news"><icon src="https://images.example/channel.png"/></channel>
              <programme channel="news" start="20261114080000 +0000" stop="20261114090000 +0000"><title>First</title><icon src="https://images.example/show.jpg"/></programme>
              <programme channel="news" start="20261114090000 +0000" stop="20261114100000 +0000"><title>Second</title><icon src="file:///private/image.jpg"/></programme>
            </tv>
        """.trimIndent())
        val programs = guide.programsByChannelId.getValue("news")
        assertEquals("https://images.example/show.jpg", programs[0].imageUrl)
        assertNull(programs[1].imageUrl)
    }

    @Test fun timestampOffsetsAreExplicitAndInvalidDatesAreRejected() {
        val expected = Instant.parse("2026-11-14T08:30:00Z").toEpochMilli()
        assertEquals(expected, parseXmlTvTime("20261114123000 +0400"))
        assertEquals(expected, parseXmlTvTime("20261114033000 -05:00"))
        assertEquals(expected, parseXmlTvTime("202611140830"))
        assertNull(parseXmlTvTime("20260230083000 +0000"))
        assertNull(parseXmlTvTime("20261114083000 +2500"))
        assertNull(parseXmlTvTime("20261114083000 invalid"))
    }

    @Test fun parsesEntitiesCdataAndInfersMissingStopFromNextProgram() {
        val guide = parseXmlTv("""
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <channel id="news.us"><display-name>US: World News HD</display-name></channel>
              <programme channel="news.us" start="20261114080000 +0000"><title>News &amp; Weather</title><desc><![CDATA[Headlines <today>]]></desc><category>News</category></programme>
              <programme channel="news.us" start="20261114090000 +0000" stop="20261114100000 +0000"><title>Next</title></programme>
            </tv>
        """.trimIndent())
        val programs = guide.programsByChannelId.getValue("news.us")
        assertEquals(2, programs.size)
        assertEquals("News & Weather", programs[0].title)
        assertEquals("Headlines <today>", programs[0].description)
        assertEquals(programs[1].startMillis, programs[0].endMillis)
        val idChannel = LiveTvChannel("id1", "Different", "https://x", epgId = " NEWS.US ")
        val nameChannel = LiveTvChannel("id2", "World News UHD", "https://y")
        val matches = matchEpgToChannels(guide, listOf(idChannel, nameChannel))
        assertEquals(programs, matches["id1"])
        assertEquals(programs, matches["id2"])
        val boundary = nowNextPrograms(programs, programs[1].startMillis)
        assertEquals("Next", boundary.now?.title)
        assertNull(boundary.next)
    }

    @Test fun ambiguousNamesDoNotAttachTheWrongSchedule() {
        val program = LiveTvProgram("A", 1, 10)
        val guide = LiveTvEpgGuide(mapOf("one" to listOf(program), "two" to listOf(program)), mapOf("one" to listOf("News HD"), "two" to listOf("News SD")))
        assertTrue(matchEpgToChannels(guide, listOf(LiveTvChannel("a", "News", "https://x"))).isEmpty())
        assertEquals(listOf(program), matchEpgToChannels(guide, listOf(LiveTvChannel("a", "News", "https://x", epgId = "one")))["a"])
    }

    @Test fun nowAndNextHandleGapsAndUnsortedPrograms() {
        val before = LiveTvProgram("Before", 0, 10)
        val after = LiveTvProgram("After", 20, 30)
        assertNull(nowNextPrograms(listOf(after, before), 15).now)
        assertEquals(after, nowNextPrograms(listOf(after, before), 15).next)
        assertEquals(after, nowNextPrograms(listOf(after, before), 5).next)
    }

    @Test fun rejectsExternalEntitiesWithoutExposingTheirAddress() {
        val error = runCatching { parseXmlTv("<!DOCTYPE tv [<!ENTITY secret SYSTEM 'file:///private-token'>]><tv>&secret;</tv>") }.exceptionOrNull()
        assertTrue(error is LiveTvException)
        assertFalse(error.toString().contains("private-token"))
        assertNull(error?.cause)
    }

    @Test fun boundedGzipProtectsAgainstExpansionAndAcceptsValidGuide() {
        fun gzip(value: String): ByteArray = ByteArrayOutputStream().let { bytes ->
            GZIPOutputStream(bytes).use { it.write(value.toByteArray()) }
            bytes.toByteArray()
        }
        assertEquals("<tv/>", decodeLiveTvEpg(gzip("<tv/>"), 100))
        assertTrue(runCatching { decodeLiveTvEpg(gzip("x".repeat(10_000)), 100) }.exceptionOrNull() is LiveTvException)
        assertTrue(runCatching { decodeLiveTvEpg(byteArrayOf(0x1f, 0x8b.toByte()), 100) }.exceptionOrNull() is LiveTvException)
    }
}
