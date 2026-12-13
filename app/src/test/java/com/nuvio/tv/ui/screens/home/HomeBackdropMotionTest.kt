package com.nuvio.tv.ui.screens.home

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeBackdropMotionTest {
    @Test fun focusAndSlowLoadHaveIndependentDeadlines() {
        assertEquals(180L, HOME_BACKDROP_DWELL_MS)
        assertEquals(250L, HOME_BACKDROP_SLOW_MS)
    }

    @Test fun incomingArtworkUsesTheSpecifiedEasingAndZoom() {
        assertEquals(350, HOME_BACKDROP_FADE_MS)
        assertEquals(1.03f, HOME_BACKDROP_START_SCALE, .00001f)
        assertEquals(0f, HomeBackdropEasing.transform(0f), .00001f)
        assertEquals(.40110f, HomeBackdropEasing.transform(.10f), .001f)
        assertEquals(.76486f, HomeBackdropEasing.transform(.25f), .001f)
        assertEquals(.96138f, HomeBackdropEasing.transform(.50f), .001f)
        assertEquals(1f, HomeBackdropEasing.transform(1f), .00001f)
    }
}
