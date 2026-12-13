package com.nuvio.tv.ui.screens.player

import androidx.media3.exoplayer.SeekParameters
import kotlinx.coroutines.flow.update

/** The engine stays parked at the real playhead while the viewer explores a draft. */
internal fun PlayerRuntimeController.browseSeekBy(deltaMs: Long) {
    val state = _uiState.value
    if (isInBackground || state.playbackEnded || state.error != null || !hasRenderedFirstFrame ||
        state.isLive || playbackTimeline.value.isLive || LivePlaybackUiPolicy.isLiveContentType(contentType)
    ) return
    if (!isUsingMpvEngine() && _exoPlayer?.isCurrentMediaItemSeekable != true) return
    if (!state.seekBrowseActive && (state.pendingSeekPosition != null || pendingResumeProgress != null)) return
    val duration = currentPlaybackDurationMs().takeIf { it > 0L } ?: return
    val base = (state.pendingPreviewSeekPosition ?: currentPlaybackPositionMs() ?: return).coerceIn(0L, duration)
    val target = base + deltaMs.coerceIn(-base, duration - base)
    if (state.seekBrowseActive) {
        pendingPreviewSeekPosition = target
        return
    }

    val wasPlaying = hasActivePlayIntent()
    hideControlsJob?.cancel()
    hideSeekOverlayJob?.cancel()
    pauseOverlayJob?.cancel()
    _uiState.update {
        it.copy(
            seekBrowseWasPlaying = wasPlaying,
            pendingPreviewSeekPosition = target,
            showPauseOverlay = false,
            showSeekOverlay = !it.showControls,
        )
    }
    stopWatchProgressSaving()
    if (isUsingMpvEngine()) {
        // libmpv reports core-idle while parked, which its polling loop normally presents as buffering.
        stopProgressUpdates()
    }
    if (wasPlaying) setPlaybackPaused(true)
    currentPlaybackPositionMs()?.let(transportTimeline::setPosition)
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun PlayerRuntimeController.finishSeekBrowse(commit: Boolean) {
    val state = _uiState.value
    val wasPlaying = state.seekBrowseWasPlaying ?: return
    val target = if (commit) {
        val duration = currentPlaybackDurationMs()
        val requested = state.pendingPreviewSeekPosition?.takeIf { duration > 0L }?.coerceIn(0L, duration)
        if (requested != null && isPartyControlLocked) ownSeekTarget(requested) else requested
    } else null

    if (target != null) {
        if (!wasPlaying) userPausedManually = true
        clearPendingInitialResumePosition()
        seekPlaybackTo(target, SeekParameters.EXACT, exact = true)
        transportTimeline.setPosition(target)
    }
    discardSeekBrowse()
    if (wasPlaying) {
        setPlaybackPaused(false)
        if (isUsingMpvEngine()) {
            startProgressUpdates()
            startWatchProgressSaving()
        }
        if (state.showControls) scheduleHideControls()
    } else {
        schedulePauseOverlay()
    }
    if (target != null) {
        scheduleProgressSyncAfterSeek()
        publishPartyPlayback(positionMs = target, paused = !wasPlaying)
    }
}

/** Releases a draft when its playback session is being interrupted or replaced. */
internal fun PlayerRuntimeController.discardSeekBrowse() {
    _uiState.update {
        if (it.seekBrowseActive) {
            it.copy(seekBrowseWasPlaying = null, pendingPreviewSeekPosition = null, showSeekOverlay = false)
        } else it
    }
}
