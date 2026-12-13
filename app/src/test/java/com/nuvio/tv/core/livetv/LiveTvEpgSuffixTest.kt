package com.nuvio.tv.core.livetv

import org.junit.Assert.*
import org.junit.Test

class LiveTvEpgSuffixTest {
    @Test fun arbitraryThreeLetterSuffixCannotAttachAnotherChannelsGuide() {
        val program = LiveTvProgram("UFC fixture", 1, 10)
        val guide = LiveTvEpgGuide(mapOf("fixture.sports.ufc" to listOf(program)))
        val unrelated = LiveTvChannel("base", "Sports playback check", "https://example.test/base", epgId = "fixture.sports")
        val exact = LiveTvChannel("combat", "Fixture Combat", "https://example.test/combat", epgId = "fixture.sports.ufc")
        val matches = matchEpgToChannels(guide, listOf(unrelated, exact))
        assertEquals(setOf("combat"), matches.keys)
        assertEquals(listOf(program), matches["combat"])
    }

    @Test fun recognizedCountrySuffixesStillPermitUniqueFallback() {
        for (suffix in listOf("us", "USA", "uk", "gbr", "de")) {
            val program = LiveTvProgram("News", 1, 10)
            val guide = LiveTvEpgGuide(mapOf("worldnews.$suffix" to listOf(program)))
            val channel = LiveTvChannel("base", "Unrelated display name", "https://example.test/base", epgId = "worldnews")
            assertEquals(suffix, listOf(program), matchEpgToChannels(guide, listOf(channel))["base"])
        }
    }

    @Test fun streamingSelectionDoesNotRetainFalseCountryAlias() {
        val xml = """<tv><channel id="fixture.sports.ufc"><display-name>Fixture Combat</display-name></channel>
            <programme channel="fixture.sports.ufc" start="20261114080000 +0000" stop="20261114090000 +0000"><title>UFC fixture</title></programme></tv>"""
        val channel = LiveTvChannel("base", "Sports playback check", "https://example.test/base", epgId = "fixture.sports")
        val guide = parseXmlTvStream(xml.byteInputStream(), channels = listOf(channel))
        assertTrue(guide.programsByChannelId.isEmpty())
    }
}
