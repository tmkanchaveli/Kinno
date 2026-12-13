package com.nuvio.tv.ui.screens.player

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerDockTimeoutTest {
    @Test fun honorsRecommendedTimeoutAndAnExtensionRequestedAfterOpening() = runTest {
        var recommended: Long? = 3_000
        val hide = async { awaitPlayerDockTimeout { recommended } }
        advanceTimeBy(2_500)
        recommended = 10_000
        advanceTimeBy(7_499)
        runCurrent()
        assertFalse(hide.isCompleted)
        assertTrue(hide.await())
        assertEquals(10_000L, currentTime)
    }

    @Test fun enablingScreenReaderPreservesControlsAndNormalIdleStillDismisses() = runTest {
        var recommended: Long? = 3_000
        val hide = async { awaitPlayerDockTimeout { recommended } }
        advanceTimeBy(2_500)
        recommended = null
        assertFalse(hide.await())
        assertFalse(awaitPlayerDockTimeout { null })
        assertTrue(awaitPlayerDockTimeout { 3_000 })
        assertEquals(6_000L, currentTime)
    }
}
