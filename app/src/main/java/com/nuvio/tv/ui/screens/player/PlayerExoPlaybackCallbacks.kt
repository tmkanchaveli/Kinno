@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.tv.ui.screens.player

import android.os.SystemClock
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.ScrubbingModeParameters
import com.nuvio.tv.R
import com.nuvio.tv.core.player.DoviBridge
import com.nuvio.tv.core.player.LastPlaybackDiagnostics
import com.nuvio.tv.core.tracking.TrackingScrobbleAction
import com.nuvio.tv.core.util.findCause
import com.nuvio.tv.data.local.InternalPlayerEngine
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.repository.PlaybackIssueErrorInput
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.net.SocketTimeoutException
import androidx.media3.common.Tracks

private const val SEEK_SOURCE_SETTLE_MS = 800L

/** Register both listeners before setting the source or preparing this decoder. */
internal fun PlayerRuntimeController.registerExoPlaybackCallbacks(
    player: ExoPlayer,
    settings: PlayerSettings,
    initialDiagnostics: LastPlaybackDiagnostics,
    startupRun: VodStartupAttempt.Run?,
    sourceWait: VodSourceWait.Attempt?,
    liveChannel: Boolean,
    isTunneledPlayback: Boolean,
    allowEngineFailover: Boolean,
    startPaused: Boolean,
) {
    exoDecoderCallbacks?.detach()
    val registration = ExoDecoderCallbacks(player) { _exoPlayer === player && !isReleasingPlayer }
    exoDecoderCallbacks = registration
    var currentDiagnostics = initialDiagnostics
    with(player) {
        val playback = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (!registration.isActive) return
                if (player !== this@with || (!player.isCurrentMediaItemLive && !playbackTimeline.value.isLive)) return
                if (events.containsAny(
                        Player.EVENT_TIMELINE_CHANGED, Player.EVENT_AVAILABLE_COMMANDS_CHANGED,
                        Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_IS_PLAYING_CHANGED
                    )) {
                    publishExoTransportTimeline(player)
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                if (!registration.isActive) return
                if (reason != Player.DISCONTINUITY_REASON_SEEK) return
                if (activeSidecarSubtitleKey != null) renderSidecarCuesAtCurrentPosition()
                // Holding the seek button emits a discontinuity per step, and reading the
                // span set on each one is real work on a cache holding thousands of spans.
                val seekedToMs = newPosition.positionMs
                seekSourceLogJob?.cancel()
                seekSourceLogJob = scope.launch {
                    delay(SEEK_SOURCE_SETTLE_MS)
                    if (!registration.isActive) return@launch
                    val heldForTitle = mediaSourceFactory.vodCacheBytesForKey(
                        currentStreamCacheKey,
                        currentStreamUrl
                    )
                    Log.i(
                        PlayerRuntimeController.TAG,
                        "SEEK_SOURCE: toMs=$seekedToMs " +
                            "durationMs=${_exoPlayer?.duration ?: -1L} " +
                            "titleCachedMb=${if (heldForTitle < 0L) -1L else heldForTitle / (1024L * 1024L)}"
                    )
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (!registration.isActive) return
                if (playbackState == Player.STATE_ENDED && tryStartupBackup()) return
                logScrobbleDiagnostic(
                    "exo_playback_state",
                    "playbackState=$playbackState playWhenReady=$playWhenReady isPlaying=$isPlaying " +
                        "userPaused=$userPausedManually"
                )
                if (playbackState == Player.STATE_READY) {
                    sourceWait?.finish()
                    mediaSourceFactory.unlockStartupPrefetch()
                }
                val playerDuration = duration
                if (playerDuration > lastKnownDuration) { lastKnownDuration = playerDuration }
                val isBuffering = playbackState == Player.STATE_BUFFERING
                transportTimeline.setDuration(playerDuration)
                // Only mark playbackEnded for real finishes so PlayerScreen does not
                // dispatch next-episode navigation for short debrid/error placeholders.
                val naturalEnded = playbackState == Player.STATE_ENDED &&
                    shouldTreatAsNaturalPlaybackCompletion(
                        hasRenderedFirstFrame = hasRenderedFirstFrame,
                        hasFatalError = !_uiState.value.error.isNullOrBlank(),
                        providerStatusVideo = providerStatusVideo,
                        durationMs = playerDuration.coerceAtLeast(0L).let { d ->
                            maxOf(d, lastKnownDuration)
                        }
                    )
                _uiState.update {
                    it.copy(
                        isBuffering = if (NuvioExoPlayerPerformanceHelper.shouldSuppressBufferingUi(
                            suppressBufferingUiForSeek, seekBufferingUiDeferred, isBuffering
                        )) false else isBuffering,
                        playbackEnded = naturalEnded
                    )
                }
                updateAudioControlAvailability()

                // Rebuffer telemetry: a rebuffer is STATE_BUFFERING entered
                // AFTER the first frame (initial startup buffering is excluded).
                // Accumulate time spent rebuffering; closed out on any non-buffering state.
                if (playbackState == Player.STATE_BUFFERING) {
                    if (hasRenderedFirstFrame && rebufferStartedAtMs == 0L) {
                        rebufferCount += 1
                        rebufferStartedAtMs = SystemClock.elapsedRealtime()
                        playbackAnalyticsDiagnostics.onRebufferStarted(player, rebufferCount)
                        Log.i(
                            PlayerRuntimeController.TAG,
                            "REBUFFER: count=$rebufferCount totalRebufferMs=$rebufferTotalMs " +
                                "bufferEngine=${currentDiagnostics.bufferEngineEnabled} " +
                                "dv7dovi=${isExperimentalDv7ToDv81ActiveForCurrentPlayback} " +
                                "host=${currentStreamUrl.safeHost()}"
                        )
                    }
                } else if (rebufferStartedAtMs != 0L) {
                    val lastRebufferMs = (SystemClock.elapsedRealtime() - rebufferStartedAtMs).coerceAtLeast(0L)
                    rebufferTotalMs += lastRebufferMs
                    rebufferStartedAtMs = 0L
                    playbackAnalyticsDiagnostics.onRebufferEnded(player, rebufferTotalMs, lastRebufferMs)
                }

                if (isScrubbingModeActive) {
                    isScrubbingModeActive = false
                    _exoPlayer?.setScrubbingModeParameters(
                        ScrubbingModeParameters.Builder().build()
                    )
                }

                if (playbackState == Player.STATE_BUFFERING && !hasRenderedFirstFrame) {
                    _uiState.update { state ->
                        if (state.loadingOverlayEnabled && !state.showLoadingOverlay) {
                            recordLoadingDiagnosticEvent(
                                phase = "buffering_before_first_frame",
                                message = context.getString(R.string.player_loading_buffering),
                                detail = "overlay_reopened"
                            )
                            state.copy(showLoadingOverlay = true, showControls = false, loadingMessage = context.getString(R.string.player_loading_buffering))
                        } else {
                            recordLoadingDiagnosticEvent(
                                phase = "buffering_before_first_frame",
                                message = context.getString(R.string.player_loading_buffering)
                            )
                            state.copy(loadingMessage = context.getString(R.string.player_loading_buffering))
                        }
                    }
                }

                // Arm stall watchdog while buffering.
                if (playbackState == Player.STATE_BUFFERING) {
                    maybeScheduleStallWatchdog()
                } else {
                    cancelStallWatchdog()
                }

                if (playbackState == Player.STATE_BUFFERING && pendingSeekTelemetryAwaitingFirstFrame && pendingSeekTelemetryReadyAssumed) {
                    pendingSeekTelemetryReadyAtMs = 0L
                    pendingSeekTelemetryReadyLatencyMs = -1L
                    pendingSeekTelemetryReadyAssumed = false
                }

                if (playbackState == Player.STATE_READY) {
                    if (pendingSeekTelemetryRequestedAtMs > 0L && pendingSeekTelemetryReadyAtMs <= 0L) {
                        val latencyMs = (System.currentTimeMillis() - pendingSeekTelemetryRequestedAtMs).coerceAtLeast(0L)
                        pendingSeekTelemetryReadyAtMs = System.currentTimeMillis()
                        pendingSeekTelemetryReadyLatencyMs = latencyMs
                    }
                    // Don't auto-play on the initial STATE_READY — wait
                    // for onRenderedFirstFrame() to ensure A/V sync.
                    // Exception: tunneled playback never fires
                    // onRenderedFirstFrame(), so we must start here.
                    val readyTransition = PlayerStartupPlaybackPolicy.onStateReady(
                        PlayerStartupPlaybackPolicy.ReadyState(
                            shouldEnforceAutoplayOnFirstReady = shouldEnforceAutoplayOnFirstReady,
                            hasRenderedFirstFrame = hasRenderedFirstFrame,
                            userPausedManually = userPausedManually || _uiState.value.seekBrowseActive,
                            startPaused = startPaused,
                            isTunneledPlayback = isTunneledPlayback,
                        )
                    )
                    shouldEnforceAutoplayOnFirstReady =
                        readyTransition.nextState.shouldEnforceAutoplayOnFirstReady
                    val firstFrameAlreadyRendered = hasRenderedFirstFrame
                    if (readyTransition.nextState.hasRenderedFirstFrame && isTunneledPlayback) {
                        hasRenderedFirstFrame = true
                    }
                    when (val action = readyTransition.action) {
                        is PlayerStartupPlaybackPolicy.ReadyAction.TunneledFirstReady -> {
                            mediaSourceFactory.unlockStartupPrefetch()
                            startupRun?.mark(VodStage.TUNNELED_READY)
                            playbackAnalyticsDiagnostics.onSyntheticFirstFrame(player)
                            if (_uiState.value.postPlayDismissedForCurrentEpisode) {
                                _uiState.update { it.copy(postPlayDismissedForCurrentEpisode = false) }
                            }
                            if (action.setPlayWhenReady) {
                                playWhenReady = true
                            }
                            if (action.callPlay) {
                                play()
                            }
                            finishLoadingDiagnostics("first_frame_ready")
                            currentDiagnostics = recordFirstFrameDiagnostics(player, currentDiagnostics, settings)
                            _uiState.update {
                                it.copy(
                                    showLoadingOverlay = false,
                                    loadingMessage = null,
                                    loadingProgress = if (it.loadingProgress != null) 1f else null,
                                    showPlayerEngineSwitchInfo = false
                                )
                            }
                            // Read here unless onRenderedFirstFrame() already did:
                            // marking the frame rendered keeps it from reading later.
                            if (!firstFrameAlreadyRendered) loadExoChapters()
                        }
                        is PlayerStartupPlaybackPolicy.ReadyAction.ColdStartPrime -> {
                            if (action.setPlayWhenReady) {
                                playWhenReady = true
                            }
                            if (action.callPlay) {
                                play()
                            }
                        }
                        is PlayerStartupPlaybackPolicy.ReadyAction.PreFirstFrameResume -> {
                            if (action.setPlayWhenReady) {
                                playWhenReady = true
                            }
                            if (action.callPlay) {
                                play()
                            }
                        }
                        is PlayerStartupPlaybackPolicy.ReadyAction.PostFirstFrameResume -> {
                            if (action.callPlay) {
                                play()
                            }
                        }
                        PlayerStartupPlaybackPolicy.ReadyAction.None -> Unit
                    }
                    tryApplyPendingResumeProgress(player)
                    _uiState.value.takeUnless { it.seekBrowseActive }?.pendingSeekPosition?.let { position ->
                        seekTo(position)
                        if (NuvioExoPlayerPerformanceHelper.enabled) {
                            seekBufferingUiDeferred = true
                            seekBufferingUiJob?.cancel()
                            seekBufferingUiJob = scope.launch {
                                delay(seekBufferingUiDelayMs)
                                if (!registration.isActive) return@launch
                                seekBufferingUiDeferred = false
                                if (pendingSeekFlush) {
                                    _uiState.update { it.copy(isBuffering = true) }
                                }
                            }
                        }
                        _uiState.update { it.copy(pendingSeekPosition = null) }
                    }
                    tryAutoSelectPreferredSubtitleFromAvailableTracks()
                    if (!NuvioExoPlayerPerformanceHelper.shouldGuardTrackRebuild() || !hasRenderedFirstFrame) {
                        trackSelectionParameters = trackSelectionParameters.buildUpon().build()
                    }
                    maybeScheduleFirstFrameWatchdog()
                } else if (playbackState == Player.STATE_ENDED || playbackState == Player.STATE_IDLE) {
                    cancelFirstFrameWatchdog()
                }

                if (playbackState == Player.STATE_ENDED) {
                    // Re-persist diagnostics with the final rebuffer totals (the
                    // first-frame snapshot captured 0, since rebuffers accrue after).
                    Log.i(
                        PlayerRuntimeController.TAG,
                        "BUFFER_SUMMARY: rebuffers=$rebufferCount rebufferTotalMs=$rebufferTotalMs " +
                            "bufferEngine=${currentDiagnostics.bufferEngineEnabled} host=${currentStreamUrl.safeHost()}"
                    )
                    if (currentDiagnostics.result == "Played") {
                        currentDiagnostics = currentDiagnostics.copy(
                            rebufferCount = rebufferCount,
                            rebufferTotalMs = rebufferTotalMs,
                            vodCacheStats = mediaSourceFactory.vodCacheStatsLabel(context)
                        )
                        val endDiagnostics = currentDiagnostics
                        lastPlaybackDiagnosticsForReport = endDiagnostics
                        scope.launch {
                            runCatching { playerSettingsDataStore.setLastPlaybackDiagnostics(endDiagnostics) }
                        }
                    }
                    // Marks watched + auto-play next only for real episode finishes;
                    // short debrid/error placeholders are ignored (see #2819).
                    handleNaturalPlaybackEnded()
                }

                refreshStableProgressResetGate()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!registration.isActive) return
                logScrobbleDiagnostic(
                    "exo_is_playing_changed",
                    "isPlaying=$isPlaying playbackState=$playbackState playWhenReady=$playWhenReady " +
                        "userPaused=$userPausedManually"
                )
                _uiState.update { it.copy(isPlaying = isPlaying) }
                if (isPlaying && _uiState.value.seekBrowseActive) discardSeekBrowse()
                if (!isPlaying && _uiState.value.seekBrowseActive) {
                    stopWatchProgressSaving()
                    refreshStableProgressResetGate()
                    return
                }
                if (isPlaying) {
                    // Tunnelled video and radio may never dispatch a video-frame callback.
                    if (isTunneledPlayback ||
                        (currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO) && !currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO))) {
                        confirmLivePlaybackStarted()
                    }
                    userPausedManually = false
                    cancelPauseOverlay()
                    startProgressUpdates()
                    startWatchProgressSaving()
                    scheduleHideControls()
                    tryShowParentalGuide()
                    emitScrobbleStart()
                } else {
                    if (userPausedManually) schedulePauseOverlay() else cancelPauseOverlay()
                    if (playbackState == Player.STATE_ENDED || playbackState == Player.STATE_IDLE) {
                        stopProgressUpdates()
                    }
                    stopWatchProgressSaving()
                    if (playbackState == Player.STATE_BUFFERING) {
                        saveWatchProgressIfNeeded()
                    } else {
                        when (trackingActionForNonPlayingState(playbackState)) {
                            TrackingScrobbleAction.PAUSE -> emitPauseScrobbleForCurrentProgress()
                            TrackingScrobbleAction.STOP -> emitStopScrobbleForCurrentProgress()
                            TrackingScrobbleAction.START, null -> Unit
                        }
                        saveWatchProgress()
                    }
                }
                refreshStableProgressResetGate()
            }

            override fun onTracksChanged(tracks: Tracks) {
                if (!registration.isActive) return
                updateAvailableTracks(tracks)
            }

            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                if (!registration.isActive) return
                if (videoSize.width > 0 && videoSize.height > 0) {
                    selectedVideoFormat.renderedSize(videoSize.width, videoSize.height)
                    Log.d(PlayerRuntimeController.TAG, "onVideoSizeChanged: updated resolution to ${videoSize.width}x${videoSize.height}")
                }
            }

            override fun onRenderedFirstFrame() {
                if (!registration.isActive) return
                sourceWait?.finish()
                val isFirstFrame = !hasRenderedFirstFrame  // capture BEFORE flipping
                confirmLivePlaybackStarted()
                hasRenderedFirstFrame = true
                mediaSourceFactory.unlockStartupPrefetch()
                if (isFirstFrame && _uiState.value.postPlayDismissedForCurrentEpisode) {
                    _uiState.update { it.copy(postPlayDismissedForCurrentEpisode = false) }
                }
                updateAudioControlAvailability()
                // Start playback now that the first video frame is
                // visible: audio and video begin in sync.
                if (!startPaused && !userPausedManually && !_uiState.value.seekBrowseActive) {
                    playWhenReady = true
                    play()
                }
                refreshStableProgressResetGate()
                cancelFirstFrameWatchdog()
                _uiState.update {
                    it.copy(
                        showLoadingOverlay = false,
                        loadingMessage = null,
                        loadingProgress = if (it.loadingProgress != null) 1f else null,
                        loadingIssueReportVisible = false,
                        loadingIssueElapsedMs = 0L,
                        showPlayerEngineSwitchInfo = false
                    )
                }
                finishLoadingDiagnostics("first_frame_rendered")

                if (isFirstFrame) {
                    currentDiagnostics = recordFirstFrameDiagnostics(player, currentDiagnostics, settings)
                    loadExoChapters()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (!registration.isActive) return
                discardSeekBrowse()
                cancelFirstFrameWatchdog()
                cancelStableProgressReset()
                if (liveWindowRecovery.recover(player, error.errorCode) {
                    clearPendingInitialResumePosition()
                    if (hasRenderedFirstFrame && !playWhenReady) {
                        userPausedManually = true
                        shouldEnforceAutoplayOnFirstReady = false
                    }
                }) return
                val detailedError = error.toDisplayMessage(context)
                // A grouped alternate can replace an unavailable URL without retries on that URL.
                // Range error 416 retains the existing retry from the beginning.
                if (
                    error.errorCode in PlaybackException.ERROR_CODE_IO_UNSPECIFIED..PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE &&
                    error.findInvalidResponseCodeException()?.responseCode != 416 && tryStartupBackup()
                ) return

                if (Vc1VideoFormatHeuristics.isVc1PlaybackFailure(
                        error = error,
                        currentVideoTrackIsLikelyVc1 = currentVideoTrackIsLikelyVc1,
                        currentStreamName = _uiState.value.currentStreamName ?: streamName ?: currentFilename
                    )
                ) {
                    handleVc1PlaybackFailure(errorMessage = detailedError)
                    return
                }

                // If the codec crashed while the app is in the background (e.g. another
                // app reclaimed the hardware decoder), don't run the retry chain. Each
                // retry just re-acquires a decoder the foreground app immediately reclaims
                // again, burning the retry budget and landing on an unrecoverable
                // ERROR_CODE_DECODING_FAILED by the time the user returns. Save the
                // position, free the decoder, and rebuild paused on resume instead.
                if (isInBackground && isRetryablePlaybackError(error)) {
                    backgroundCrashSavedPositionMs = currentPosition.takeIf { it > 0L } ?: 0L
                    pendingBackgroundCrashRecovery = true
                    errorRetryJob?.cancel()
                    errorRetryJob = scope.launch {
                        if (registration.isActive) releasePlayer(flushPlaybackState = false)
                    }
                    return
                }

                // Error handlers: DV codec failures, audio decoder issues, codec state errors.
                if (error.isDolbyVisionDecoderFailure() && !isMapDv7ToHevcActiveForCurrentPlayback) {
                    // Manual Convert-to-DV8.1 mode 2 failed to decode: try
                    // libdovi mode 1 once before falling back to HDR10.
                    if (isManualDv81Mode2ActiveForCurrentPlayback &&
                        !dv7Mode1ForcedStreamUrls.contains(currentStreamUrl)
                    ) {
                        dv7Mode1ForcedStreamUrls.add(currentStreamUrl)
                        Log.i(
                            PlayerRuntimeController.TAG,
                            "DV7_MODE2_PLAYBACK_FALLBACK: mode 2 decode failed; " +
                                    "retrying stream at mode 1 host=${currentStreamUrl.safeHost()}"
                        )
                        retryCurrentStreamWithDv7Mode1Fallback(currentPosition)
                        return
                    }
                    if (isExperimentalDv7ToDv81ActiveForCurrentPlayback && !hasAttemptedDv7ToDv81ForCurrentPlayback) {
                        hasAttemptedDv7ToDv81ForCurrentPlayback = true
                        val probe = DoviBridge.probeRealtimeConversionSupport(currentStreamUrl)
                        dv7ToDv81LastProbeReasonForCurrentPlayback = probe.reason
                        dv7ToDv81BridgeVersionForCurrentPlayback = probe.bridgeVersion
                    }
                    dv7ToHevcForcedStreamUrls.add(currentStreamUrl)
                    retryCurrentStreamWithDolbyVisionFallback(currentPosition)
                    return
                }

                // DV conversion armed for this stream but the player hit a
                // FAILED_RUNTIME_CHECK (8000): the converted bitstream trips a
                // renderer/extractor assertion before the codec ever reports a
                // decoding failure. That is a video-path failure, so take the same
                // fallback ladder as a DV decoder failure instead of burning the
                // audio fallbacks (safe-audio/audio-disabled) on it — they rebuild
                // the player with the same broken conversion and fail identically.
                if (error.errorCode == PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK &&
                    (isExperimentalDv7ToDv81ActiveForCurrentPlayback ||
                        isManualDv81Mode2ActiveForCurrentPlayback) &&
                    !isMapDv7ToHevcActiveForCurrentPlayback
                ) {
                    if (isManualDv81Mode2ActiveForCurrentPlayback &&
                        !dv7Mode1ForcedStreamUrls.contains(currentStreamUrl)
                    ) {
                        dv7Mode1ForcedStreamUrls.add(currentStreamUrl)
                        Log.i(
                            PlayerRuntimeController.TAG,
                            "DV7_MODE2_RUNTIME_CHECK_FALLBACK: mode 2 hit FAILED_RUNTIME_CHECK; " +
                                    "retrying stream at mode 1 host=${currentStreamUrl.safeHost()}"
                        )
                        retryCurrentStreamWithDv7Mode1Fallback(currentPosition)
                        return
                    }
                    if (isExperimentalDv7ToDv81ActiveForCurrentPlayback &&
                        !hasAttemptedDv7ToDv81ForCurrentPlayback
                    ) {
                        hasAttemptedDv7ToDv81ForCurrentPlayback = true
                        val probe = DoviBridge.probeRealtimeConversionSupport(currentStreamUrl)
                        dv7ToDv81LastProbeReasonForCurrentPlayback = probe.reason
                        dv7ToDv81BridgeVersionForCurrentPlayback = probe.bridgeVersion
                    }
                    Log.i(
                        PlayerRuntimeController.TAG,
                        "DV_RUNTIME_CHECK_FALLBACK: FAILED_RUNTIME_CHECK with DV conversion active; " +
                                "forcing HDR10 base layer for host=${currentStreamUrl.safeHost()}"
                    )
                    dv7ToHevcForcedStreamUrls.add(currentStreamUrl)
                    retryCurrentStreamWithDolbyVisionFallback(currentPosition)
                    return
                }

                if ((error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                     error.errorCode == PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK) &&
                    !autoSwitchInternalPlayerOnErrorEnabled) {
                    // Video decoder failures used to consume the safe-audio budget.
                    // Only run this ladder when the failing renderer looks like audio.
                    val failingMime = (error as? androidx.media3.exoplayer.ExoPlaybackException)
                        ?.rendererFormat?.sampleMimeType
                    val audioRendererFailed = failingMime == null ||
                        MimeTypes.isAudio(failingMime)
                    if (audioRendererFailed) {
                        if (tryNextAudioFallbackStep(currentPosition)) return
                    }
                }

                // AudioTrack init (5001) / write (5002): try a light PCM rebuild first,
                // then the heavier safe-audio / disable-audio path below.
                if (tryAudioTrackPcmFallback(error)) {
                    return
                }

                if (error.isAudioTrackFailure()) {
                    if (tryNextAudioFallbackStep(currentPosition)) return
                }

                if (error.isStuckPlayingNoProgress()) {
                    if (tryNextAudioFallbackStep(currentPosition)) return
                }

                val timeoutError = error.findCause<SocketTimeoutException>()
                if (timeoutError != null && timeoutRecoveryAttempts < PlayerRuntimeController.MAX_TIMEOUT_RECOVERY_ATTEMPTS) {
                    retryCurrentStreamAfterTimeout(currentPosition)
                    return
                }

                if (error.isUnexpectedLoaderNullPointer() && !hasRetriedCurrentStreamAfterUnexpectedNpe) {
                    hasRetriedCurrentStreamAfterUnexpectedNpe = true
                    retryCurrentStreamAfterUnexpectedNpe(currentPosition)
                    return
                }

                if (error.isMediaPeriodHolderStateCrash() && !hasRetriedCurrentStreamAfterMediaPeriodHolderCrash) {
                    hasRetriedCurrentStreamAfterMediaPeriodHolderCrash = true
                    retryCurrentStreamAfterMediaPeriodHolderCrash(currentPosition)
                    return
                }

                val responseCode = (error.cause as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)?.responseCode
                if (responseCode == 416 && !hasRetriedCurrentStreamAfter416) {
                    retryCurrentStreamFromStartAfter416()
                    return
                }

                if (tryParsingErrorProbeFallback(
                    error = error,
                    detailedError = detailedError,
                    allowEngineFailover = allowEngineFailover,
                    savedPosition = currentPosition,
                    paused = userPausedManually
                )) {
                    return
                }

                // ── Main Engine Failover ──
                if (maybeAutoSwitchInternalPlayerOnStartupError(detailedError = detailedError, allowEngineFailover = allowEngineFailover)) {
                    return
                }
                if (attemptAutoRetry(error, detailedError)) {
                    return
                }
                if (tryServerFallback()) {
                    return
                }
                if (tryStartupBackup()) return

                if (rebufferStartedAtMs != 0L) {
                    val lastRebufferMs = (SystemClock.elapsedRealtime() - rebufferStartedAtMs).coerceAtLeast(0L)
                    rebufferTotalMs += lastRebufferMs
                    rebufferStartedAtMs = 0L
                    playbackAnalyticsDiagnostics.onRebufferEnded(player, rebufferTotalMs, lastRebufferMs)
                }

                val errorDiagnostics = currentDiagnostics.copy(
                    rebufferCount = rebufferCount,
                    rebufferTotalMs = rebufferTotalMs,
                    result = "Error: $detailedError"
                )
                lastPlaybackDiagnosticsForReport = errorDiagnostics
                lastPlaybackIssueError = PlaybackIssueErrorInput(
                    displayMessage = detailedError,
                    errorCode = error.errorCode,
                    errorCodeName = error.errorCodeName,
                    exceptionClass = error.javaClass.name,
                    causeClass = error.cause?.javaClass?.name,
                    causeMessage = error.cause?.message,
                    httpStatus = error.findInvalidResponseCodeException()?.responseCode
                )
                scope.launch {
                    runCatching {
                        playerSettingsDataStore.setLastPlaybackDiagnostics(errorDiagnostics)
                    }
                }

                // Fatal error: stop any next-episode auto-play that may have been
                // armed by a short placeholder ENDED or residual post-play state.
                startupRun?.fail()
                cancelNextEpisodeAutoPlayOnFatalError()
                val canSwitchToMpvOnFatal = currentInternalPlayerEngine != InternalPlayerEngine.MVP_PLAYER &&
                    (error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                     error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                     error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                     error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ||
                     error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
                     error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED)
                _uiState.update {
                    it.copy(
                        error = error.unsupportedVideoFormatLabel()?.let { label ->
                            context.getString(com.nuvio.tv.R.string.player_error_unsupported_format, label)
                        } ?: detailedError,
                        showSwitchToMpvErrorAction = canSwitchToMpvOnFatal,
                        showLoadingOverlay = false,
                        showPauseOverlay = false,
                        loadingIssueReportVisible = false,
                        loadingIssueElapsedMs = 0L,
                        playbackEnded = false,
                        postPlayMode = null
                    )
                }
            }
        }
        val analytics = exoDecoderAnalytics(registration, startupRun, liveChannel) { name ->
            currentDiagnostics = currentDiagnostics.copy(dv81DecoderName = name)
        }
        registration.attach(playback, analytics)
    }
}

private fun PlaybackException.isDolbyVisionDecoderFailure(): Boolean {
    if (errorCode != PlaybackException.ERROR_CODE_DECODING_FAILED) return false
    val details = buildString {
        append(message ?: "")
        append(' ')
        append(cause?.message ?: "")
        append(' ')
        append(cause?.cause?.message ?: "")
    }
    return details.contains("dolby-vision", ignoreCase = true) && details.contains("decoder failed", ignoreCase = true)
}

private fun PlaybackException.isUnexpectedLoaderNullPointer(): Boolean {
    if (errorCode != PlaybackException.ERROR_CODE_IO_UNSPECIFIED) return false
    val details = buildString {
        append(message ?: "")
        append(' ')
        append(cause?.message ?: "")
        append(' ')
        append(cause?.cause?.message ?: "")
    }
    return details.contains("unexpected nullpointerexception", ignoreCase = true) ||
            (details.contains("nullpointerexception", ignoreCase = true) && details.contains("matroskaextractor", ignoreCase = true))
}

private fun PlaybackException.isAudioTrackFailure(): Boolean {
    val details = buildString {
        append(message ?: "")
        append(' ')
        append(cause?.message ?: "")
        append(' ')
        append(cause?.cause?.message ?: "")
    }
    return isAudioTrackFailure(errorCode, details)
}

private fun PlaybackException.isStuckPlayingNoProgress(): Boolean {
    if (errorCode != PlaybackException.ERROR_CODE_TIMEOUT) return false
    val details = buildString {
        append(message ?: "")
        append(' ')
        append(cause?.message ?: "")
        append(' ')
        append(cause?.cause?.message ?: "")
    }
    return details.contains("stuck playing with no progress", ignoreCase = true)
}

private fun PlaybackException.isMediaPeriodHolderStateCrash(): Boolean {
    if (errorCode != PlaybackException.ERROR_CODE_UNSPECIFIED) return false
    val details = buildString {
        append(message ?: "")
        append(' ')
        append(cause?.message ?: "")
        append(' ')
        append(cause?.cause?.message ?: "")
    }
    return details.contains("mediaperiodholder", ignoreCase = true) && details.contains(".info", ignoreCase = true) && details.contains("null", ignoreCase = true)
}
