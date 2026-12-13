package com.nuvio.tv.ui.screens.player

import android.view.KeyEvent
import androidx.compose.ui.focus.FocusRequester
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerRemoteInputTest {
    private val hidden = PlayerUiState(showControls = false, showPauseOverlay = false)

    @Test fun deniedDockFocusContinuesThroughTheVisibleFallbacks() {
        val progress = mockk<FocusRequester>()
        val skip = mockk<FocusRequester>()
        val next = mockk<FocusRequester>()
        every { progress.requestFocus() } returns false
        every { skip.requestFocus() } throws IllegalStateException("Detached")
        every { next.requestFocus() } returns true
        val focus = PlayerRemoteFocus(progress, skip, next)
        var hideCount = 0
        focus.moveUp(canSeek = true, skipVisible = true, autoPlay = true) { hideCount++ }
        assertEquals(0, hideCount)
        verify(exactly = 1) { next.requestFocus() }
        every { next.requestFocus() } returns false
        focus.moveUp(canSeek = true, skipVisible = true, autoPlay = true) { hideCount++ }
        assertEquals(1, hideCount)
    }

    private fun press(code: Int, state: PlayerUiState = hidden, seek: Boolean = true, panel: Boolean = false,
                      skip: Boolean = false, repeat: Int = 0, action: Int = KeyEvent.ACTION_DOWN) =
        playerTransportCommand(action, code, repeat, state, seek, panel, skip)

    @Test fun backBelongsToPostPlayUnlessEscapeWasPressed() {
        fun preview(code: Int, action: Int, post: Boolean) = playerRemotePreview(action, code, post, false, false)
        assertEquals(PlayerRemoteCommand.Consume, preview(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_DOWN, false))
        assertEquals(PlayerRemoteCommand.Back, preview(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_UP, false))
        assertNull(preview(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_UP, true))
        assertEquals(PlayerRemoteCommand.Back, preview(KeyEvent.KEYCODE_ESCAPE, KeyEvent.ACTION_UP, true))
    }

    @Test fun captionsToggleOnReleaseAndRespectAnExistingPanel() {
        fun captions(action: Int, delay: Boolean, panel: Boolean) =
            playerRemotePreview(action, KeyEvent.KEYCODE_CAPTIONS, false, delay, panel)
        assertEquals(PlayerRemoteCommand.Consume, captions(KeyEvent.ACTION_DOWN, false, false))
        assertEquals(PlayerRemoteCommand.Consume, captions(KeyEvent.ACTION_UP, false, true))
        assertEquals(PlayerRemoteCommand.Send(PlayerEvent.OnShowSubtitleOverlay), captions(KeyEvent.ACTION_UP, false, false))
        assertEquals(PlayerRemoteCommand.Send(PlayerEvent.OnHideSubtitleDelayOverlay), captions(KeyEvent.ACTION_UP, true, true))
    }

    @Test fun dvrScrubCommitsOnReleaseAndMediaKeysSeekImmediately() {
        val delta = PlayerScrubRates.deltaMsForKeyRepeat(6, true)
        val dvr = hidden.copy(isLive = true)
        assertEquals(PlayerRemoteCommand.Send(PlayerEvent.OnPreviewSeekBy(delta)), press(KeyEvent.KEYCODE_DPAD_RIGHT, dvr, repeat = 6))
        assertEquals(PlayerRemoteCommand.Send(PlayerEvent.OnCommitPreviewSeek), press(KeyEvent.KEYCODE_DPAD_RIGHT, dvr, action = KeyEvent.ACTION_UP))
        assertNull(press(KeyEvent.KEYCODE_DPAD_RIGHT, action = KeyEvent.ACTION_UP))
        assertEquals(PlayerRemoteCommand.Send(PlayerEvent.OnSeekBy(-delta)), press(KeyEvent.KEYCODE_MEDIA_REWIND, repeat = 6))
        assertNull(press(KeyEvent.KEYCODE_DPAD_LEFT, seek = false))
        assertNull(press(KeyEvent.KEYCODE_DPAD_LEFT, state = hidden.copy(showControls = true)))
        assertNull(press(KeyEvent.KEYCODE_DPAD_LEFT, seek = false, action = KeyEvent.ACTION_UP))
    }

    @Test fun pauseAndMediaKeysKeepFocusedControlAndPanelOwnership() {
        val paused = hidden.copy(showPauseOverlay = true)
        assertNull(press(KeyEvent.KEYCODE_DPAD_CENTER, paused))
        assertEquals(PlayerRemoteCommand.Send(PlayerEvent.OnPlayPause), press(KeyEvent.KEYCODE_DPAD_CENTER, paused.copy(isLive = true)))
        assertEquals(PlayerRemoteCommand.Send(PlayerEvent.OnDismissPauseOverlay), press(KeyEvent.KEYCODE_DPAD_LEFT, paused))
        assertEquals(PlayerRemoteCommand.Consume, press(KeyEvent.KEYCODE_MEDIA_PAUSE, paused))
        assertEquals(PlayerRemoteCommand.Exit, press(KeyEvent.KEYCODE_MEDIA_STOP, paused))
        assertEquals(PlayerRemoteCommand.Exit, press(KeyEvent.KEYCODE_MEDIA_STOP))
        assertNull(press(KeyEvent.KEYCODE_MEDIA_STOP, panel = true))
        assertEquals(PlayerRemoteCommand.Consume, press(KeyEvent.KEYCODE_MEDIA_PLAY, hidden.copy(isPlaying = true)))
        assertEquals(PlayerRemoteCommand.Consume, press(KeyEvent.KEYCODE_MEDIA_PAUSE))
    }

    @Test fun directionShowsDockThenLeavesChildFocusAlone() {
        val shown = hidden.copy(showControls = true)
        assertEquals(PlayerRemoteCommand.Send(PlayerEvent.OnToggleControls), press(KeyEvent.KEYCODE_DPAD_UP))
        assertEquals(PlayerRemoteCommand.Send(PlayerEvent.OnToggleControls), press(KeyEvent.KEYCODE_DPAD_DOWN))
        assertNull(press(KeyEvent.KEYCODE_DPAD_DOWN, shown))
        assertEquals(PlayerRemoteCommand.FocusControls, press(KeyEvent.KEYCODE_DPAD_UP, shown))
        assertEquals(PlayerRemoteCommand.ToggleInfo, press(KeyEvent.KEYCODE_INFO))
        assertNull(press(KeyEvent.KEYCODE_MEDIA_NEXT))
    }
}
