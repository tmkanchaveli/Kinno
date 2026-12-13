package com.nuvio.tv.ui.navigation

import com.nuvio.tv.data.local.NavigationTabs
import org.junit.Assert.*
import org.junit.Test

class LiveTvPlayerReturnTest {
    @Test fun hiddenPlaybackOriginReturnsHomeAndEnabledSiblingKeepsItsOwnOrigin() {
        val liveOnly = NavigationTabs(liveTv = true, sports = false)
        val sportsOnly = NavigationTabs(liveTv = false, sports = true)
        for (tabs in listOf(liveOnly, sportsOnly, NavigationTabs(false, false))) {
            for (origin in listOf(Screen.LiveTv.route, Screen.Sports.route)) {
                val expected = if (tabs.allows(origin)) origin else Screen.Home.route
                assertEquals(expected, liveTvPlayerReturnRoute("channel", "livetv:fixture", origin, null, tabs))
                assertEquals(expected, liveTvPlayerReturnRoute("channel", "livetv:fixture", null, origin, tabs))
            }
        }
        assertEquals(Screen.Home.route, liveTvPlayerReturnRoute("channel", "livetv:fixture", null, null, sportsOnly))
    }

    @Test fun configuredLivePlayersReturnToTheirExplicitPrimaryOrigin() {
        for (origin in listOf(Screen.LiveTv.route, Screen.Sports.route)) {
            assertEquals(origin, liveTvPlayerReturnRoute("channel", "livetv:source-channel", origin, Screen.Home.route))
        }
    }

    @Test fun oldRoutesUseTheirActualPrimaryPredecessorAndLostOriginsUseLiveTv() {
        assertEquals(Screen.Sports.route, liveTvPlayerReturnRoute("channel", "livetv:one", null, Screen.Sports.route))
        assertEquals(Screen.LiveTv.route, liveTvPlayerReturnRoute("channel", "livetv:one", null, Screen.Home.route))
    }

    @Test fun arbitraryReturnRoutesAreNeverAccepted() {
        for (origin in listOf("settings", "https://example.invalid/redirect", "player/synthetic/title", "")) {
            assertEquals(Screen.Sports.route, liveTvPlayerReturnRoute("channel", "livetv:one", origin, Screen.Sports.route))
        }
    }

    @Test fun vodAndOtherChannelProvidersKeepTheirExistingExitPolicies() {
        assertNull(liveTvPlayerReturnRoute("movie", "tt123", Screen.Sports.route, Screen.Home.route))
        assertNull(liveTvPlayerReturnRoute("series", "livetv:one", Screen.Sports.route, Screen.LiveTv.route))
        assertNull(liveTvPlayerReturnRoute("channel", "addon:one", Screen.Sports.route, Screen.LiveTv.route))
        assertNull(liveTvPlayerReturnRoute(null, null, Screen.Sports.route, Screen.Home.route))
    }
}
