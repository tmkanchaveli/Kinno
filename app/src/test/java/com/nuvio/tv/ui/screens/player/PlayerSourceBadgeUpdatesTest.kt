package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.streams.StreamBadgeUpdates
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBadge
import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerSourceBadgeUpdatesTest {
    private val first = Stream("cut", null, null, "https://one.invalid", null, "a".repeat(40), 0, null, null, "addon", null)
    private val mirror = first.copy(url = "https://two.invalid")
    private val atmos = listOf(StreamBadge("Atmos"))
    private val hdr = listOf(StreamBadge("HDR"))

    @Test fun badgeUpdatesCannotReplaceAMirrorPreparedUrlOrLaterEpisode() {
        val inputs = listOf(first, mirror)
        val firstBadged = first.copy(badges = atmos)
        val mirrorBadged = mirror.copy(badges = hdr)
        val updates = StreamBadgeUpdates.fromMatches(inputs, listOf(firstBadged, mirrorBadged))
        assertEquals(listOf(firstBadged, mirrorBadged), updates.applyTo(inputs))
        val prepared = first.copy(url = "https://prepared.invalid")
        val next = mirror.copy(fileIdx = 1)
        assertEquals(listOf(prepared, next, mirrorBadged), updates.applyTo(listOf(prepared, next, mirror)))
        assertEquals(listOf(firstBadged, mirrorBadged), StreamBadgeUpdates.fromCache(listOf(firstBadged, mirrorBadged)).applyTo(inputs))
        assertEquals(listOf(first), StreamBadgeUpdates.fromCache(listOf(firstBadged, first.copy(badges = hdr))).applyTo(listOf(first)))
    }

    @Test fun resumedSourceSearchRetainsIndependentDeliveriesAndRepeatedRows() {
        val cached = listOf(first, mirror, first.copy(badges = hdr))
        val fresh = first.copy(badges = atmos)
        assertEquals(listOf(fresh, mirror, first.copy(badges = hdr)), mergeSourceStreams(cached, listOf(fresh)))
    }
}
