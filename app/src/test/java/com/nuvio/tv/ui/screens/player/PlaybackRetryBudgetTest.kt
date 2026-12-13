package com.nuvio.tv.ui.screens.player

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import org.junit.Assert.*
import org.junit.Test

class PlaybackRetryBudgetTest {
    @Test fun startupPlaybackAndMimeProbeKeepIndependentLimitsAndResetTogether() {
        val budget = PlaybackRetryBudget()
        assertEquals(1, budget.reserveStartup())
        assertEquals(1, budget.reservePlayback())
        assertTrue(budget.reserveParsingProbe())
        assertEquals(2, budget.reservePlayback())
        assertNull(budget.reservePlayback())
        assertEquals(2, budget.reserveStartup())
        assertNull(budget.reserveStartup())
        assertFalse(budget.reserveParsingProbe())
        budget.resetParsingProbe()
        assertTrue(budget.reserveParsingProbe())
        assertNull(budget.reservePlayback())
        budget.resetPlaybackAttempts()
        assertEquals(1, budget.reservePlayback())
        assertNull(budget.reserveStartup())
        assertFalse(budget.reserveParsingProbe())
        budget.reset()
        assertEquals(0, budget.startupAttempts)
        assertEquals(0, budget.playbackAttempts)
        assertTrue(budget.reserveParsingProbe())
    }

    @Test fun simultaneousEngineCallbacksCannotReserveTheSameAttempt() {
        val workers = Executors.newFixedThreadPool(4)
        val budget = PlaybackRetryBudget()
        try {
            val reservations = workers.invokeAll(List(16) { Callable { budget.reservePlayback() } })
            assertEquals(listOf(1, 2), reservations.mapNotNull { it.get() }.sorted())
        } finally {
            workers.shutdownNow()
        }
    }
}
