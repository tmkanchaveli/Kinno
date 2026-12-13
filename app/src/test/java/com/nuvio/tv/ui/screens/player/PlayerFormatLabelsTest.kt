package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerFormatLabelsTest {
    @Test fun displaysCompactLabelsForDecodedVideoAndSelectedAudio() {
        val info = PlayerMediaInfo(videoWidth = 3840, videoHeight = 1600, hdr = listOf("HDR10"),
            audioCodec = "E-AC-3-JOC")
        assertEquals(listOf("4K", "HDR", "Atmos"), playerFormatLabels(info))
        assertEquals(listOf("4K", "Dolby Vision", "Dolby Digital Plus"),
            playerFormatLabels(info.copy(hdr = listOf("DV", "HDR10"), audioCodec = "E-AC-3")))
        assertEquals(listOf("1080p", "Atmos"), playerFormatLabels(PlayerMediaInfo(
            videoWidth = 1920, videoHeight = 1080, audioCodec = "TrueHD", audioProfiles = listOf("Atmos"))))
    }

    @Test fun unknownTracksAndBitDepthAloneDoNotManufactureFormatBadges() {
        assertEquals(emptyList<String>(), playerFormatLabels(PlayerMediaInfo()))
        assertEquals(emptyList<String>(), playerFormatLabels(PlayerMediaInfo(videoWidth = -1, videoHeight = -1, bitDepth = 10)))
        assertEquals(listOf("720p", "AAC"), playerFormatLabels(PlayerMediaInfo(
            videoWidth = 1280, videoHeight = 720, audioChannels = 8, audioCodec = "AAC", bitDepth = 10)))
    }
}
