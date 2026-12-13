package com.nuvio.tv.core.livetv

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test

class LiveTvStreamingEpgTest {
    private val selected = LiveTvChannel("selected", "World News", "http://fixture/video", epgId = "wanted")
    private fun programme(id: String, title: String = "Now", description: String = "") =
        "<programme channel=\"$id\" start=\"20261114080000 +0000\" stop=\"20261114090000 +0000\"><title>$title</title><desc>$description</desc></programme>"

    @Test fun declaredEncodingsAndUtf16ByteOrderSurvivePlainAndCompressedGuides() {
        for (charset in listOf(Charsets.ISO_8859_1, Charsets.UTF_16, Charsets.UTF_16BE, Charsets.UTF_16LE)) {
            val xml = """<?xml version="1.0" encoding="${charset.name()}"?><tv>""" + programme("wanted", "Café") + "</tv>"
            val bytes = xml.toByteArray(charset)
            val compressed = ByteArrayOutputStream().also { buffer -> GZIPOutputStream(buffer).use { it.write(bytes) } }.toByteArray()
            for (body in listOf(bytes, compressed)) {
                val result = parseXmlTvStream(body.inputStream(), listOf(selected))
                assertEquals("Café", result.programsByChannelId.getValue("wanted").single().title)
                assertEquals(xml, decodeLiveTvEpg(body))
            }
            assertEquals("Café", parseXmlTv(xml).programsByChannelId.getValue("wanted").single().title)
        }
    }

    @Test fun providerSizeFeedSkipsOverOneHundredThousandUnrelatedProgrammes() {
        val input = RepeatedXmlInputStream(
            "<tv><channel id=\"unrelated\"><display-name>Other</display-name></channel><channel id=\"wanted\"><display-name>World News</display-name></channel>",
            programme("unrelated", description = "x".repeat(240)),
            220_000,
            programme("wanted", "Selected programme") + "</tv>",
        )
        assertTrue(input.totalBytes > 75_000_000L)
        val started = System.nanoTime()
        val guide = parseXmlTvStream(input, channels = listOf(selected))
        val elapsedMillis = (System.nanoTime() - started) / 1_000_000
        println("Synthetic streaming XMLTV: ${input.totalBytes} bytes, 220001 programmes, 1 retained; ${elapsedMillis}ms on this test JVM")
        assertEquals(setOf("wanted"), guide.programsByChannelId.keys)
        assertEquals(setOf("wanted"), guide.displayNamesByChannelId.keys)
        assertEquals("Selected programme", matchEpgToChannels(guide, listOf(selected))[selected.id]?.single()?.title)
    }

    @Test fun streamingSelectionPreservesFuzzyMatchingAndAmbiguity() {
        val xml = "<tv><channel id=\"one\"><display-name>US: World News [East] HD</display-name></channel>" +
            "<channel id=\"two\"><display-name>World News SD</display-name></channel>" +
            programme("one") + programme("two") + programme("unrelated") + "</tv>"
        val fuzzy = selected.copy(epgId = null)
        val guide = parseXmlTvStream(xml.byteInputStream(), channels = listOf(fuzzy))
        assertEquals(setOf("one", "two"), guide.programsByChannelId.keys)
        assertTrue(matchEpgToChannels(guide, listOf(fuzzy)).isEmpty())
        assertEquals(1, matchEpgToChannels(guide, listOf(fuzzy.copy(epgId = "one"))).size)
        val unique = parseXmlTvStream(("<tv><channel id=\"news.us\"><display-name>World News HD</display-name></channel>" +
            programme("news.us") + "</tv>").byteInputStream(), channels = listOf(fuzzy))
        assertEquals(1, matchEpgToChannels(unique, listOf(fuzzy)).size)
    }

    @Test fun decodedGzipAndUncompressedStreamsBothEnforceTheByteLimit() {
        val xml = "<tv>" + programme("wanted", description = "x".repeat(8_000)) + "</tv>"
        val compressed = ByteArrayOutputStream().also { bytes ->
            GZIPOutputStream(bytes).use { it.write(xml.toByteArray()) }
        }.toByteArray()
        assertEquals(1, parseXmlTvStream(compressed.inputStream(), channels = listOf(selected)).programsByChannelId.size)
        listOf(xml.toByteArray(), compressed).forEach { bytes ->
            assertTrue(runCatching { parseXmlTvStream(bytes.inputStream(), maxBytes = 1024) }.exceptionOrNull() is LiveTvException)
        }
    }

    @Test fun entityDeclarationsAcrossSingleByteReadsAreRejectedAndStandardDtdIsAllowed() {
        val malicious = "<!DOCTYPE tv [<!ENTITY secret SYSTEM 'file:///private-token'>]><tv>&secret;</tv>"
        val input = object : InputStream() {
            val bytes = malicious.toByteArray()
            var position = 0
            override fun read() = if (position == bytes.size) -1 else bytes[position++].toInt() and 0xff
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                val value = read()
                if (value < 0) return -1
                b[off] = value.toByte()
                return 1
            }
        }
        val error = runCatching { parseXmlTvStream(input) }.exceptionOrNull()
        assertTrue(error is LiveTvException)
        assertFalse(error.toString().contains("private-token"))
        assertTrue(parseXmlTvStream("\uFEFF<!DOCTYPE tv SYSTEM 'http://127.0.0.1:1/never.dtd'><tv/>".byteInputStream()).programsByChannelId.isEmpty())
    }

    @Test fun cancellationRemainsCancellationAndStopsBeforeReadingTheWholeFeed() {
        var checks = 0
        val input = RepeatedXmlInputStream("<tv>", programme("unrelated"), 220_000, "</tv>")
        val error = runCatching {
            parseXmlTvStream(input, channels = listOf(selected), checkCancelled = {
                if (++checks == 100) throw CancellationException("Test cancellation")
            })
        }.exceptionOrNull()
        assertTrue(error is CancellationException)
        assertTrue(input.bytesRead < input.totalBytes)
    }

    @Test fun retainedTextBudgetIsBoundedEvenForManySelectedProgrammes() {
        val input = RepeatedXmlInputStream("<tv>", programme("wanted", description = "x".repeat(60_000)), 150, "</tv>")
        assertTrue(runCatching { parseXmlTvStream(input, channels = listOf(selected)) }.exceptionOrNull() is LiveTvException)
    }
}

/** Generates large feeds without a feed-sized fixture allocation. */
private class RepeatedXmlInputStream(prefix: String, record: String, private val repetitions: Int, suffix: String) : InputStream() {
    private val chunks = arrayOf(prefix.toByteArray(), record.toByteArray(), suffix.toByteArray())
    val totalBytes = chunks[0].size.toLong() + chunks[1].size.toLong() * repetitions + chunks[2].size
    var bytesRead = 0L
        private set
    private var part = 0
    private var repetition = 0
    private var offset = 0
    override fun read(): Int {
        val buffer = ByteArray(1)
        return if (read(buffer, 0, 1) < 0) -1 else buffer[0].toInt() and 0xff
    }
    override fun read(buffer: ByteArray, start: Int, length: Int): Int {
        if (length == 0) return 0
        var copied = 0
        while (copied < length && part < chunks.size) {
            val chunk = chunks[part]
            val size = minOf(length - copied, chunk.size - offset)
            chunk.copyInto(buffer, start + copied, offset, offset + size)
            offset += size
            copied += size
            if (offset == chunk.size) {
                offset = 0
                if (part != 1 || ++repetition >= repetitions) part++
            }
        }
        bytesRead += copied
        return if (copied == 0) -1 else copied
    }
}
