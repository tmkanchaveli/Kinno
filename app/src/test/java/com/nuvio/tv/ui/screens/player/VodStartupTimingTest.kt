package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.domain.model.Stream
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.Job

class VodStartupTimingTest {
    private var clock = 4_000L
    private var nextId = 0L
    private val events = mutableListOf<VodTimingEvent>()
    private fun attempt(initial: VodStage = VodStage.SELECTED) =
        VodStartupAttempt(++nextId, { clock }, events::add, initial)

    private fun backup(filename: String) = Stream(
        name = filename, title = null, description = null, url = "https://fixture.invalid/$filename",
        ytId = null, infoHash = null, fileIdx = null, externalUrl = null, behaviorHints = null,
        addonName = "Fixture", addonLogo = null
    )

    @Test fun groupedBackupsAreConsumedOnceInOrder() {
        val selection = attempt()
        val first = backup("first")
        val second = backup("second")
        selection.addPickerBackups(listOf(first, second))
        selection.beginRun()
        assertSame(first, selection.takeStartupBackup())
        selection.replaceUnstartedSource()
        selection.beginRun()
        assertSame(second, selection.takeStartupBackup())
        assertNull(selection.takeStartupBackup())
        assertEquals(1, events.count { it.stage == VodStage.ALTERNATE_SOURCE })
    }

    @Test fun playbackAndCancellationDiscardUntriedBackups() {
        for (stage in listOf(VodStage.FIRST_RENDERED, VodStage.MPV_READY, VodStage.TUNNELED_READY)) {
            val selection = attempt()
            selection.addPickerBackups(listOf(backup("unused")))
            selection.beginRun()!!.mark(stage)
            assertNull(selection.takeStartupBackup())
        }
        val canceled = attempt()
        canceled.addPickerBackups(listOf(backup("unused")))
        canceled.finish(VodStage.CANCELED)
        assertNull(canceled.takeStartupBackup())
    }

    @Test fun groupedRouteLearnsFromFailuresAndActualReadinessOnce() {
        val primary = backup("primary")
        val alternate = backup("alternate")
        val outcomes = mutableListOf<Pair<Stream, Boolean>>()
        val selection = attempt()
        selection.trackGroupedSource(primary) { stream, worked -> outcomes += stream to worked }
        selection.addPickerBackups(listOf(alternate))
        selection.beginRun()
        assertFalse(selection.isStartingBackup())
        assertSame(alternate, selection.takeStartupBackup())
        assertTrue(selection.isStartingBackup())
        selection.replaceUnstartedSource()
        val run = selection.beginRun()!!
        run.mark(VodStage.MPV_READY)
        run.mark(VodStage.FIRST_RENDERED)
        selection.finish(VodStage.CANCELED)
        assertFalse(selection.isStartingBackup())
        assertEquals(listOf(primary to false, alternate to true), outcomes)

        val interrupted = attempt()
        interrupted.trackGroupedSource(primary) { stream, worked -> outcomes += stream to worked }
        interrupted.beginRun()
        interrupted.finish(VodStage.CANCELED)
        assertEquals(2, outcomes.size)
    }

    @Test fun directAndDelayedResolutionUseTheOriginalPressAndRealPresentationTime() {
        for (delay in listOf(0L, 350L)) {
            val selected = attempt()
            clock += delay
            selected.picker(VodStage.RESOLVED)
            clock += 10
            selected.picker(VodStage.HANDOFF)
            val run = selected.beginRun()!!
            clock += 20
            run.mark(VodStage.PREPARE)
            clock += 40
            run.mark(VodStage.FIRST_TRANSFER_BYTES)
            clock += 60
            run.mark(VodStage.TUNNELED_READY)
            clock += 20
            run.mark(VodStage.FIRST_RENDERED, at = clock - 4)
            run.mark(VodStage.FIRST_RENDERED)
            selected.finish(VodStage.CANCELED)
            val marks = events.filter { it.id == selected.id }
            assertEquals(delay, marks.single { it.stage == VodStage.RESOLVED }.elapsedMs)
            assertEquals(delay + 146, marks.single { it.stage == VodStage.FIRST_RENDERED }.elapsedMs)
            assertFalse(marks.any { it.stage == VodStage.CANCELED })
            assertTrue(marks.all { it.line().matches(Regex("id=\\d+ run=\\d+ stage=[a-z_]+ elapsedMs=\\d+ engine=[a-z0-9]+")) })
        }
    }

    @Test fun supersededSelectionAndBackCancelPendingWorkAndRejectLateResolution() {
        val picker = VodPickerSelection { attempt() }
        val a = picker.select()
        val jobA: CompletableJob = Job()
        picker.resolution = jobA
        val b = picker.select()
        assertTrue(jobA.isCancelled)
        assertFalse(picker.owns(a))
        a.picker(VodStage.RESOLVED)
        val jobB: CompletableJob = Job()
        picker.resolution = jobB
        picker.finish(VodStage.CANCELED)
        assertTrue(jobB.isCancelled)
        assertFalse(picker.owns(b))
        b.picker(VodStage.RESOLVED)
        assertEquals(listOf(VodStage.SELECTED, VodStage.REPLACED, VodStage.SELECTED, VodStage.CANCELED), events.map { it.stage })
    }

    @Test fun automaticRetryKeepsOriginAndRejectsOlderEngineCallbacksWhileExplicitRetryStartsFresh() {
        val a = attempt()
        val initial = a.beginRun()!!
        clock += 600
        val retry = a.beginRun()!!
        initial.mark(VodStage.FIRST_RENDERED)
        initial.fail()
        clock += 100
        retry.mark(VodStage.MPV_READY, VodEngine.MPV)
        a.finish(VodStage.CANCELED)
        val b = attempt(VodStage.EXPLICIT_RETRY)
        clock += 10
        b.beginRun()!!.fail()
        assertEquals(700L, events.single { it.stage == VodStage.MPV_READY }.elapsedMs)
        assertEquals(2, events.single { it.stage == VodStage.MPV_READY }.run)
        assertEquals(600L, events.single { it.stage == VodStage.AUTO_RETRY }.elapsedMs)
        assertFalse(events.any { it.stage == VodStage.FIRST_RENDERED })
        assertEquals(10L, events.single { it.stage == VodStage.FAILED }.elapsedMs)
        assertNotEquals(a.id, b.id)
    }

    @Test fun onlyTheMatchingPlayerClaimsTheHandoffOnce() {
        val picker = VodPickerSelection { attempt() }
        val selected = picker.select()
        picker.handoff(selected.id)
        picker.finish(VodStage.CANCELED)
        assertNull(VodStartupTiming.take(9999))
        assertSame(selected, VodStartupTiming.take(selected.id))
        assertNull(VodStartupTiming.take(selected.id))
        assertEquals(listOf(VodStage.SELECTED, VodStage.HANDOFF), events.map { it.stage })
    }

    @Test fun readinessAloneCannotCompleteOrDisqualifyRetries() {
        val selection = attempt()
        val first = selection.beginRun()!!
        first.mark(VodStage.TUNNELED_READY)
        val second = selection.beginRun()!!
        first.mark(VodStage.FIRST_RENDERED)
        second.mark(VodStage.MPV_READY, VodEngine.MPV)
        second.fail()
        assertEquals(VodStage.FAILED, events.last().stage)
        assertFalse(events.any { it.stage == VodStage.FIRST_RENDERED })

        val other = attempt()
        val run = other.beginRun()!!
        run.mark(VodStage.MPV_READY, VodEngine.MPV)
        run.mark(VodStage.PLAYING, VodEngine.MPV)
        other.finish(VodStage.CANCELED)
        assertEquals(VodStage.ENDED_AFTER_PROXY, events.last().stage)
    }

    @Test fun remoteHoldTimeIsIncludedOnlyWhenTheNativeKeyCausedTheActivation() {
        val remote = VodStartupAttempt(++nextId, { clock }, events::add, keyDownMs = clock - 75)
        clock += 25
        remote.picker(VodStage.RESOLVED)
        val pointer = attempt()
        clock += 25
        pointer.picker(VodStage.RESOLVED)
        assertEquals(listOf(100L, 25L), events.filter { it.stage == VodStage.RESOLVED }.map { it.elapsedMs })
        assertEquals(remote.id, events.single { it.stage == VodStage.KEY_DOWN }.id)
    }
}
