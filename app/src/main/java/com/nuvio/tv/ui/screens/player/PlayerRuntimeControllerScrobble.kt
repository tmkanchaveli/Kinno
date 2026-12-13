package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.tracking.TRACKING_SCROBBLE_DIAGNOSTIC_TAG
import com.nuvio.tv.core.tracking.TrackingMediaKind
import com.nuvio.tv.core.tracking.TrackingMediaReference
import com.nuvio.tv.core.tracking.TrackingScrobbleAction
import com.nuvio.tv.core.tracking.TrackingScrobbleEvent
import com.nuvio.tv.core.tracking.buildTrackingMediaReference
import com.nuvio.tv.core.tracking.scrobbleDiagnosticIdentity
import com.nuvio.tv.data.mediaserver.ServerItemRef
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.nuvio.tv.data.local.toTrackPreference

internal fun PlayerRuntimeController.preparePlaybackBeforeStart(
    url: String,
    headers: Map<String, String>,
    loadSavedProgress: Boolean
) {
    val selected = transport.current
    val transportOwner = transport.owner
    if (url != selected.url || headers != selected.requestHeaders) return
    val playbackUrl = selected.url
    val playbackHeaders = selected.requestHeaders
    _uiState.update { if (it.currentStreamUrl == playbackUrl) it else it.copy(currentStreamUrl = playbackUrl) }

    logSwitchTrace(
        stage = "prepare-playback-before-start",
        message = "urlHash=${playbackUrl.hashCode().toUInt().toString(16)} loadSavedProgress=$loadSavedProgress " +
            "clearPendingSwitchPref=true"
    )
    val clickElapsedMs = launchStartedAtElapsedMs
        ?.let { (SystemClock.elapsedRealtime() - it).coerceAtLeast(0L) }
        ?: -1L
    queuePlaybackRawEventLine(
        "PREPARE_PLAYBACK: clickElapsedMs=$clickElapsedMs host=${playbackUrl.safeScrobbleHost()} " +
            "loadSavedProgress=$loadSavedProgress currentSeason=${currentSeason ?: -1} " +
            "currentEpisode=${currentEpisode ?: -1} streamName=${_uiState.value.currentStreamName ?: "n/a"}"
    )
    trackPreferences.clearHandoff()
    playbackPreparationJob?.cancel()

    // Fire-and-forget: warm the Trakt episode mapping in the background.
    traktMappingJob?.cancel()
    traktMappingJob = scope.launch {
        warmTraktEpisodeMappingForCurrentPlayback()
    }

    playbackPreparationJob = scope.launch {
        setLoadingStatus(
            phase = "preparing_metadata",
            message = context.getString(com.nuvio.tv.R.string.player_loading_preparing)
        )
        refreshScrobbleItem()
        if (trackPreferences.pendingSaved == null) {
            contentId?.let { id ->
                val loadRevision = trackPreferences.revision
                val loaded = trackPreferenceDataStore.load(id)?.toTrackPreference()
                logSwitchTrace(
                    stage = "track-pref-load",
                    message = "contentId=$id loadedAudio=${loaded?.audio?.language}/${loaded?.audio?.name} " +
                        "loadedSubtitle=${loaded?.subtitle?.javaClass?.simpleName ?: "none"}"
                )
                Log.d(
                    PlayerRuntimeController.TAG,
                    "TRACK_PREF load: contentId=$id S${currentSeason}E${currentEpisode} " +
                        "result=${if (loaded == null) "null (no saved preference)" else "audio=${loaded.audio?.language}/${loaded.audio?.name} subtitle=${loaded.subtitle?.javaClass?.simpleName}"}"
                )
                trackPreferences.acceptLoad(loadRevision, loaded)
            } ?: Log.d(PlayerRuntimeController.TAG, "TRACK_PREF load: skipped (contentId is null)")
        } else {
            Log.d(
                PlayerRuntimeController.TAG,
                "TRACK_PREF load: skipped (trackPreferences.pendingSaved already set: " +
                    "audio=${trackPreferences.pendingSaved?.audio?.language}/${trackPreferences.pendingSaved?.audio?.name} " +
                    "subtitle=${trackPreferences.pendingSaved?.subtitle?.javaClass?.simpleName})"
            )
            logSwitchTrace(
                stage = "track-pref-load",
                message = "skipped=true reason=persisted-already-set " +
                    "audio=${trackPreferences.pendingSaved?.audio?.language}/${trackPreferences.pendingSaved?.audio?.name} " +
                    "subtitle=${trackPreferences.pendingSaved?.subtitle?.javaClass?.simpleName ?: "none"}"
            )
        }
        restoreSubtitleDelayForVideo(currentVideoId)
        contentId?.takeIf { it.isNotBlank() }?.let { id ->
            trackPreferenceDataStore.loadPlaybackSpeed(id)?.let { speed ->
                _uiState.update { it.copy(playbackSpeed = speed) }
            }
        }
        // Load saved watch progress BEFORE player init.
        // This eliminates the race condition where ExoPlayer's STATE_READY
        // callback fired before the DB read completed, causing the resume
        // seek to be silently skipped — the player would start from 0:00
        // or hang in buffering after a late seek.
        val partyPositionMs = partyResumePositionMs()
        if (partyPositionMs != null) {
            pendingResumeProgress = null
            _uiState.update { it.copy(pendingSeekPosition = partyPositionMs) }
        } else if (LivePlaybackUiPolicy.isGuideChannel(contentType, contentId)) {
            pendingResumeProgress = null
        } else if (loadSavedProgress) {
            recordLoadingDiagnosticEvent(
                phase = "loading_saved_progress",
                message = context.getString(com.nuvio.tv.R.string.player_loading_preparing)
            )
            loadSavedProgressSuspend(currentSeason, currentEpisode)
        }
        recordLoadingDiagnosticEvent(
            phase = "initializing_player",
            message = context.getString(com.nuvio.tv.R.string.player_loading_building)
        )
        if (transport.owner === transportOwner) initializePlayer(playbackUrl, playbackHeaders)
    }
}

internal suspend fun PlayerRuntimeController.restoreSubtitleDelayForVideo(videoId: String?) {
    val delayMs = videoId?.takeIf { it.isNotBlank() }?.let { trackPreferenceDataStore.loadSubtitleDelayMs(it) } ?: 0
    subtitleDelayUs.set(delayMs.toLong() * 1_000L)
    _uiState.update { it.copy(subtitleDelayMs = delayMs) }
}

private fun String.safeScrobbleHost(): String {
    return runCatching {
        android.net.Uri.parse(this).host ?: substringBefore("://").takeIf { it.isNotBlank() } ?: "unknown"
    }.getOrDefault("unknown")
}

private suspend fun PlayerRuntimeController.warmTraktEpisodeMappingForCurrentPlayback() {
    val playback = uiState.value
    if (contentType?.lowercase() !in setOf("series", "tv") || contentId.isNullOrBlank() ||
        playback.currentSeason == null || playback.currentEpisode == null) return

    // The service caches by the identity captured here and verifies authentication itself.
    withTimeoutOrNull(12_000L) {
        traktEpisodeMappingService.prefetchEpisodeMapping(
            contentId, contentType, playback.currentVideoId, playback.currentSeason, playback.currentEpisode
        )
    }
}

internal fun PlayerRuntimeController.refreshScrobbleItem() {
    scrobbleSession.reset(buildScrobbleItem())
    logScrobbleDiagnostic("item_refreshed")
}

internal fun PlayerRuntimeController.buildScrobbleItem(): TrackingMediaReference? {
    if (isLivePlaybackForTracking()) return null
    val rawContentId = contentId ?: return null
    val isServerItem = ServerItemRef.isServerId(rawContentId)
    val parentMetaId = if (isServerItem) serverImdbId(rawContentId) ?: return null else rawContentId
    val playback = uiState.value
    val reference = buildTrackingMediaReference(
        contentType = contentType ?: "movie",
        parentMetaId = parentMetaId,
        videoId = playback.currentVideoId.takeUnless { isServerItem },
        title = contentName ?: title,
        releaseInfo = year,
        seasonNumber = playback.currentSeason,
        episodeNumber = playback.currentEpisode,
        episodeTitle = playback.currentEpisodeTitle
    )
    return reference.takeIf { media ->
        media.hasResolvableIdentity &&
            (media.kind == TrackingMediaKind.MOVIE ||
                media.kind == TrackingMediaKind.ANIME ||
                media.episode != null)
    }
}

internal fun PlayerRuntimeController.emitScrobbleStart() {
    if (isLivePlaybackForTracking()) return
    logScrobbleDiagnostic("start_evaluated")
    if (isShortPlaceholderStream()) {
        logScrobbleDiagnostic("start_skipped", "reason=short_placeholder")
        return
    }
    // Don't start a new Trakt scrobble session if playback resumes at ≥80%.
    // This avoids creating a duplicate history entry when the user continues
    // watching something already marked as watched. If the user seeks back
    // below 80%, the next progress update will re-trigger scrobble start.
    val currentProgress = currentPlaybackProgressPercent()
    if (currentProgress >= 80f) {
        logScrobbleDiagnostic("start_skipped", "reason=completion_threshold progress=$currentProgress")
        return
    }

    val requestGeneration = scrobbleSession.begin() ?: return
    logScrobbleDiagnostic("start_queued", "requestGeneration=$requestGeneration")
    scope.launch {
        // Wait for the episode mapping to finish (with its own timeout) so that
        // the scrobble start is sent with the correct season/episode number.
        traktMappingJob?.join()
        val item = buildScrobbleItem()
        if (!scrobbleSession.resolveStart(requestGeneration, item) || item == null) {
            logScrobbleDiagnostic("start_cancelled", "reason=stale_or_missing_item requestGeneration=$requestGeneration")
            return@launch
        }
        val progressPercent = currentPlaybackProgressPercent()
        logScrobbleDiagnostic("start_dispatching", "requestGeneration=$requestGeneration progress=$progressPercent")
        val failures = trackingScrobbleCoordinator.scrobble(
            action = TrackingScrobbleAction.START,
            event = TrackingScrobbleEvent(item, progressPercent.toDouble(), durationSeconds = currentScrobbleDurationSeconds(), profileId = profileId)
        )
        logScrobbleDiagnostic(
            "start_dispatched",
            "requestGeneration=$requestGeneration failures=${failures.map { it.providerId.storageId }}"
        )
        if (!scrobbleSession.markStarted(requestGeneration)) {
            logScrobbleDiagnostic("start_not_recorded", "reason=stale_after_dispatch requestGeneration=$requestGeneration")
            return@launch
        }
        logScrobbleDiagnostic("start_recorded", "requestGeneration=$requestGeneration")
    }
}

internal fun PlayerRuntimeController.emitScrobbleStop(progressPercent: Float? = null) {
    if (isLivePlaybackForTracking()) return
    logScrobbleDiagnostic("stop_evaluated", "providedProgress=${progressPercent ?: "none"}")
    if (isShortPlaceholderStream()) {
        logScrobbleDiagnostic("stop_skipped", "reason=short_placeholder")
        return
    }
    val item = scrobbleSession.item
    if (item == null) {
        logScrobbleDiagnostic("stop_skipped", "reason=no_scrobble_item")
        return
    }

    val provided = progressPercent
    if (!scrobbleSession.active && (provided ?: 0f) < 80f) {
        logScrobbleDiagnostic("stop_skipped", "reason=no_active_scrobble providedProgress=${provided ?: "none"}")
        return
    }

    val percent = provided ?: currentPlaybackProgressPercent()
    logScrobbleDiagnostic("stop_queued", "progress=$percent")
    val durationSeconds = currentScrobbleDurationSeconds()
    scope.launch(kotlinx.coroutines.NonCancellable) {
        logScrobbleDiagnostic("stop_dispatching", "progress=$percent")
        val failures = trackingScrobbleCoordinator.scrobble(
            action = TrackingScrobbleAction.STOP,
            event = TrackingScrobbleEvent(item, percent.toDouble(), durationSeconds = durationSeconds, profileId = profileId)
        )
        logScrobbleDiagnostic("stop_dispatched", "progress=$percent failures=${failures.map { it.providerId.storageId }}")
    }
    scrobbleSession.stop()
    logScrobbleDiagnostic("stop_state_reset", "progress=$percent")
}

internal fun PlayerRuntimeController.emitScrobblePause(progressPercent: Float? = null) {
    if (isLivePlaybackForTracking()) return
    logScrobbleDiagnostic("pause_evaluated", "providedProgress=${progressPercent ?: "none"}")
    if (isShortPlaceholderStream()) {
        logScrobbleDiagnostic("pause_skipped", "reason=short_placeholder")
        return
    }
    val item = scrobbleSession.item
    if (item == null) {
        logScrobbleDiagnostic("pause_skipped", "reason=no_scrobble_item")
        return
    }

    val percent = progressPercent ?: currentPlaybackProgressPercent()
    if (!shouldSendPauseScrobble(scrobbleSession.active, percent)) {
        logScrobbleDiagnostic(
            "pause_skipped",
            "reason=policy active=${scrobbleSession.active} progress=$percent"
        )
        return
    }
    logScrobbleDiagnostic("pause_queued", "progress=$percent")
    val durationSeconds = currentScrobbleDurationSeconds()
    scope.launch(kotlinx.coroutines.NonCancellable) {
        logScrobbleDiagnostic("pause_dispatching", "progress=$percent")
        val failures = trackingScrobbleCoordinator.scrobble(
            action = TrackingScrobbleAction.PAUSE,
            event = TrackingScrobbleEvent(item, percent.toDouble(), durationSeconds = durationSeconds, profileId = profileId)
        )
        logScrobbleDiagnostic("pause_dispatched", "progress=$percent failures=${failures.map { it.providerId.storageId }}")
    }
    scrobbleSession.pause()
    logScrobbleDiagnostic("pause_state_reset", "progress=$percent")
}

internal fun PlayerRuntimeController.emitCompletionScrobbleStop(progressPercent: Float) {
    if (progressPercent < 80f || !scrobbleSession.claimCompletion()) return
    emitScrobbleStop(progressPercent = progressPercent)
}

internal fun PlayerRuntimeController.emitStopScrobbleForCurrentProgress() {
    if (isLivePlaybackForTracking()) return
    val progressPercent = currentPlaybackProgressPercent()
    if (shouldSendStopWhenLeftPaused(scrobbleSession.paused, scrobbleSession.active, progressPercent)) {
        emitStopWhenLeftPaused(progressPercent)
        return
    }
    if (!shouldSendStopScrobble(scrobbleSession.active, progressPercent)) {
        logScrobbleDiagnostic(
            "stop_current_skipped",
            "reason=policy active=${scrobbleSession.active} progress=$progressPercent"
        )
        return
    }
    if (progressPercent < 80f) {
        emitScrobbleStop(progressPercent = progressPercent)
        return
    }
    emitCompletionScrobbleStop(progressPercent = progressPercent)
}

internal fun PlayerRuntimeController.emitPauseScrobbleForCurrentProgress() {
    emitScrobblePause(progressPercent = currentPlaybackProgressPercent())
}

internal fun PlayerRuntimeController.emitSeekScrobbleRestart(progressPercent: Float) {
    if (isLivePlaybackForTracking() || progressPercent < 1f || progressPercent >= 80f) return
    if (isShortPlaceholderStream()) return
    val item = scrobbleSession.item ?: return
    if (!scrobbleSession.active) return
    val durationSeconds = currentScrobbleDurationSeconds()
    val generation = scrobbleSession.generation
    scope.launch {
        trackingScrobbleCoordinator.scrobbleSeekRestart(
            stop = TrackingScrobbleEvent(item, progressPercent.toDouble(), durationSeconds = durationSeconds, profileId = profileId)
        ) {
            val sameItem = generation == scrobbleSession.generation && scrobbleSession.item == item &&
                scrobbleSession.active
            if (!sameItem || isLivePlaybackForTracking() || !isPlaybackCurrentlyPlaying()) null
            else TrackingScrobbleEvent(item, currentPlaybackProgressPercent().toDouble(), durationSeconds = durationSeconds, profileId = profileId)
        }
    }
}

private fun PlayerRuntimeController.emitStopWhenLeftPaused(progressPercent: Float) {
    scrobbleSession.stop()
    val item = scrobbleSession.item ?: return
    if (isLivePlaybackForTracking() || isShortPlaceholderStream()) return
    val event = TrackingScrobbleEvent(item, progressPercent.toDouble(), durationSeconds = currentScrobbleDurationSeconds(), profileId = profileId)
    scope.launch(kotlinx.coroutines.NonCancellable) {
        trackingScrobbleCoordinator.scrobbleStopWhenLeftPaused(event)
    }
}

internal fun PlayerRuntimeController.isLivePlaybackForTracking(): Boolean =
    playbackTimeline.value.isLive || LivePlaybackUiPolicy.isLiveContentType(contentType)

internal fun PlayerRuntimeController.currentScrobbleDurationSeconds(): Long? =
    (currentPlaybackDurationMs().takeIf { it > 0L } ?: lastKnownDuration)
        .takeIf { it >= 1_000L }?.div(1_000L)

internal fun PlayerRuntimeController.flushPlaybackSnapshotForSwitchOrExit() {
    logScrobbleDiagnostic("flush_switch_or_exit")
    emitStopScrobbleForCurrentProgress()
    saveWatchProgress()
}

internal fun PlayerRuntimeController.logScrobbleDiagnostic(
    stage: String,
    detail: String = ""
) {
    val item = scrobbleSession.item?.scrobbleDiagnosticIdentity() ?: "media=none"
    Log.d(
        TRACKING_SCROBBLE_DIAGNOSTIC_TAG,
        "player stage=$stage engine=$currentInternalPlayerEngine uiPlaying=${_uiState.value.isPlaying} " +
            "requested=${scrobbleSession.active} sent=${scrobbleSession.started} " +
            "generation=${scrobbleSession.generation} $item $detail".trim()
    )
}
