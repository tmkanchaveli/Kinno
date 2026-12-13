package com.nuvio.tv.ui.screens.player

import android.content.Intent
import android.media.audiofx.AudioEffect
import kotlinx.coroutines.flow.update

internal fun PlayerRuntimeController.releasePlayer() {
    releasePlayer(flushPlaybackState = true)
}

// A rebuild on the same stream passes keepTorrentStream: currentStreamUrl is then the torrent
// engine's local url, which stops serving once the torrent stream is stopped.
internal fun PlayerRuntimeController.releasePlayer(
    flushPlaybackState: Boolean,
    keepTorrentStream: Boolean = false
) {
    discardSeekBrowse()
    vodSourceWait.clear()
    logScrobbleDiagnostic("release_player", "flushPlaybackState=$flushPlaybackState")

    // Capture the visible subtitle before the renderer releases its track list.
    if (trackPreferences.pendingSaved == null) {
        val playback = _uiState.value
        val subIndex = playback.selectedSubtitleTrackIndex
        val internalTrack = playback.subtitleTracks.getOrNull(subIndex)
        val addon = playback.selectedAddonSubtitle
        val visible = when {
            internalTrack != null -> PlayerRuntimeController.RememberedSubtitleSelection.Internal(
                PlayerRuntimeController.RememberedTrackSelection(
                    language = internalTrack.language,
                    name = internalTrack.name,
                    indexHint = subIndex,
                    isForcedHint = internalTrack.isForced
                )
            )
            addon != null -> PlayerRuntimeController.RememberedSubtitleSelection.Addon(
                id = addon.id, url = addon.url, language = addon.lang, addonName = addon.addonName
            )
            else -> null
        }
        trackPreferences.keepForRebuild(currentStreamUrl, visible)
    }

    retireDecoderForReplacement()
    isReleasingPlayer = true
    com.nuvio.tv.core.recommendations.TvRecommendationManager.isPlaybackActive.value = false
    if (flushPlaybackState) {
        if (!keepTorrentStream) stopTorrentStream()
        flushPlaybackSnapshotForSwitchOrExit()
    }

    notifyAudioSessionUpdate(false)
    unregisterAudioDelayRouteCallback()
    audioRouteChangeJob?.cancel()
    audioRouteChangeJob = null

    releaseMediaSession()
    progressJob?.cancel()
    mpvTrackRefreshJob?.cancel()
    mpvTrackRefreshJob = null
    mpvTrackRefreshInProgress = false
    hideControlsJob?.cancel()
    watchProgressSaveJob?.cancel()
    seekProgressSyncJob?.cancel()
    seekSourceLogJob?.cancel()
    seekSourceLogJob = null
    frameRateProbeJob?.cancel()
    hideStreamSourceIndicatorJob?.cancel()
    hideStreamSourceIndicatorJob = null
    _uiState.update { it.copy(showStreamSourceIndicator = false) }
    hidePlayerEngineSwitchInfoJob?.cancel()
    hideSubtitleDelayOverlayJob?.cancel()
    subtitleAutoSyncLoadJob?.cancel()
    cancelAutomaticSubtitleSync() // AutoSync hook
    stopSidecarAddonSubtitle(clearView = true)
    subtitleTimingRefreshJob?.cancel()
    subtitleTimingRefreshJob = null
    playbackPreparationJob?.cancel()
    playbackPreparationJob = null
    traktMappingJob?.cancel()
    traktMappingJob = null
    delayMpvResumeSeekUntilVideoTrack = false
    mpvMediaLoadPrepared = false
    nextEpisodeAutoPlayJob?.cancel()
    nextEpisodeAutoPlayJob = null
    cancelNextEpisodePreload()
    sourceStreamResolution.cancel()
    episodeStreamResolution.cancel()
    stillWatchingPromptJob?.cancel()
    stillWatchingPromptJob = null
    errorRetryJob?.cancel()
    errorRetryJob = null
    releaseMpvPlayer()
    _exoPlayer?.let { player ->
        runCatching { player.playWhenReady = false }
        runCatching { player.pause() }
        runCatching { player.stop() }
        runCatching { player.clearMediaItems() }
        runCatching { player.clearVideoSurface() }
        runCatching { player.releaseAssHandlerCompat() }
        runCatching { player.release() }
        lastDecoderReleaseElapsedMs = android.os.SystemClock.elapsedRealtime()
    }
    exoDecoderCallbacks?.detach()
    exoDecoderCallbacks = null
    _exoPlayer = null
    activeAssVideoEffect = null
    _loadControl = null
    currentBitrateAwareLoadControl = null
    currentParallelChunkOverheadMb = 0
    ffmpegAudioRenderer = null
    updateAudioControlAvailability()
    playbackSpeedAwareAudioSink = null
    pendingPreviewSeekPosition = null
    transportTimeline.reset()
    isReleasingPlayer = false
}

internal fun PlayerRuntimeController.notifyAudioSessionUpdate(active: Boolean) {
    _exoPlayer?.let { player ->
        try {
            val intent = Intent(
                if (active) AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION
                else AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION
            )
            intent.putExtra(AudioEffect.EXTRA_AUDIO_SESSION, player.audioSessionId)
            intent.putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
            if (active) {
                intent.putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MOVIE)
            }
            context.sendBroadcast(intent)
        } catch (e: SecurityException) {
            e.printStackTrace()
        }
    }
}
