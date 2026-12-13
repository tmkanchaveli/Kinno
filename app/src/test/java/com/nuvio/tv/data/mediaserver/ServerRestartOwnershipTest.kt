package com.nuvio.tv.data.mediaserver

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ServerRestartOwnershipTest {
    private val fake = FakeServerProvider(transcodes = true)
    private val provider = mockk<FakeServerProvider>(relaxed = true) {
        every { id } returns fake.id
        every { displayName } returns fake.displayName
    }
    private val repository = fakeServerRepository(provider)
    private val target = ServerPlaybackTarget(ServerItemRef(repository.second.id, "item"), "file")
    private val started = CompletableDeferred<Unit>()
    private val release = CompletableDeferred<Unit>()

    private fun delayFirstAudioSwitch() {
        coEvery { provider.preparePlayback(any(), any()) } coAnswers {
            val request = secondArg<ServerPlaybackRequest>()
            if (request.audioStreamIndex == 2 && !started.isCompleted) {
                started.complete(Unit)
                release.await()
            }
            fake.preparePlayback(firstArg(), request)
        }
    }

    @Test fun stopDuringTrackPreparationLeavesTheRegistryEmpty() = runTest {
        delayFirstAudioSwitch()
        val player = ServerPlayback(repository.first, backgroundScope) { 1L }
        val original = player.prepare(target)
        val late = async { player.switchAudio(original.url, 2) }
        started.await()
        player.stop(original.url)
        release.complete(Unit)
        assertNull(late.await())
        assertNull(player.session(original.url))
    }

    @Test fun replacingTheSameUrlRejectsLateTrackRepliesAndCleanup() = runTest {
        delayFirstAudioSwitch()
        val player = ServerPlayback(repository.first, backgroundScope) { 1L }
        val original = player.prepare(target)
        val late = async { player.switchAudio(original.url, 2) }
        started.await()
        val replacement = player.prepare(target)
        assertEquals(original.url, replacement.url)
        player.stopIfCurrent(original)
        player.onPlaybackSnapshot(original.url, 9, false, false, isEnded = true, expected = original)
        release.complete(Unit)
        assertNull(late.await())
        assertSame(replacement, player.session(original.url))
    }

    @Test fun switchingBackToTheOriginalAudioWinsOverTheSlowerFirstChoice() = runTest {
        delayFirstAudioSwitch()
        val player = ServerPlayback(repository.first, backgroundScope) { 1L }
        val original = player.prepare(target)
        val stale = async { player.switchAudio(original.url, 2) }
        started.await()
        val last = requireNotNull(player.switchAudio(original.url, 1))
        release.complete(Unit)
        assertNull(stale.await())
        assertSame(last, player.session(last.url))
        assertEquals(1, last.audioTracks.single { it.selected }.index)
    }

    @Test fun aNewSubtitleChoiceKeepsThePendingAudioChoice() = runTest {
        delayFirstAudioSwitch()
        val player = ServerPlayback(repository.first, backgroundScope) { 1L }
        val original = player.prepare(target)
        val stale = async { player.switchAudio(original.url, 2) }
        started.await()
        val last = requireNotNull(player.switchSubtitle(original.url, 3))
        release.complete(Unit)
        assertNull(stale.await())
        assertSame(last, player.session(last.url))
        assertEquals(2, last.audioTracks.single { it.selected }.index)
        assertEquals(3, last.burnInSubtitles.single { it.selected }.index)
    }
}
