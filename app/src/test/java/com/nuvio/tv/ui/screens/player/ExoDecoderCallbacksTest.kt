@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.tv.ui.screens.player

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import com.nuvio.tv.core.player.LastPlaybackDiagnostics
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import android.view.KeyEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ExoDecoderCallbacksTest {
    @Test
    fun `retiring a decoder cancels its health window before the replacement begins`() = runTest {
        val controller = mockk<PlayerRuntimeController>(relaxed = true)
        every { controller.scope } returns this
        every { controller._uiState } returns MutableStateFlow(PlayerUiState())
        every { controller.exoDecoderCallbacks } returns null
        var timer: Job? = null
        every { controller.stableProgressResetJob } answers { timer }
        every { controller.stableProgressResetJob = any() } answers { timer = firstArg() }
        var oldHealthChecks = 0
        controller.scheduleStableProgressReset {
            oldHealthChecks++
            true
        }
        runCurrent()
        advanceTimeBy(4_000)
        controller.retireDecoderForReplacement()
        advanceTimeBy(1_100)
        runCurrent()
        assertEquals(0, oldHealthChecks)

        var newHealthChecks = 0
        controller.scheduleStableProgressReset {
            newHealthChecks++
            true
        }
        runCurrent()
        advanceTimeBy(5_001)
        runCurrent()
        assertEquals(1, newHealthChecks)
    }

    @Test
    fun `retiring playing decoder clears remote play state before a paused replacement`() {
        val controller = mockk<PlayerRuntimeController>(relaxed = true)
        val state = MutableStateFlow(PlayerUiState(isPlaying = true))
        every { controller._uiState } returns state
        every { controller.exoDecoderCallbacks } returns mockk(relaxed = true)
        controller.retireDecoderForReplacement()
        assertFalse(state.value.isPlaying)
        assertEquals(PlayerRemoteCommand.Send(PlayerEvent.OnPlayPause), playerTransportCommand(
            KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY, 0, state.value,
            canSeek = true, panelOpen = false, skipVisible = false
        ))
    }

    @Test
    fun `prepare delivers immediately while teardown and retired decoders cannot publish into their replacement`() {
        val controller = mockk<PlayerRuntimeController>()
        val first = mockk<ExoPlayer>(relaxed = true)
        val second = mockk<ExoPlayer>(relaxed = true)
        var activePlayer = first
        var registration: ExoDecoderCallbacks? = null
        var diagnostics = mockk<PlayerPlaybackAnalyticsDiagnostics>(relaxed = true)
        val oldDiagnostics = diagnostics
        every { controller._exoPlayer } answers { activePlayer }
        every { controller.isReleasingPlayer } returns false
        every { controller.exoDecoderCallbacks } answers { registration }
        every { controller.exoDecoderCallbacks = any() } answers { registration = firstArg() }
        every { controller.playbackAnalyticsDiagnostics } answers { diagnostics }

        val event = mockk<AnalyticsListener.EventTime>()
        val oldPlayback = slot<Player.Listener>()
        val oldAnalytics = slot<AnalyticsListener>()
        val newAnalytics = slot<AnalyticsListener>()
        every { first.addListener(capture(oldPlayback)) } returns Unit
        every { first.addAnalyticsListener(capture(oldAnalytics)) } answers {
            oldAnalytics.captured.onPlayWhenReadyChanged(event, true, 1)
        }
        every { second.addAnalyticsListener(capture(newAnalytics)) } answers {
            newAnalytics.captured.onPlayWhenReadyChanged(event, true, 1)
        }
        val source = mockk<VodSourceWait.Attempt>()
        fun register(player: ExoPlayer) = controller.registerExoPlaybackCallbacks(
            player, mockk(), LastPlaybackDiagnostics.EMPTY, null, source, liveChannel = false,
            isTunneledPlayback = false, allowEngineFailover = true, startPaused = false
        )

        register(first)
        verify(exactly = 1) { oldDiagnostics.onPlayWhenReadyChanged(event, true, 1) }
        every { first.removeListener(any()) } answers {
            // Media3 teardown may still deliver an already queued callback.
            firstArg<Player.Listener>().onPlaybackStateChanged(Player.STATE_ENDED)
        }
        registration!!.retire()
        val error = mockk<PlaybackException>()
        oldPlayback.captured.onPlayerError(error)
        oldPlayback.captured.onRenderedFirstFrame()

        activePlayer = second
        diagnostics = mockk(relaxed = true)
        val currentDiagnostics = diagnostics
        register(second)
        oldPlayback.captured.onIsPlayingChanged(true)
        oldPlayback.captured.onPlaybackStateChanged(Player.STATE_READY)
        oldPlayback.captured.onPlaybackStateChanged(Player.STATE_ENDED)
        oldPlayback.captured.onRenderedFirstFrame()
        oldPlayback.captured.onPlayerError(error)
        oldAnalytics.captured.onPlayerError(event, error)
        oldAnalytics.captured.onVideoDecoderReleased(event, "old")
        verify(exactly = 1) { oldDiagnostics.onVideoDecoderReleased(event, "old") }
        verify(exactly = 0) { currentDiagnostics.onVideoDecoderReleased(any(), any()) }
        verify(exactly = 0) { source.finish() }
        verify(exactly = 0) { controller.confirmLivePlaybackStarted() }
        verify(exactly = 1) { currentDiagnostics.onPlayWhenReadyChanged(event, true, 1) }
        verify(exactly = 1) { first.removeListener(any()) }
        verify(exactly = 1) { first.removeAnalyticsListener(oldAnalytics.captured) }
    }

    @Test
    fun `replacing and releasing cancels a suspended preparation before its next stage`() = runTest {
        val preparation = DecoderPreparation()
        val events = mutableListOf<String>()
        val gate = CompletableDeferred<Unit>()
        preparation.start(backgroundScope) {
            try {
                gate.await()
                events += "stale source"
            } finally {
                events += "first cancelled"
            }
        }
        runCurrent()
        preparation.start(backgroundScope) {
            events += "replacement preparing"
            try { awaitCancellation() } finally { events += "replacement cancelled" }
        }
        gate.complete(Unit)
        runCurrent()
        preparation.cancel()
        runCurrent()
        assertEquals(listOf("first cancelled", "replacement preparing", "replacement cancelled"), events)
    }
}
