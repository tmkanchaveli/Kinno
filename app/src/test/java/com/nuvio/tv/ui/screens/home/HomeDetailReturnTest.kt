package com.nuvio.tv.ui.screens.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeDetailReturnTest {
    private val poster = HomeDetailReturnTarget("network", "series:second", 1, tabId = 213)

    @Test fun ordinaryPrimaryTabHidingNeverCreatesReturnIntent() {
        val state = HomeDetailReturnState()
        state.onHidden(poster)
        assertFalse(state.requested)
        assertFalse(state.ready)
        assertEquals(null, state.target)
    }

    @Test fun explicitDetailCapturesOneStableTargetThenConsumptionCannotBeResurrectedByHiding() {
        val state = HomeDetailReturnState()
        state.arm()
        assertTrue(state.requested)
        assertFalse(state.ready)
        state.onHidden(poster)
        assertEquals(poster, state.target)
        assertTrue(state.ready)
        state.consume()
        state.onHidden(poster)
        assertFalse(state.requested)
        assertFalse(state.ready)
        assertEquals(null, state.target)
    }

    @Test fun heroReturnIntentDoesNotLeakIntoLaterPosterNavigation() {
        val state = HomeDetailReturnState()
        state.arm(fromHero = HomeHeroAction.DETAILS)
        state.arm() // The detail callback wrapper must preserve the initial hero intent.
        state.onHidden(poster)
        assertEquals(poster.copy(heroAction = HomeHeroAction.DETAILS), state.target)
        state.consume()
        state.arm()
        state.onHidden(poster)
        assertEquals(poster, state.target)
    }

    @Test fun explicitNavigationWithoutRecoverableContentCancelsInsteadOfClaimingFutureFocus() {
        val state = HomeDetailReturnState()
        state.arm()
        state.onHidden(null)
        assertFalse(state.requested)
        assertFalse(state.ready)
        state.onHidden(poster)
        assertEquals(null, state.target)
    }

    @Test fun libraryAndDetailsEachRestoreTheirOwnHeroAction() {
        val state = HomeDetailReturnState()
        for (action in HomeHeroAction.entries) {
            state.arm(action)
            state.onHidden(null)
            assertEquals(action, state.target?.heroAction)
            state.consume()
        }
    }

    @Test fun leavingHomeBeforePendingReturnRestoresCancelsItForLaterOrdinaryTabVisits() {
        val state = HomeDetailReturnState()
        state.arm()
        state.onHidden(poster)
        assertTrue(state.ready)

        // Home returned but the user chose another primary tab before poster focus restored.
        state.onHidden(poster.copy(itemKey = "series:other", itemIndex = 8))
        assertFalse(state.requested)
        assertFalse(state.ready)
        assertEquals(null, state.target)

        state.onHidden(poster)
        assertFalse(state.requested)
        assertFalse(state.ready)
        assertEquals(null, state.target)
    }
}
