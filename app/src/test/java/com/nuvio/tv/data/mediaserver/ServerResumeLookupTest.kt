package com.nuvio.tv.data.mediaserver

import io.mockk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ServerResumeLookupTest {
    private val fake = FakeServerProvider()
    private val provider = mockk<FakeServerProvider>(relaxed = true) {
        every { id } returns fake.id
        every { displayName } returns fake.displayName
    }
    private val repo = fakeServerRepository(provider)
    private val target = ServerPlaybackTarget(ServerItemRef(repo.second.id, "42"), "src-42")
    private val progress = ServerUserState("42", 2_000, 20_000, false, 100)
    private fun prepareImmediately() {
        coEvery { provider.preparePlayback(any(), any()) } coAnswers { fake.preparePlayback(firstArg(), secondArg()) }
    }

    @Test fun overlapsIndependentReadsAndConsumesFreshProgressOnlyOnce() = runTest {
        val player = ServerPlayback(repo.first, backgroundScope) { testScheduler.currentTime }
        val started = CompletableDeferred<Unit>()
        coEvery { provider.details(any(), "42") } coAnswers {
            started.complete(Unit)
            delay(650)
            fake.details(firstArg(), secondArg()).copy(userStates = listOf(progress))
        }
        coEvery { provider.preparePlayback(any(), any()) } coAnswers {
            started.await()
            delay(400)
            fake.preparePlayback(firstArg(), secondArg())
        }
        val source = player.prepare(target, prefetchResume = true)
        assertEquals(400, testScheduler.currentTime)
        assertEquals(progress, player.resumeState(source.url))
        assertEquals(650, testScheduler.currentTime)
        coVerify(exactly = 1) { provider.details(any(), "42") }
        player.resumeState(source.url)
        coVerify(exactly = 2) { provider.details(any(), "42") }
    }

    @Test fun skippedAndExpiredPrefetchUseTheExistingFreshLookup() = runTest {
        var now = 0L
        val player = ServerPlayback(repo.first, backgroundScope) { now }
        prepareImmediately()
        coEvery { provider.details(any(), "42") } coAnswers {
            fake.details(firstArg(), secondArg()).copy(userStates = listOf(progress.copy(positionMs = now)))
        }
        val initial = player.prepare(target)
        coVerify(exactly = 0) { provider.details(any(), "42") }
        player.stop(initial.url)
        val fresh = player.prepare(target, prefetchResume = true)
        runCurrent()
        now = 2_001
        assertEquals(now, player.resumeState(fresh.url)?.positionMs)
        coVerify(exactly = 2) { provider.details(any(), "42") }
    }

    @Test fun backDuringPreparationAndReplacementCancelUnusedLookups() = runTest {
        val player = ServerPlayback(repo.first, backgroundScope) { testScheduler.currentTime }
        val started = CompletableDeferred<Unit>()
        var canceled = 0
        coEvery { provider.details(any(), "42") } coAnswers {
            started.complete(Unit)
            try { awaitCancellation() } finally { canceled++ }
        }
        coEvery { provider.preparePlayback(any(), any()) } coAnswers { awaitCancellation() }
        val opening = launch { player.prepare(target, prefetchResume = true) }
        started.await()
        opening.cancelAndJoin()
        runCurrent()
        assertEquals(1, canceled)
        prepareImmediately()
        val a = player.prepare(target, prefetchResume = true)
        runCurrent()
        val b = player.prepare(target)
        runCurrent()
        assertEquals(2, canceled)
        assertEquals(a.url, b.url)
        assertSame(b, player.session(b.url))
    }

    @Test fun failedPrefetchPreservesNormalResumeLookup() = runTest {
        val player = ServerPlayback(repo.first, backgroundScope) { testScheduler.currentTime }
        prepareImmediately()
        var reads = 0
        coEvery { provider.details(any(), "42") } coAnswers {
            if (++reads == 1) error("fixture failure")
            fake.details(firstArg(), secondArg()).copy(userStates = listOf(progress))
        }
        val selection = player.prepare(target, prefetchResume = true)
        assertEquals(progress, player.resumeState(selection.url))
        assertEquals(2, reads)
    }
}
