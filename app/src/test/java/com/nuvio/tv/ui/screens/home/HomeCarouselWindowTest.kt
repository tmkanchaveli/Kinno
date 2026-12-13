package com.nuvio.tv.ui.screens.home

import org.junit.Assert.*
import org.junit.Test

class HomeCarouselWindowTest {
    @Test fun offscreenStartupShelfWarmsOnlyItsFirstTwoCards() {
        val offscreen = HomeCarouselWindow(null, IntRange.EMPTY, 25, warmLeadingCards = true)
        assertEquals(0..1, offscreen.prefetch)
        assertTrue(offscreen.keeps(0))
        assertFalse(offscreen.keeps(2))
        assertTrue(HomeCarouselWindow(null, 0..4, 25, warmLeadingCards = true).prefetch.isEmpty())
        assertTrue(HomeCarouselWindow(null, IntRange.EMPTY, 0, warmLeadingCards = true).prefetch.isEmpty())
    }
    @Test fun prefetchAndEvictionFollowTheRealFocusedCard() {
        val centered = HomeCarouselWindow(7, 7..12, 25)
        assertEquals(6..9, centered.prefetch)
        assertTrue(centered.keeps(4))
        assertTrue(centered.keeps(11))
        assertTrue(centered.keeps(12)) // Visible beyond the nominal budget.
        assertFalse(centered.keeps(3))
        assertFalse(centered.keeps(13))
        val leftRow = HomeCarouselWindow(null, 7..12, 25)
        assertTrue(leftRow.prefetch.isEmpty())
        assertFalse(leftRow.keeps(6))
        assertTrue(leftRow.keeps(12))
        assertEquals(0..2, HomeCarouselWindow(0, 0..5, 25).prefetch)
        assertEquals(23..24, HomeCarouselWindow(24, 20..24, 25).prefetch)
        assertTrue(HomeCarouselWindow(7, IntRange.EMPTY, 0).prefetch.isEmpty())
        assertEquals(3..4, HomeCarouselWindow(null, 3..12, 5).visible)
    }

    @Test fun heldDirectionsUseEventTimeAndRapidIndividualTapsRemainImmediate() {
        val gate = HomeHorizontalRepeatGate()
        assertFalse(gate.consume(22, 100, 0))
        assertTrue(gate.consume(22, 140, 1))
        assertTrue(gate.consume(22, 210, 2))
        assertFalse(gate.consume(22, 220, 3))
        assertFalse(gate.consume(22, 225, 0))
        assertFalse(gate.consume(21, 230, 0))
        assertTrue(gate.consume(21, 349, 1))
        assertFalse(gate.consume(21, 350, 2))
    }
}
