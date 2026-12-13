package com.nuvio.tv.ui.screens.player

import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import io.mockk.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VodSamePlayerRetryTest {
    @Test fun samePlayerReprepareShowsAnotherAttemptAndRejectsLateFrames() = runTest {
        val events = mutableListOf<VodTimingEvent>()
        val timing = VodStartupAttempt(42, { testScheduler.currentTime + 100 }, events::add)
        val listener = timing.beginRun()!!
        listener.mark(VodStage.PREPARE)
        val player = mockk<ExoPlayer>(relaxed = true)
        val subject = mockk<PlayerRuntimeController>(relaxed = true)
        every { subject.scope } returns this
        every { subject._uiState } returns MutableStateFlow(PlayerUiState())
        every { subject._exoPlayer } returns player
        every { subject.errorRetryJob } returns null
        every { subject.retryBudget } returns PlaybackRetryBudget()
        every { subject.vodStartup } returns timing

        assertTrue(subject.attemptAutoRetry(
            PlaybackException("fixture", null, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED),
            "fixture"
        ))
        advanceUntilIdle()
        verify(exactly = 1) { player.prepare() }
        listener.mark(VodStage.FIRST_RENDERED, at = 101)
        listener.mark(VodStage.FIRST_RENDERED, at = testScheduler.currentTime + 140)
        assertEquals(2, events.last { it.stage == VodStage.PREPARE }.run)
        assertEquals(listOf(2), events.filter { it.stage == VodStage.AUTO_RETRY }.map { it.run })
        assertEquals(testScheduler.currentTime + 40, events.single { it.stage == VodStage.FIRST_RENDERED }.elapsedMs)
    }

    @Test fun lateBytesFromTheOldTransferCannotSatisfyTheNewPrepare() {
        val events = mutableListOf<VodTimingEvent>()
        val timing = VodStartupAttempt(1, { 100 }, events::add)
        val run = timing.beginRun()!!
        val delegate = mockk<TransferListener>(relaxed = true)
        val network = VodStartupTransferListener(delegate, run)
        val old = mockk<DataSource>()
        val new = mockk<DataSource>()
        val spec = mockk<DataSpec>()
        network.onTransferStart(old, spec, true)
        timing.samePlayerPrepare()
        network.onTransferStart(new, spec, true)
        network.onBytesTransferred(old, spec, true, 100)
        assertFalse(events.any { it.stage == VodStage.FIRST_TRANSFER_BYTES })
        network.onBytesTransferred(new, spec, true, 100)
        network.onBytesTransferred(new, spec, true, 200)
        verify(exactly = 3) { delegate.onBytesTransferred(any(), spec, true, any()) }
        assertEquals(2, events.single { it.stage == VodStage.FIRST_TRANSFER_BYTES }.run)
    }
}
