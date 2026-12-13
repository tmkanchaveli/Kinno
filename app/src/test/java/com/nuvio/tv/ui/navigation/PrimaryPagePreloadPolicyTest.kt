package com.nuvio.tv.ui.navigation

import com.nuvio.tv.core.livetv.LiveTvState
import org.junit.Assert.*
import org.junit.Test

class PrimaryPagePreloadPolicyTest {
    @Test fun initialOpeningAndNewInputWaitForTheWholeQuietWindow() {
        var now = 100L
        val input = PrimaryPreloadInput { now }
        now = 499
        assertFalse(input.isQuiet())
        now = 500
        assertTrue(input.isQuiet())
        input.record()
        now = 899
        assertFalse(input.isQuiet())
        now = 900
        assertTrue(input.isQuiet())
    }

    @Test fun clockRollbackDoesNotAccidentallyGrantIdleWork() {
        var now = 1_000L
        val input = PrimaryPreloadInput { now }
        now = 900
        assertFalse(input.isQuiet())
        input.record()
        now = 1_300
        assertTrue(input.isQuiet())
    }

    @Test fun readyEmptyProfileIsValidButLoadingEmptyAndStorageFailureAreNot() {
        val empty = LiveTvState(profileId = 8, ready = true)
        assertTrue(liveTvPreloadReady(8, empty))
        assertFalse(liveTvPreloadReady(8, empty.copy(refreshing = true)))
        assertFalse(liveTvPreloadReady(8, empty.copy(storageFailed = true)))
        assertFalse(liveTvPreloadReady(8, empty.copy(ready = false)))
    }

    @Test fun persistedProfileMustMatchInsteadOfUsingASeededOrOldProfile() {
        val old = LiveTvState(profileId = 1, ready = true)
        assertFalse(liveTvPreloadReady(null, old))
        assertFalse(liveTvPreloadReady(2, old))
        assertTrue(liveTvPreloadReady(2, old.copy(profileId = 2)))
    }

    @Test fun newDataIdentityInvalidatesPreparationEvenWithEqualValues() {
        val original = arrayListOf("channel")
        val equalReplacement = arrayListOf("channel")
        assertEquals(LiveTvPreloadSnapshot(original), LiveTvPreloadSnapshot(original))
        assertNotEquals(LiveTvPreloadSnapshot(original), LiveTvPreloadSnapshot(equalReplacement))
        val identity = LiveTvPreloadIdentity(2, 3, "signature", LiveTvPreloadSnapshot(original),
            LiveTvPreloadSnapshot(original))
        assertNotEquals(identity, identity.copy(storageVersion = 4))
        assertNotEquals(identity, identity.copy(programs = LiveTvPreloadSnapshot(equalReplacement)))
    }
}
