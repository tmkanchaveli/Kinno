package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.party.PartyUiState
import com.nuvio.tv.data.local.InternalPlayerEngine
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MpvSeekBrowseTest {
    private class Playback(playing: Boolean, scope: CoroutineScope) {
        val engine = mockk<NuvioMpvSurfaceView>(relaxed = true)
        val timeline = PlayerPlaybackTimeline("movie", { 0L }) {}
        val state = MutableStateFlow(PlayerUiState(isPlaying = playing, showControls = false))
        val controller = mockk<PlayerRuntimeController>(relaxed = true)

        init {
            timeline.setPosition(12_000L)
            every { engine.currentPositionMs() } returns 12_000L
            every { engine.durationMs() } returns 80_000L
            every { engine.isPlayingNow() } returns playing
            every { controller.scope } returns scope
            every { controller._uiState } returns state
            every { controller.transportTimeline } returns timeline
            every { controller.playbackTimeline } returns timeline.state
            every { controller.currentInternalPlayerEngine } returns InternalPlayerEngine.MVP_PLAYER
            every { controller.mpvView } returns engine
            every { controller.mpvMediaSessionPlayer } returns null
            every { controller.hasRenderedFirstFrame } returns true
            every { controller.contentType } returns "movie"
            every { controller.pendingResumeProgress } returns null
            every { controller.offlineResume } returns null
            every { controller.party.state } returns MutableStateFlow(PartyUiState())
            every { controller.party.playback } returns MutableStateFlow(null)
            every { controller.streamSubtitleDelayUs } returns AtomicLong(0)
            every { controller.pendingPreviewSeekPosition = any() } answers {
                state.value = state.value.copy(pendingPreviewSeekPosition = firstArg())
            }
        }
    }

    @Test
    fun browsingWhilePlayingHoldsTheRealClockAndBackResumesWithoutSeeking() = runTest {
        val p = Playback(playing = true, backgroundScope)
        p.controller.onEvent(PlayerEvent.OnBrowseSeekBy(10_000))
        p.controller.onEvent(PlayerEvent.OnBrowseSeekBy(10_000))

        assertEquals(32_000L, p.state.value.pendingPreviewSeekPosition)
        assertEquals(12_000L, p.timeline.state.value.currentPosition)
        assertTrue(p.state.value.showSeekOverlay)
        assertFalse(p.state.value.showControls)
        verify(exactly = 1) { p.engine.setPaused(true) }
        p.controller.onEvent(PlayerEvent.OnCancelPreviewSeek)
        verify(exactly = 1) { p.engine.setPaused(false) }
        verify(exactly = 0) { p.engine.seekToMs(any()) }
        verify(exactly = 0) { p.engine.seekToMsExact(any()) }
        assertFalse(p.state.value.showSeekOverlay)
        assertFalse(p.state.value.seekBrowseActive)
        assertEquals(12_000L, p.timeline.state.value.currentPosition)
    }

    @Test
    fun confirmingAPausedDraftClampsToDurationAndSeeksExactlyOnce() = runTest {
        val p = Playback(playing = false, backgroundScope)
        p.controller.onEvent(PlayerEvent.OnBrowseSeekBy(Long.MAX_VALUE))
        assertEquals(80_000L, p.state.value.pendingPreviewSeekPosition)
        verify(exactly = 0) { p.engine.seekToMsExact(any()) }
        p.controller.onEvent(PlayerEvent.OnCommitPreviewSeek)
        verify(exactly = 1) { p.engine.seekToMsExact(80_000L) }
        verify(exactly = 0) { p.engine.setPaused(any()) }
        assertNull(p.state.value.pendingPreviewSeekPosition)
        assertFalse(p.state.value.seekBrowseActive)
        assertEquals(80_000L, p.timeline.state.value.currentPosition)
    }
}
