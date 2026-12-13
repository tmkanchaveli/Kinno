package com.nuvio.tv.ui.screens.livetv

import androidx.lifecycle.viewModelScope
import com.nuvio.tv.MainDispatcherRule
import com.nuvio.tv.core.livetv.*
import io.mockk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LiveTvRetainedPlaybackTest {
    @get:Rule val main = MainDispatcherRule(UnconfinedTestDispatcher())
    private val source = LiveTvSource("fixture", "Fixture", LiveTvSourceType.M3U_URL, "https://fixture.invalid/list")
    private val channel = LiveTvChannel("one", "One", "https://fixture.invalid/video", sourceId = source.id)
    private val state = MutableStateFlow(LiveTvState(profileId = 1, storageVersion = 4,
        settings = LiveTvSettings(sources = listOf(source))))
    private val repository = mockk<LiveTvRepository>(relaxed = true)
    private val models = mutableListOf<LiveTvViewModel>()
    private fun model(): LiveTvViewModel {
        every { repository.state } returns state
        every { repository.isPlaybackCurrent(any(), any(), any(), any()) } answers {
            secondArg<Int>() == state.value.profileId && thirdArg<Long>() == state.value.storageVersion
        }
        return LiveTvViewModel(repository).also(models::add)
    }
    @After fun cleanUp() { models.forEach { it.viewModelScope.cancel() } }
    private suspend fun noQueuedEvent(model: LiveTvViewModel) {
        assertNull(withTimeoutOrNull(150) { model.playback.first() })
    }

    @Test fun preparationFinishingAfterHideCannotReplayOnReturn() = runBlocking {
        val started = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>(); val completed = CompletableDeferred<Unit>()
        coEvery { repository.preparePlayback(any(), any(), any()) } coAnswers {
            withContext(NonCancellable) { started.complete(Unit); release.await(); completed.complete(Unit); channel }
        }
        val model = model()
        model.play(channel)
        withTimeout(2_000) { started.await() }
        model.cancelPendingPlayback()
        release.complete(Unit)
        withTimeout(2_000) { completed.await() }
        noQueuedEvent(model)
        assertFalse(model.busy.value)
        assertNull(model.error.value)
    }

    @Test fun hiddenPageDrainsQueuedLaunchButFreshExplicitPlayStillWorks() = runBlocking {
        coEvery { repository.preparePlayback(any(), any(), any()) } returns channel
        val model = model()
        model.play(channel)
        withTimeout(2_000) { model.busy.first { !it } }
        model.cancelPendingPlayback()
        noQueuedEvent(model)
        model.play(channel)
        assertEquals(channel, withTimeout(2_000) { model.playback.first() }.channel)
    }

    @Test fun profileChangeInvalidatesLatePlaybackWithoutReportingCancellationAsFailure() = runBlocking {
        val started = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>(); val completed = CompletableDeferred<Unit>()
        coEvery { repository.preparePlayback(any(), any(), any()) } coAnswers {
            withContext(NonCancellable) { started.complete(Unit); release.await(); completed.complete(Unit); channel }
        }
        val model = model()
        model.play(channel)
        withTimeout(2_000) { started.await() }
        state.value = state.value.copy(profileId = 2)
        release.complete(Unit)
        withTimeout(2_000) { completed.await() }
        noQueuedEvent(model)
        assertNull(model.error.value)
    }

    @Test fun deactivationDoesNotCancelFavoriteWrite() = runBlocking {
        val started = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        coEvery { repository.toggleFavorite(any(), any(), any()) } coAnswers { started.complete(Unit); release.await(); true }
        val model = model()
        model.favorite(channel)
        withTimeout(2_000) { started.await() }
        model.cancelPendingPlayback()
        assertTrue(model.busy.value)
        release.complete(Unit)
        withTimeout(2_000) { model.busy.first { !it } }
        coVerify(exactly = 1) { repository.toggleFavorite(channel.id, 1, 4) }
        assertNull(model.error.value)
    }

    @Test fun deactivationDoesNotCancelSourceSaveOrItsSuccessCallback() = runBlocking {
        val started = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>(); val saved = CompletableDeferred<Unit>()
        coEvery { repository.saveSource(any(), any(), any()) } coAnswers { started.complete(Unit); release.await() }
        val model = model()
        model.saveSource(source) { saved.complete(Unit) }
        withTimeout(2_000) { started.await() }
        model.cancelPendingPlayback()
        assertTrue(model.busy.value)
        release.complete(Unit)
        withTimeout(2_000) { saved.await() }
        coVerify(exactly = 1) { repository.saveSource(source, 1, 4) }
        assertNull(model.error.value)
    }
}
