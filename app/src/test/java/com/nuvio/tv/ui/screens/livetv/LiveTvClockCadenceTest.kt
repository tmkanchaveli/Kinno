package com.nuvio.tv.ui.screens.livetv

import org.junit.Assert.assertEquals
import org.junit.Test

class LiveTvClockCadenceTest {
    @Test fun firstActivationDoesNotDuplicateTheInitialSample() {
        assertEquals(30_000L, liveTvClockDelayMillis(100_000L, 100_000L))
    }

    @Test fun warmResumeWaitsOnlyTheRemainingOriginalInterval() {
        assertEquals(20_000L, liveTvClockDelayMillis(100_000L, 110_000L))
        assertEquals(5_000L, liveTvClockDelayMillis(100_000L, 125_000L))
        assertEquals(1L, liveTvClockDelayMillis(100_000L, 129_999L))
    }

    @Test fun DueOrExpiredHiddenPageRefreshesImmediately() {
        assertEquals(0L, liveTvClockDelayMillis(100_000L, 130_000L))
        assertEquals(0L, liveTvClockDelayMillis(100_000L, 175_000L))
        // After one refresh there is a full interval, not a catch-up burst.
        assertEquals(30_000L, liveTvClockDelayMillis(175_000L, 175_000L))
    }

    @Test fun wallClockRollbackRefreshesInsteadOfWaitingForTheOldDeadline() {
        assertEquals(0L, liveTvClockDelayMillis(100_000L, 99_999L))
        assertEquals(30_000L, liveTvClockDelayMillis(99_999L, 99_999L))
    }
}
