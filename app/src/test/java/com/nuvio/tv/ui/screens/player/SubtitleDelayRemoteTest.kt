package com.nuvio.tv.ui.screens.player

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleDelayRemoteTest {
    @Test
    fun openingSyncSwallowsExactlyTheConfirmReleaseThatOpenedIt() {
        val remote = SubtitleDelayRemote()
        val events = mutableListOf<PlayerEvent>()
        remote.handle(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN, false, events::add)
        assertEquals(SubtitleDelayFocusTarget.SYNC_LINE, remote.focus)
        remote.handle(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, false, events::add)
        assertEquals(listOf(PlayerEvent.OnShowSubtitleTimingDialog), events)
        assertEquals(SubtitleDelayFocusTarget.SLIDER, remote.focus)
        assertFalse(remote.consumeTimingConfirmRelease(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_LEFT))
        assertTrue(remote.consumeTimingConfirmRelease(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER))
        assertFalse(remote.consumeTimingConfirmRelease(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER))
    }

    @Test
    fun arrowsFollowTheVisualOrderOfActionsInBothDirectionsAndBackExits() {
        for (rtl in listOf(false, true)) {
            val remote = SubtitleDelayRemote()
            remote.focus = SubtitleDelayFocusTarget.SYNC_LINE
            val towardStart = if (rtl) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
            remote.handle(KeyEvent.ACTION_DOWN, towardStart, rtl) { error("Moving focus dispatched a player event") }
            assertEquals(SubtitleDelayFocusTarget.RESET, remote.focus)
            assertFalse(remote.handle(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, rtl) { error("Back must propagate") })
        }
    }
}
