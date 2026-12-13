package com.nuvio.tv.ui.navigation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrimaryTabTransitionTest {
    @Test fun primaryDestinationsSwitchImmediatelyInBothDirections() {
        val routes = listOf(Screen.Home.route, Screen.LiveTv.route, Screen.Sports.route)
        routes.forEach { from -> routes.filterNot { it == from }.forEach { to ->
            assertTrue("$from -> $to", usesImmediatePageTransition(from, to))
        } }
    }

    @Test fun nestedPagesAndPlayerKeepTheirExistingTransitionPolicy() {
        val otherRoutes = listOf("", "settings", "search", "live_tv_sources",
            "detail/item/series", "stream/id/series/title", "player/url/title")
        otherRoutes.forEach { other ->
            assertFalse(usesImmediatePageTransition(Screen.Home.route, other))
            assertFalse(usesImmediatePageTransition(other, Screen.Home.route))
        }
        assertFalse(usesImmediatePageTransition(Screen.Home.route, Screen.Home.route))
    }

    @Test fun onlyHomeHandsOffDirectlyToTheRegisteredDetailDestination() {
        assertTrue(usesImmediatePageTransition(Screen.Home.route, Screen.Detail.route))
        assertTrue(usesImmediatePageTransition(Screen.Detail.route, Screen.Home.route))
        assertFalse(usesImmediatePageTransition(Screen.LiveTv.route, Screen.Detail.route))
        assertFalse(usesImmediatePageTransition(Screen.Detail.route, Screen.Detail.route))
    }

    @Test fun openingSourcesFromContentSkipsTheFullScreenFade() {
        listOf(Screen.Home.route, Screen.Detail.route).forEach { origin ->
            assertTrue(usesImmediatePageTransition(origin, Screen.Stream.route))
            assertFalse(usesImmediatePageTransition(Screen.Stream.route, origin))
        }
        assertFalse(usesImmediatePageTransition(Screen.Player.route, Screen.Stream.route))
    }
}
