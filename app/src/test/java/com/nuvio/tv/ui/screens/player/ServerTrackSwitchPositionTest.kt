package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.data.mediaserver.ServerPlayback
import com.nuvio.tv.data.mediaserver.ServerPlaybackSession
import io.mockk.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.Assert.*

class ServerTrackSwitchPositionTest {
    @Test fun seekDuringTrackPreparationIsUsedWhenTheReplacementStarts() = runTest {
        val controller = mockk<PlayerRuntimeController>(relaxed = true)
        val server = mockk<ServerPlayback>()
        val original = mockk<ServerPlaybackSession>()
        val replacement = mockk<ServerPlaybackSession> {
            every { url } returns "new.m3u8"
            every { headers } returns emptyMap()
            every { subtitles } returns emptyList()
        }
        val ui = MutableStateFlow(PlayerUiState())
        val timeline = MutableStateFlow(PlaybackTimelineState(currentPosition = 600_000L))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var job: Job? = null
        var owner: ServerPlaybackSession? = original
        every { controller.scope } returns this
        val transport = PlayerTransportState(PlayerSourceTransport("original.m3u8", mapOf("X-Old" to "value"),
            mapOf("Content-Type" to "video/mp4"), "previous.mp4", "previous:3", "video/mp4"))
        val budget = PlaybackRetryBudget()
        budget.reserveStartup()
        budget.reservePlayback()
        assertTrue(budget.reserveParsingProbe())
        every { controller.transport } returns transport
        every { controller.retryBudget } returns budget
        every { controller.currentStreamUrl } returns "original.m3u8"
        every { controller.serverPlayback } returns server
        every { controller._uiState } returns ui
        every { controller.playbackTimeline } returns timeline
        every { controller.serverTrackSwitchJob } answers { job }
        every { controller.serverTrackSwitchJob = any() } answers { job = firstArg() }
        every { controller.reportedServerSession } answers { owner }
        every { controller.reportedServerSession = any() } answers { owner = firstArg() }
        every { controller.serverAudioChosenByUser } returns true
        every { server.session("original.m3u8") } returns original
        every { server.session("new.m3u8") } returns replacement
        every { server.audioTracks("new.m3u8") } returns emptyList()
        every { server.burnInSubtitles("new.m3u8") } returns emptyList()
        every { server.stopIfCurrent(replacement) } just Runs
        coEvery { server.switchAudio("original.m3u8", 2) } coAnswers {
            entered.complete(Unit)
            release.await()
            replacement
        }

        mockkStatic("com.nuvio.tv.ui.screens.player.PlayerRuntimeControllerObserversKt")
        try {
            every { controller.scheduleDeferredPlayerReinitialize(any(), any()) } just Runs
            controller.selectServerAudio(2)
            entered.await()
            timeline.value = timeline.value.copy(currentPosition = 900_000L)
            release.complete(Unit)
            job!!.join()
            assertEquals("new.m3u8", transport.current.url)
            assertEquals(emptyMap<String, String>(), transport.current.requestHeaders)
            assertEquals(emptyMap<String, String>(), transport.current.responseHeaders)
            assertNull(transport.current.filename)
            assertNull(transport.current.cacheKey)
            assertEquals(androidx.media3.common.MimeTypes.APPLICATION_M3U8, transport.current.mimeType)
            assertEquals(1, budget.startupAttempts)
            assertEquals(1, budget.playbackAttempts)
            assertFalse(budget.reserveParsingProbe())
            verify(exactly = 1) { controller.scheduleDeferredPlayerReinitialize(900_000L, false) }
            verify(exactly = 0) { controller.scheduleDeferredPlayerReinitialize(600_000L, false) }
            controller.stopServerPlayback() // A Back press before the next position poll still retires the new session.
            verify(exactly = 1) { server.stopIfCurrent(replacement) }
        } finally {
            unmockkStatic("com.nuvio.tv.ui.screens.player.PlayerRuntimeControllerObserversKt")
        }
    }
}
