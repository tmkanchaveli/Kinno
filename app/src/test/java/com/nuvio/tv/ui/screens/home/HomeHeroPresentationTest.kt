package com.nuvio.tv.ui.screens.home

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class HomeHeroPresentationTest {
    @Test fun onlyAnIsolatedShortReleaseOntoAnAdjacentCardCountsAsATap() {
        val tap = HomeHeroTap()
        fun begin(repeat: Int = 0, lastMove: Long = 100, settled: Boolean = true) {
            tap.down(1_000, 21, repeat, "catalog", 2, lastMove, settled)
        }
        fun finish(end: Long = 1_030, code: Int = 21, row: String = "catalog", index: Int = 1): Boolean {
            tap.release(1_000, end, code)
            return tap.takeFor(row, index, end)
        }

        begin()
        assertTrue(finish())
        assertFalse(finish())
        begin()
        assertFalse(finish(end = 1_130))
        begin()
        begin(repeat = 1)
        assertFalse(finish())
        begin(lastMove = 900)
        assertFalse(finish())
        begin(settled = false)
        assertFalse(finish())
        begin()
        assertFalse(finish(code = 22))
        begin()
        assertFalse(finish(row = "continue_watching"))
        begin()
        assertFalse(finish(index = 0))
        begin()
        assertFalse(finish(index = 2))
        assertTrue(tap.takeFor("catalog", 1, 1_050))
        assertFalse(tap.takeFor("catalog", 1, 1_060))
        begin()
        assertFalse(finish(index = 2))
        assertFalse(tap.takeFor("catalog", 1, 1_130))
        begin()
        assertFalse(finish(index = 2))
        tap.cancel()
        assertFalse(tap.takeFor("catalog", 1, 1_050))
        begin()
        tap.cancel()
        assertFalse(finish())
    }

    @Test fun isolatedTapUsesOneDwellAndRapidRepeatsPublishOnlyTheLastPoster() = runTest {
        val requests = MutableStateFlow(HomeHeroCommitRequest.Idle)
        val commits = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            requests.settledHomeHeroKeys { testScheduler.currentTime }.collect { commits += it }
        }
        var previous = 0L
        fun focus(key: String) {
            val now = testScheduler.currentTime
            requests.value = HomeHeroCommitRequest(key, false, now, homeHeroFocusDwell(previous, now))
            previous = now
            runCurrent()
        }
        advanceTimeBy(1_000)
        focus("A")
        advanceTimeBy(129); runCurrent()
        assertTrue(commits.isEmpty())
        advanceTimeBy(1); runCurrent()
        assertEquals(listOf("A"), commits)
        advanceTimeBy(1_000)
        focus("B")
        advanceTimeBy(90); focus("C")
        advanceTimeBy(90); focus("D")
        advanceTimeBy(399); runCurrent()
        assertEquals(listOf("A"), commits)
        advanceTimeBy(1); runCurrent()
        assertEquals(listOf("A", "D"), commits)
    }

    @Test fun returningToSettledCardCancelsOtherPosterAndNextSelectionReceivesItsOwnDwell() = runTest {
        var pendingReads = 0
        fun select(key: String) = HomeHeroCommitRequest.forSelection(key, "first") { pending ->
            pendingReads++
            HomeHeroCommitRequest(pending, false, testScheduler.currentTime, 450)
        }
        val requests = MutableStateFlow(select("first"))
        val committed = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            requests.settledHomeHeroKeys { testScheduler.currentTime }.collect { committed.add(it) }
        }
        requests.value = select("second")
        runCurrent()
        advanceTimeBy(100)
        requests.value = select("first")
        runCurrent()
        advanceTimeBy(500)
        assertEquals(HomeHeroCommitRequest.Idle, requests.value)
        assertEquals(1, pendingReads)
        assertTrue(committed.isEmpty())

        requests.value = select("third")
        runCurrent()
        advanceTimeBy(449)
        assertTrue(committed.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertEquals(2, pendingReads)
        assertEquals(listOf("third"), committed)
    }

    @Test fun scrollCompletionUsesRemainingPosterDwellInsteadOfRestartingIt() = runTest {
        val requests = MutableStateFlow(HomeHeroCommitRequest("poster", true, 0, 450))
        val committed = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            requests.settledHomeHeroKeys { testScheduler.currentTime }.collect { committed.add(it) }
        }
        advanceTimeBy(280)
        requests.value = requests.value.copy(scrolling = false)
        runCurrent()
        advanceTimeBy(169)
        assertTrue(committed.isEmpty())
        advanceTimeBy(1); runCurrent()
        assertEquals(listOf("poster"), committed)
    }

    @Test fun travellingAcrossPostersCancelsIntermediateScenePublications() = runTest {
        val requests = MutableStateFlow(HomeHeroCommitRequest("first", false, 0, 450))
        val committed = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            requests.settledHomeHeroKeys { testScheduler.currentTime }.collect { committed.add(it) }
        }
        advanceTimeBy(300)
        requests.value = HomeHeroCommitRequest("second", false, 300, 450)
        runCurrent(); advanceTimeBy(300)
        requests.value = HomeHeroCommitRequest("last", false, 600, 450)
        runCurrent(); advanceTimeBy(449)
        assertTrue(committed.isEmpty())
        advanceTimeBy(1); runCurrent()
        assertEquals(listOf("last"), committed)
    }

    @Test fun scrollingPastDeadlineWaitsForStopThenCommitsWithoutAnotherDwell() = runTest {
        val requests = MutableStateFlow(HomeHeroCommitRequest("poster", false, 0, 450))
        val committed = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            requests.settledHomeHeroKeys { testScheduler.currentTime }.collect { committed.add(it) }
        }
        advanceTimeBy(400)
        requests.value = requests.value.copy(scrolling = true)
        runCurrent(); advanceTimeBy(300)
        assertTrue(committed.isEmpty())
        requests.value = requests.value.copy(scrolling = false)
        runCurrent()
        assertEquals(listOf("poster"), committed)
    }

    @Test fun removingSelectionCancelsPendingCommitAndHiddenPageCannotPublishLate() = runTest {
        val requests = MutableStateFlow(HomeHeroCommitRequest("old", false, 0, 450))
        val committed = mutableListOf<String>()
        val page = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            requests.settledHomeHeroKeys { testScheduler.currentTime }.collect { committed.add(it) }
        }
        advanceTimeBy(200)
        requests.value = requests.value.copy(itemKey = null)
        runCurrent(); advanceTimeBy(500)
        assertTrue(committed.isEmpty())
        requests.value = HomeHeroCommitRequest("new", false, 700, 450)
        runCurrent(); advanceTimeBy(200)
        page.cancel(); runCurrent(); advanceTimeBy(500)
        assertTrue(committed.isEmpty())
    }
}
