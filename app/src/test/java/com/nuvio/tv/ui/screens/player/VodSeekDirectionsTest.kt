package com.nuvio.tv.ui.screens.player

import android.view.KeyEvent.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VodSeekDirectionsTest {
    private class Fixture(scope: CoroutineScope) {
        val events = mutableListOf<PlayerEvent>()
        var available = true
        var browsing = false
        val keys = VodSeekDirections(scope, 500L, { browsing }, { available }) { event ->
            events += event
            browsing = event is PlayerEvent.OnBrowseSeekBy
        }

        fun direction(action: Int, code: Int, down: Long = 100L, time: Long = down, repeat: Int = 0, canceled: Boolean = false) =
            keys.directionKey(action, code, repeat, down, time, canceled)
    }

    @Test fun shortTapSkipsOnceAndCanceledOrOrphanReleasesDoNothing() = runTest {
        val f = Fixture(this)
        assertFalse(f.direction(ACTION_UP, KEYCODE_DPAD_LEFT))
        assertTrue(f.direction(ACTION_DOWN, KEYCODE_DPAD_LEFT))
        assertTrue(f.events.isEmpty())
        assertTrue(f.direction(ACTION_UP, KEYCODE_DPAD_LEFT, time = 120))
        assertFalse(f.direction(ACTION_UP, KEYCODE_DPAD_LEFT, time = 125))
        f.direction(ACTION_DOWN, KEYCODE_DPAD_RIGHT, down = 200)
        f.direction(ACTION_UP, KEYCODE_DPAD_RIGHT, down = 200, time = 240, canceled = true)
        assertEquals(listOf(PlayerEvent.OnSeekBy(-10_000)), f.events)
    }

    @Test fun systemHoldBeginsWithoutRepeatsAndTheFirstRepeatNeverDoubleSteps() = runTest {
        val f = Fixture(this)
        f.direction(ACTION_DOWN, KEYCODE_DPAD_RIGHT)
        advanceTimeBy(499)
        assertTrue(f.events.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(PlayerEvent.OnBrowseSeekBy(10_000)), f.events)
        f.direction(ACTION_DOWN, KEYCODE_DPAD_RIGHT, time = 600, repeat = 1)
        f.direction(ACTION_DOWN, KEYCODE_DPAD_RIGHT, time = 700, repeat = 3)
        f.direction(ACTION_UP, KEYCODE_DPAD_RIGHT, time = 710)
        assertEquals(listOf(PlayerEvent.OnBrowseSeekBy(10_000), PlayerEvent.OnBrowseSeekBy(20_000)), f.events)
        assertTrue(f.browsing)
        f.direction(ACTION_DOWN, KEYCODE_DPAD_LEFT, down = 750)
        f.direction(ACTION_UP, KEYCODE_DPAD_LEFT, down = 750, time = 785)
        assertEquals(PlayerEvent.OnBrowseSeekBy(-10_000), f.events.last())
    }

    @Test fun confirmAndBackOwnTheirWholePressEvenWithDirectionStillHeld() = runTest {
        for (code in listOf(KEYCODE_DPAD_CENTER, KEYCODE_ENTER, KEYCODE_BACK, KEYCODE_ESCAPE)) {
            val f = Fixture(this)
            f.direction(ACTION_DOWN, KEYCODE_DPAD_RIGHT)
            f.direction(ACTION_DOWN, KEYCODE_DPAD_RIGHT, time = 600, repeat = 1)
            assertTrue(f.keys.modalKey(ACTION_DOWN, code, 0, 620, false))
            assertTrue(f.keys.modalKey(ACTION_DOWN, code, 1, 620, false))
            assertEquals(1, f.events.size)
            assertTrue(f.keys.modalKey(ACTION_UP, code, 0, 620, false))
            assertFalse(f.direction(ACTION_UP, KEYCODE_DPAD_RIGHT, time = 720))
            val expected = if (code == KEYCODE_BACK || code == KEYCODE_ESCAPE)
                PlayerEvent.OnCancelPreviewSeek else PlayerEvent.OnCommitPreviewSeek
            assertEquals(listOf(PlayerEvent.OnBrowseSeekBy(10_000), expected), f.events)
        }
    }

    @Test fun movingFocusOrPressingBackBeforeHoldCancelsTheDraftAndItsRelease() = runTest {
        for (code in listOf(KEYCODE_DPAD_UP, KEYCODE_DPAD_DOWN, KEYCODE_DPAD_CENTER, KEYCODE_BACK)) {
            val f = Fixture(this)
            f.direction(ACTION_DOWN, KEYCODE_DPAD_LEFT)
            assertEquals(code == KEYCODE_BACK, f.keys.modalKey(ACTION_DOWN, code, 0, 160, false))
            advanceTimeBy(550)
            assertEquals(code == KEYCODE_BACK, f.keys.modalKey(ACTION_UP, code, 0, 160, false))
            assertFalse(f.direction(ACTION_UP, KEYCODE_DPAD_LEFT, time = 740))
            assertTrue(f.events.isEmpty())
        }
    }

    @Test fun losingTheSourceOrLeavingThePlayerCannotStartAPendingHold() = runTest {
        val f = Fixture(this)
        f.direction(ACTION_DOWN, KEYCODE_DPAD_LEFT)
        f.available = false
        advanceTimeBy(550)
        f.direction(ACTION_UP, KEYCODE_DPAD_LEFT, time = 800)
        f.available = true
        f.direction(ACTION_DOWN, KEYCODE_DPAD_RIGHT, down = 900)
        f.keys.reset()
        advanceTimeBy(550)
        assertTrue(f.events.isEmpty())
    }
}
