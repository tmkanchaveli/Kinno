package com.nuvio.tv.data.repository

import com.nuvio.tv.core.player.PlaybackProgressWrites
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.ui.screens.player.PlayerRuntimeController
import com.nuvio.tv.ui.screens.player.loadSavedProgressSuspend
import com.nuvio.tv.ui.screens.player.saveWatchProgressInternal
import com.nuvio.tv.domain.repository.OfflineResume
import io.mockk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UnsafeFallbackSaveTest {
    @Test fun passiveExitAfterTimeoutCannotOverwriteANewerRemoteEpisode() = runTest {
        val saved = WatchProgress("fixture", "series", "Fixture", null, null, null,
            "fixture:1:2", 1, 2, "Episode", 99_000, 600_000, 100)
        val player = mockk<PlayerRuntimeController>(relaxed = true)
        val repository = player.watchProgressRepository
        every { player.contentType } returns "series"
        every { player.contentId } returns "fixture"
        every { player.currentVideoId } returns "fixture:1:2"
        every { player.currentSeason } returns 1
        every { player.currentEpisode } returns 2
        every { player.profileId } returns 1
        every { player.currentStreamUrl } returns "https://fixture.invalid/episode"
        every { player.serverPlayback.isServerSource(any()) } returns false
        every { player.scope } returns this
        every { player.progressWrites } returns PlaybackProgressWrites()
        every { player.playbackTimeline.value.isLive } returns false
        every { repository.getEpisodeProgress("fixture", 1, 2, 1) } returns MutableStateFlow(saved)
        coEvery { repository.refreshResumeProgress(1, false) } coAnswers { awaitCancellation() }
        coEvery { repository.normalizeParentContentId("fixture", "fixture:1:2", 1) } returns "fixture"
        val guarded = OfflineResume(saved, saved, "fixture-session")
        var active: OfflineResume? = null
        every { player.offlineResume } answers { active }
        every { player.offlineResume = any() } answers { active = firstArg() }
        coEvery { repository.openOfflineResume(saved, 1) } returns guarded
        val actual = slot<WatchProgress>()
        coEvery { repository.saveProgress(capture(actual), 1, true) } returns Unit
        player.loadSavedProgressSuspend(1, 2)
        player.saveWatchProgressInternal(104_000, 600_000, syncRemote = true)
        runCurrent()
        coVerify(exactly = 1) { repository.saveOfflineResume(guarded, match { it.position == 104_000L }, 1, true) }
        assertFalse("An automatic save may not supersede the unseen remote revision at 151s / revision 200",
            actual.isCaptured && actual.captured.lastWatched >= 200)
    }
}
