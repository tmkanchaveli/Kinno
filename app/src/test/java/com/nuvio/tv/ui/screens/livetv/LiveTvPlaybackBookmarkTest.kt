package com.nuvio.tv.ui.screens.livetv

import org.junit.Assert.*
import org.junit.Test

class LiveTvPlaybackBookmarkTest {
    private val origin = LiveTvPlaybackBookmark(profileId = 7, storageVersion = 3, group = "group:Kids",
        query = "Cartoon", searching = true, channelId = "purple", channelIndex = 4,
        firstChannelId = "red", firstIndex = 2, scrollOffset = 19, listingNext = true,
        firstCategoryId = "favorites", categoryScrollOffset = 7)

    @Test fun savedCoordinatesRemainScopedAfterRecreation() {
        val guide = origin.copy(timeline = GuidePosition("purple", 12345, 12000, 2, 19))
        assertEquals(guide, LiveTvPlaybackBookmark.decode(guide.encode()))
        assertTrue(guide.matches(7, 3))
        assertFalse(guide.matches(7, 4))
        assertFalse(guide.matches(8, 3))
        assertNull(LiveTvPlaybackBookmark.decode("bad saved result"))
    }

    @Test fun channelAndViewportFollowTheirIdentitiesWhenThePlaylistIsReordered() {
        assertEquals(LiveTvReturnPosition(3, 1, 19), origin.positionIn(listOf("new", "red", "yellow", "purple")))
        assertEquals("group:Kids", origin.groupFor(listOf("Movies", "Kids")))
    }

    @Test fun removedChannelOrCategoryReturnsToASurvivingNeighbour() {
        assertEquals(LiveTvReturnPosition(1, 1, 0), origin.positionIn(listOf("green", "orange")))
        assertEquals("all", origin.groupFor(listOf("Movies")))
        assertEquals("favorites", origin.copy(group = "favorites").groupFor(emptyList()))
        assertNull(origin.positionIn(emptyList()))
    }
}
