package com.nuvio.tv.data.repository

import com.nuvio.tv.data.local.ProfileStorageOwner
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.ui.screens.player.PlayerRuntimeController
import com.nuvio.tv.ui.screens.player.loadSavedProgressSuspend
import io.mockk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ResumeProgressChecksTest {
    private val owner = ProfileStorageOwner(1, 1, 1)

    @Test fun aNewVisitAndItsPlayerShareTheNewReadEvenIfThePreviousVisitWasRecent() = runTest {
        val checks = ResumeProgressChecks(this) { testScheduler.currentTime }
        var calls = 0
        assertTrue(checks.check(owner, true) { calls++; true })
        assertTrue(checks.check(owner, false) { fail("player should reuse its title visit"); false })
        val allow = CompletableDeferred<Boolean>()
        val visit = async { checks.check(owner, true) { calls++; allow.await() } }
        runCurrent()
        val player = async { checks.check(owner, false) { fail("duplicate pull"); false } }
        runCurrent()
        assertFalse(player.isCompleted)
        allow.complete(true)
        assertTrue(visit.await())
        assertTrue(player.await())
        assertEquals(2, calls)
        assertTrue(checks.check(owner.copy(slotGeneration = 2), false) { calls++; true })
        assertEquals(3, calls)
    }

    @Test fun failedOrTimedOutCheckDoesNotMarkBookmarksFresh() = runTest {
        val checks = ResumeProgressChecks(this) { testScheduler.currentTime }
        assertTrue(checks.check(owner, true) { true })
        assertFalse(checks.check(owner, true) { awaitCancellation() })
        var retried = false
        assertTrue(checks.check(owner, false) { retried = true; true })
        assertTrue(retried)
    }

    @Test fun normalPlayerReadsNewerRewindAndForwardForExactProfileAndEpisode() = runTest {
        val original = WatchProgress("fixture", "series", "Fixture", null, null, null,
            "fixture:1:2", 1, 2, "Episode 2", 60_000, 600_000, 100)
        val saved = MutableStateFlow<WatchProgress?>(original)
        val player = mockk<PlayerRuntimeController>(relaxed = true)
        val repository = player.watchProgressRepository
        every { player.profileId } returns 2
        every { player.contentType } returns "series"
        every { player.contentId } returns "fixture"
        every { player.currentStreamUrl } returns "https://fixture.invalid/episode"
        every { player.serverPlayback.isServerSource(any()) } returns false
        every { repository.getEpisodeProgress("fixture", 1, 2, 2) } returns saved
        for (target in listOf(25_000L, 90_000L)) {
            val next = original.copy(position = target, lastWatched = saved.value!!.lastWatched + 1)
            coEvery { repository.refreshResumeProgress(2, false) } coAnswers { saved.value = next; true }
            player.loadSavedProgressSuspend(1, 2)
            verify { player.pendingResumeProgress = next }
        }
        coVerify(exactly = 2) { repository.refreshResumeProgress(2, false) }
    }

    @Test fun newTitleAndLocalFileSkipTheNetworkAndSlowResumeUsesItsLocalBookmark() = runTest {
        val bookmark = WatchProgress("fixture", "movie", "Fixture", null, null, null,
            "fixture", null, null, null, 60_000, 600_000, 100)
        val saved = MutableStateFlow<WatchProgress?>(null)
        val player = mockk<PlayerRuntimeController>(relaxed = true)
        val repository = player.watchProgressRepository
        every { player.profileId } returns 1
        every { player.contentId } returns "fixture"
        every { player.contentType } returns "movie"
        every { player.serverPlayback.isServerSource(any()) } returns false
        every { repository.getProgress("fixture", 1) } returns saved
        every { player.currentStreamUrl } returns "https://fixture.invalid/media"
        player.loadSavedProgressSuspend(null, null)
        saved.value = bookmark
        every { player.currentStreamUrl } returns "file:///fixture.mp4"
        player.loadSavedProgressSuspend(null, null)
        coVerify(exactly = 0) { repository.refreshResumeProgress(any(), any()) }
        every { player.currentStreamUrl } returns "https://fixture.invalid/media"
        coEvery { repository.refreshResumeProgress(1, false) } coAnswers { awaitCancellation() }
        coEvery { repository.openOfflineResume(bookmark, 1) } returns null
        val start = testScheduler.currentTime
        player.loadSavedProgressSuspend(null, null)
        assertEquals(900L, testScheduler.currentTime - start)
        verify(exactly = 2) { player.pendingResumeProgress = bookmark }
    }
}
