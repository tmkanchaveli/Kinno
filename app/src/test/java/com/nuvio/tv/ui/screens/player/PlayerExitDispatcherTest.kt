package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerExitDispatcherTest {
    @Test fun completionAndRemoteStopAllowOneReleaseAndOneNavigation() {
        val actions = mutableListOf<String>()
        lateinit var exit: PlayerExitDispatcher
        exit = PlayerExitDispatcher {
            actions += "release"
            exit.finish { actions += "stop callback" }
        }
        exit.finish { actions += "next episode" }
        exit.finish { actions += "back" }
        assertEquals(listOf("release", "next episode"), actions)
    }

    @Test fun rejectedExternalLaunchKeepsPlaybackAndSuccessfulHandoffReleasesOnce() {
        val actions = mutableListOf<String>()
        val exit = PlayerExitDispatcher { actions += "release" }
        exit.afterExternalLaunch(false) { actions += "failed" }
        assertEquals(emptyList<String>(), actions)
        exit.afterExternalLaunch(true) { actions += "external" }
        exit.finish { actions += "details" }
        assertEquals(listOf("release", "external"), actions)
    }
}
