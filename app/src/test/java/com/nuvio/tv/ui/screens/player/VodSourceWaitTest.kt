package com.nuvio.tv.ui.screens.player

import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VodSourceWaitTest {
    @Test fun healthySourceWithEarlyBytesAndSlowDecodeNeverOffersAnotherSource() = runTest {
        val wait = VodSourceWait(this)
        val delegate = mockk<TransferListener>(relaxed = true)
        val transfer = VodStartupTransferListener(delegate, null, wait.begin())
        val source = mockk<DataSource>()
        val spec = mockk<DataSpec>()
        transfer.onTransferStart(source, spec, true)
        transfer.onBytesTransferred(source, spec, true, 1)
        advanceTimeBy(12_000)
        assertNull(wait.offer.value)
        verify { delegate.onBytesTransferred(source, spec, true, 1) }
    }

    @Test fun stalledSourceOffersAtEightSecondsAndKeepWaitingDoesNotRestartTimer() = runTest {
        val wait = VodSourceWait(this)
        val ticket = wait.begin()
        val transfer = VodStartupTransferListener(mockk(relaxed = true), null, ticket)
        transfer.onBytesTransferred(mockk(), mockk(), true, 0)
        advanceTimeBy(7_999)
        assertNull(wait.offer.value)
        advanceTimeBy(1)
        runCurrent()
        assertSame(ticket, wait.offer.value)
        assertTrue(ticket.finish())
        advanceTimeBy(4_000)
        transfer.onBytesTransferred(mockk(), mockk(), true, 100)
        assertNull(wait.offer.value)
        assertFalse(ticket.finish())
    }

    @Test fun oldPlayerCannotCancelReplacementAndLeavingCancelsPendingTimer() = runTest {
        val wait = VodSourceWait(this)
        val abandoned = wait.begin()
        advanceTimeBy(4_000)
        val replacement = wait.begin()
        assertFalse(abandoned.finish())
        advanceTimeBy(4_001)
        assertNull(wait.offer.value)
        advanceTimeBy(4_000)
        assertSame(replacement, wait.offer.value)
        assertFalse(abandoned.finish())
        assertTrue(replacement.finish())
        wait.begin()
        wait.clear()
        advanceTimeBy(12_000)
        assertNull(wait.offer.value)
    }

    @Test fun slowSourceWhichStartsBeforeTheViewerChoosesDismissesTheOffer() = runTest {
        val wait = VodSourceWait(this)
        val attempt = wait.begin()
        val transfer = VodStartupTransferListener(mockk(relaxed = true), null, attempt)
        advanceTimeBy(8_001)
        assertSame(attempt, wait.offer.value)
        transfer.onBytesTransferred(mockk(), mockk(), true, 32)
        assertNull(wait.offer.value)
        assertFalse(attempt.finish())
    }

    @Test fun groupedBackupIsTriedOnlyWhenTheSourceHasNoBytesAtTheDeadline() = runTest {
        val wait = VodSourceWait(this)
        var switches = 0
        val healthy = wait.begin { switches++; true }
        advanceTimeBy(7_999)
        assertTrue(healthy.finish())
        advanceTimeBy(10)
        assertEquals(0, switches)

        wait.begin { switches++; true }
        advanceTimeBy(8_001)
        assertEquals(1, switches)
        assertNull(wait.offer.value)

        val withoutBackup = wait.begin { false }
        advanceTimeBy(8_001)
        assertSame(withoutBackup, wait.offer.value)
    }

    @Test fun replacingStalledSourceKeepsOriginalSelectionClockAndRejectsLatePrimaryFrame() {
        var now = 100L
        val events = mutableListOf<VodTimingEvent>()
        val selection = VodStartupAttempt(7, { now }, events::add)
        val primary = selection.beginRun()!!
        now += 8_300
        selection.replaceUnstartedSource()
        primary.mark(VodStage.FIRST_RENDERED)
        val alternate = selection.beginRun()!!
        now += 450
        alternate.mark(VodStage.FIRST_RENDERED)
        assertEquals(8_300L, events.single { it.stage == VodStage.ALTERNATE_SOURCE }.elapsedMs)
        assertEquals(8_750L, events.single { it.stage == VodStage.FIRST_RENDERED }.elapsedMs)
        assertFalse(events.any { it.stage == VodStage.AUTO_RETRY })
    }
}
