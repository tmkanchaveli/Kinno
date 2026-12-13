package com.nuvio.tv.ui.screens.stream

import com.nuvio.tv.domain.model.StreamBadge
import org.junit.Assert.assertEquals
import org.junit.Test

class StreamPickerBadgesTest {
    @Test
    fun includesDistinctFormatsFromInstalledBadgePack() {
        assertEquals(
            listOf("4K", "Dolby Vision + HDR", "Dolby Atmos", "WEB-DL", "HEVC", "MKV"),
            listOf("4K UHD", "Dolby Vision", "DV + HDR", "HDR", "WEB-DL", "HEVC / x265", "Dolby Atmos", "MKV")
                .map(::badge).let(::streamPickerQualityBadges).map(StreamPickerBadge::label)
        )
    }

    @Test
    fun prefersPreciseRangeAndAudioWhenAliasesOverlap() {
        assertEquals(
            listOf("1080p", "HDR10+", "DTS:X"),
            listOf("1080p FHD", "HDR", "HDR10+ ", "DTS-HD MA 7.1", "DTS:X", "Repack", "Prime Video")
                .map(::badge).let(::streamPickerQualityBadges).map(StreamPickerBadge::label)
        )
    }

    @Test
    fun showsKnownFormatsEvenWhenResolutionIsUnidentified() {
        assertEquals(
            listOf(
                StreamPickerBadge("WEB-DL", StreamPickerBadgeKind.RELEASE),
                StreamPickerBadge("AV1", StreamPickerBadgeKind.CODEC)
            ),
            streamPickerQualityBadges(listOf(badge("WEB-DL"), badge("AV1")))
        )
    }

    private fun badge(name: String) = StreamBadge(name)
}
