package com.nuvio.tv.ui.screens.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlaybackException
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.Video
import io.mockk.*
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerRecoveryAndSelectionTest {
    @Test
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun onlyReportedVideoFormatLimitsReplaceTheDetailedRecoveryMessage() {
        val video = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H265).setWidth(3840).setHeight(2160).build()
        val audio = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AC3).build()
        fun failure(format: Format, support: Int) = ExoPlaybackException.createForRenderer(
            IllegalStateException("decoder diagnostic"), "renderer", 0, format, support, false,
            PlaybackException.ERROR_CODE_DECODING_FAILED
        )
        assertEquals("3840 × 2160", failure(video, C.FORMAT_EXCEEDS_CAPABILITIES).unsupportedVideoFormatLabel())
        assertNull(failure(video, C.FORMAT_HANDLED).unsupportedVideoFormatLabel())
        assertNull(failure(audio, C.FORMAT_EXCEEDS_CAPABILITIES).unsupportedVideoFormatLabel())
    }

    @Test fun torrentHandoffFromHttpStartsWithItsOwnFileHeadersCacheAndRetryBudget() = runTest {
        val torrentFunctions = "com.nuvio.tv.ui.screens.player.PlayerRuntimeControllerTorrentKt"
        val preparationFunctions = "com.nuvio.tv.ui.screens.player.PlayerRuntimeControllerScrobbleKt"
        mockkStatic(torrentFunctions, preparationFunctions)
        try {
            val controller = mockk<PlayerRuntimeController>(relaxed = true)
            val budget = PlaybackRetryBudget()
            val uiState = MutableStateFlow(PlayerUiState(seekBrowseWasPlaying = true, pendingPreviewSeekPosition = 20_000L))
            every { controller._uiState } returns uiState
            repeat(PlaybackRetryBudget.MAX_ATTEMPTS) { budget.reserveStartup(); budget.reservePlayback() }
            assertTrue(budget.reserveParsingProbe())
            val pendingRetry = Job()
            every { controller.retryBudget } returns budget
            every { controller.errorRetryJob } returns pendingRetry
            every { controller.torrentStreamJob } returns null
            every { controller.scope } returns this@runTest
            every { controller.currentStreamBingeGroup } returns null
            val transport = PlayerTransportState(PlayerSourceTransport("https://fixture.invalid/playlist",
                mapOf("X-Edition" to "previous"), mapOf("Content-Type" to MimeTypes.APPLICATION_M3U8),
                "old.m3u8", "previous-file", MimeTypes.APPLICATION_M3U8))
            every { controller.transport } returns transport
            every { controller.observeTorrentState() } just Runs
            every { controller.preparePlaybackBeforeStart(any(), any(), any()) } just Runs
            val hash = "ABCD".repeat(10)
            val localUrl = "http://127.0.0.1/stream"
            val request = TorrentPlaybackRequest(hash, 2, "episode.mkv", listOf("tracker:udp://fixture.invalid", "dht:other"))
            coEvery { controller.startTorrentStream(hash, 2, "episode.mkv", listOf("udp://fixture.invalid")) } returns localUrl
            controller.launchTorrentSourceStream(request)
            assertFalse(uiState.value.seekBrowseActive)
            assertNull(uiState.value.pendingPreviewSeekPosition)
            assertTrue(pendingRetry.isCancelled)
            assertEquals(1, budget.reserveStartup())
            assertEquals(1, budget.reservePlayback())
            assertTrue(budget.reserveParsingProbe())
            runCurrent()
            assertEquals(localUrl, transport.current.url)
            assertEquals(emptyMap<String, String>(), transport.current.requestHeaders)
            assertEquals(emptyMap<String, String>(), transport.current.responseHeaders)
            assertEquals("episode.mkv", transport.current.filename)
            assertEquals(MimeTypes.VIDEO_MATROSKA, transport.current.mimeType)
            assertEquals("${hash.lowercase()}:2", transport.current.cacheKey)
            verify { controller.preparePlaybackBeforeStart(localUrl, emptyMap(), true) }

            // With no file index or type hint, let the local response identify the file.
            coEvery { controller.startTorrentStream(hash, null, null, emptyList()) } returns localUrl
            controller.launchTorrentSourceStream(TorrentPlaybackRequest(hash, null, null, null))
            runCurrent()
            assertNull(transport.current.cacheKey)
            assertNull(transport.current.mimeType)
        } finally {
            unmockkStatic(torrentFunctions, preparationFunctions)
        }
    }

    @Test fun manualTorrentRetryKeepsTheSelectedFileAndTrackersAcrossTeardown() {
        val torrentFunctions = "com.nuvio.tv.ui.screens.player.PlayerRuntimeControllerTorrentKt"
        val lifecycleFunctions = "com.nuvio.tv.ui.screens.player.PlayerRuntimeControllerLifecycleKt"
        mockkStatic(torrentFunctions, lifecycleFunctions)
        try {
            val controller = mockk<PlayerRuntimeController>(relaxed = true)
            val request = TorrentPlaybackRequest("ABCD".repeat(10), 3, "episode.mkv", listOf("tracker:udp://fixture.invalid"))
            var hash: String? = request.infoHash
            var file: Int? = request.fileIndex
            every { controller._uiState } returns MutableStateFlow(PlayerUiState())
            every { controller.vodStartup } returns null
            every { controller.isTorrentStream } returns true
            every { controller.currentInfoHash } answers { hash }
            every { controller.currentFileIdx } answers { file }
            every { controller.currentInfoHash = null } answers { hash = null }
            every { controller.currentFileIdx = null } answers { file = null }
            every { controller.currentFilename } returns request.filename
            every { controller.currentTorrentSources } returns request.sources
            every { controller.releasePlayer() } just Runs
            every { controller.launchTorrentSourceStream(any()) } just Runs

            controller.onEvent(PlayerEvent.OnRetry, showPlaybackControls = false)

            assertNull(hash)
            assertNull(file)
            verifyOrder { controller.releasePlayer(); controller.torrentService.stopStream(); controller.launchTorrentSourceStream(request) }
        } finally {
            unmockkStatic(torrentFunctions, lifecycleFunctions)
        }
    }

    @Test fun directSourceOrBackSupersedesDelayedSourceInThePlayingVideo() = runTest {
        val controller = mockk<PlayerRuntimeController>(relaxed = true)
        val state = MutableStateFlow(PlayerUiState(showSourcesPanel = true))
        every { controller.scope } returns backgroundScope
        every { controller._uiState } returns state
        every { controller.sourcePanelSession } returns PlayerStreamPanelSession(backgroundScope, PlayerStreamPanel.SOURCES)
        every { controller.context.getSystemService(android.view.accessibility.AccessibilityManager::class.java) } returns null
        every { controller.hideControlsJob } returns null
        every { controller.sourceStreamResolution } returns PlayerStreamResolution()
        every { controller.episodeStreamResolution } returns PlayerStreamResolution()
        val slow = Stream("A", null, null, null, null, null, null, null, null, "A", null, serverTarget = mockk())
        val direct = slow.copy(name = "B", url = "https://fixture.invalid/b", serverTarget = null)
        val prepared = direct.copy(name = "A", url = "https://fixture.invalid/a")
        var release = CompletableDeferred<Unit>()
        mockkStatic("com.nuvio.tv.ui.screens.player.PlayerRuntimeControllerServerKt",
            "com.nuvio.tv.ui.screens.player.PlayerRuntimeControllerStreamsKt")
        try {
            coEvery { controller.prepareServerStream(slow) } coAnswers {
                withContext(NonCancellable) { release.await() }
                prepared
            }
            every { controller.commitSourceStream(any(), any()) } just Runs
            controller.onEvent(PlayerEvent.OnSourceStreamSelected(slow), showPlaybackControls = false)
            runCurrent()
            controller.onEvent(PlayerEvent.OnSourceStreamSelected(direct), showPlaybackControls = false)
            release.complete(Unit)
            runCurrent()
            verify(exactly = 1) { controller.commitSourceStream(direct, direct.url!!) }
            verify(exactly = 0) { controller.commitSourceStream(prepared, any()) }

            release = CompletableDeferred()
            controller.onEvent(PlayerEvent.OnSourceStreamSelected(slow), showPlaybackControls = false)
            runCurrent()
            controller.onEvent(PlayerEvent.OnDismissSourcesPanel, showPlaybackControls = false)
            release.complete(Unit)
            runCurrent()
            assertFalse(state.value.showSourcesPanel)
            coVerify(exactly = 2) { controller.prepareServerStream(slow) }
            verify(exactly = 0) { controller.commitSourceStream(prepared, any()) }
        } finally {
            unmockkStatic("com.nuvio.tv.ui.screens.player.PlayerRuntimeControllerServerKt",
                "com.nuvio.tv.ui.screens.player.PlayerRuntimeControllerStreamsKt")
        }
    }

    @Test fun backThenAnotherEpisodeDiscardsLateResolutionWithoutLosingItsReplacement() = runTest {
        val first = mockk<Video>()
        val second = mockk<Video>()
        val stream = mockk<Stream>()
        val resolution = PlayerStreamResolution()
        val state = MutableStateFlow(PlayerUiState(showEpisodeStreams = true, episodeStreamsVideo = first))
        val controller = mockk<PlayerRuntimeController>(relaxed = true)
        every { controller.episodeStreamResolution } returns resolution
        every { controller.episodePanelSession } returns PlayerStreamPanelSession(backgroundScope, PlayerStreamPanel.EPISODES)
        every { controller._uiState } returns state
        val firstReady = CompletableDeferred<Unit>()
        val secondReady = CompletableDeferred<Unit>()
        val commits = mutableListOf<Pair<Video, Stream?>>()
        resolution.start(this, first, {
            withContext(NonCancellable) { firstReady.await() }
            stream
        }) { video, result -> commits.add(video to result) }
        runCurrent()
        controller.onEvent(PlayerEvent.OnBackFromEpisodeStreams, showPlaybackControls = false)
        assertFalse(state.value.showEpisodeStreams)
        assertNull(state.value.episodeStreamsVideo)
        resolution.start(this, second, { secondReady.await(); stream }) { video, result -> commits.add(video to result) }
        firstReady.complete(Unit)
        runCurrent()
        assertTrue(commits.isEmpty())
        secondReady.complete(Unit)
        runCurrent()
        assertEquals(listOf(second to stream), commits)
    }

    @Test fun expiredWindowSeeksOnceAndPreservesPausedOrPlayingIntent() {
        val player = mockk<Player>(relaxed = true)
        every { player.isCommandAvailable(any()) } returns true
        val recovery = LiveWindowRecovery()
        var cleared = 0
        val expired = PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW
        assertFalse(recovery.recover(player, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED) { cleared++ })
        assertTrue(recovery.recover(player, expired) { cleared++ })
        assertFalse(recovery.recover(player, expired) { cleared++ })
        verifyOrder { player.seekToDefaultPosition(); player.prepare() }
        verify(exactly = 1) { player.prepare() }
        verify(exactly = 0) { player.playWhenReady = any() }
        recovery.reset()
        every { player.isCommandAvailable(Player.COMMAND_SEEK_TO_DEFAULT_POSITION) } returns false
        assertFalse(recovery.recover(player, expired) { cleared++ })
        every { player.isCommandAvailable(Player.COMMAND_SEEK_TO_DEFAULT_POSITION) } returns true
        assertTrue(recovery.recover(player, expired) { cleared++ })
        assertEquals(2, cleared)
    }

    @Test fun nextEpisodesRestoreTheirOwnSubtitleOffsetIncludingZero() = runTest {
        val controller = mockk<PlayerRuntimeController>(relaxed = true)
        val state = MutableStateFlow(PlayerUiState(subtitleDelayMs = 2_000))
        val micros = AtomicLong(2_000_000L)
        every { controller._uiState } returns state
        every { controller.subtitleDelayUs } returns micros
        coEvery { controller.trackPreferenceDataStore.loadSubtitleDelayMs("episode-B") } returns null
        coEvery { controller.trackPreferenceDataStore.loadSubtitleDelayMs("episode-C") } returns -500
        controller.restoreSubtitleDelayForVideo("episode-B")
        assertEquals(0, state.value.subtitleDelayMs)
        assertEquals(0L, micros.get())
        controller.restoreSubtitleDelayForVideo("episode-C")
        assertEquals(-500, state.value.subtitleDelayMs)
        assertEquals(-500_000L, micros.get())
    }

    @Test fun torrentAndHttpInitialLaunchHonorStartFromBeginning() = runTest {
        val torrentFunctions = "com.nuvio.tv.ui.screens.player.PlayerRuntimeControllerTorrentKt"
        val preparationFunctions = "com.nuvio.tv.ui.screens.player.PlayerRuntimeControllerScrobbleKt"
        mockkStatic(torrentFunctions, preparationFunctions)
        try {
            for (torrent in listOf(false, true)) {
                for (fromBeginning in listOf(false, true)) {
                    val controller = mockk<PlayerRuntimeController>(relaxed = true)
                    every { controller._uiState } returns MutableStateFlow(PlayerUiState())
                    val args = mockk<PlayerNavigationArgs>(relaxed = true)
                    val url = if (torrent) "torrent://fixture" else "https://example.invalid/movie"
                    val playback = if (torrent) "http://127.0.0.1/movie" else url
                    every { controller.navigationArgs } returns args
                    every { args.infoHash } returns if (torrent) "fixture" else null
                    every { args.bingeGroup } returns null
                    every { args.startFromBeginning } returns fromBeginning
                    every { args.fileIdx } returns null
                    every { args.filename } returns null
                    every { args.torrentTrackers } returns emptyList()
                    every { controller.contentType } returns "movie"
                    every { controller.contentId } returns null
                    every { controller.currentStreamUrl } returns url
                    every { controller.initialStreamUrl } returns url
                    every { controller.currentHeaders } returns emptyMap()
                    every { controller.transport } returns PlayerTransportState(PlayerSourceTransport.server(url, emptyMap()))
                    every { controller.scope } returns this@runTest
                    every { controller.pendingPlaybackRawEventLines } returns ArrayDeque()
                    every { controller.observeTorrentState() } just Runs
                    coEvery { controller.startTorrentStream("fixture", null, null, emptyList()) } returns playback
                    every { controller.preparePlaybackBeforeStart(any(), any(), any()) } just Runs
                    controller.startInitialPlaybackIfNeeded()
                    runCurrent()
                    verify(exactly = 1) { controller.preparePlaybackBeforeStart(playback, emptyMap(), !fromBeginning) }
                }
            }
        } finally {
            unmockkStatic(torrentFunctions, preparationFunctions)
        }
    }

    @Test fun coldStartHasNoSettleDelayAndRecentReleaseWaitsOnlyItsRemainingTime() {
        assertEquals(0L, PlayerStartupPlaybackPolicy.decoderSettleRemainingMs(null, 5_000L))
        assertEquals(120L, PlayerStartupPlaybackPolicy.decoderSettleRemainingMs(5_000L, 5_000L))
        assertEquals(45L, PlayerStartupPlaybackPolicy.decoderSettleRemainingMs(5_000L, 5_075L))
        assertEquals(0L, PlayerStartupPlaybackPolicy.decoderSettleRemainingMs(5_000L, 5_250L))
    }
}
