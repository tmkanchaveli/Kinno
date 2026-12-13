package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.logging.redactDiagnosticText

import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.Player
import com.nuvio.tv.data.repository.PlaybackIssueLoadingInput
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val LOADING_ISSUE_REPORT_DELAY_MS = 45_000L
internal fun PlayerRuntimeController.resetLoadingDiagnostics(
    phase: String,
    message: String? = null,
    progress: Float? = null
) {
    recordLoadingDiagnosticEvent(phase = phase, message = message, progress = progress, restart = true)
    scheduleLoadingIssueReportAvailability()
}

internal fun PlayerRuntimeController.setLoadingStatus(
    phase: String,
    message: String?,
    progress: Float? = null,
    showOverlay: Boolean? = null,
    detail: String? = null
) {
    recordLoadingDiagnosticEvent(phase = phase, message = message, progress = progress, detail = detail)
    _uiState.update { state ->
        state.copy(
            showLoadingOverlay = showOverlay ?: state.showLoadingOverlay,
            loadingMessage = message?.let(::redactDiagnosticText),
            loadingProgress = progress
        )
    }
}

internal fun PlayerRuntimeController.recordLoadingDiagnosticEvent(
    phase: String,
    message: String? = null,
    progress: Float? = null,
    detail: String? = null,
    restart: Boolean = false
) {
    loadingHistory.record(phase, message, progress, detail, SystemClock.elapsedRealtime(), System.currentTimeMillis(),
        launchStartedAtElapsedMs, currentInternalPlayerEngine.toString(), currentStreamUrl.safePlaybackRawHost(), restart)
}

internal fun PlayerRuntimeController.finishLoadingDiagnostics(phase: String) {
    recordLoadingDiagnosticEvent(phase = phase, message = null, progress = 1f)
    startupLoadingReportJob?.cancel()
    startupLoadingReportJob = null
    _uiState.update {
        it.copy(
            loadingIssueReportVisible = false,
            loadingIssueElapsedMs = 0L
        )
    }
}

internal fun PlayerRuntimeController.scheduleLoadingIssueReportAvailability() {
    startupLoadingReportJob?.cancel()
    startupLoadingReportJob = scope.launch {
        delay(LOADING_ISSUE_REPORT_DELAY_MS)
        val state = _uiState.value
        if (state.playbackIssueReportsEnabled && !hasRenderedFirstFrame && state.error == null && state.showLoadingOverlay) {
            val elapsedMs = loadingHistory.elapsedMs(SystemClock.elapsedRealtime())
            _uiState.update {
                it.copy(
                    loadingIssueReportVisible = true,
                    loadingIssueElapsedMs = elapsedMs
                )
            }
        }
    }
}

internal fun PlayerRuntimeController.buildPlaybackIssueLoadingInput(reportReason: String): PlaybackIssueLoadingInput {
    val now = SystemClock.elapsedRealtime()
    val state = _uiState.value
    val player = _exoPlayer
    val history = loadingHistory.snapshot(now)
    return PlaybackIssueLoadingInput(
        phase = history.phase.ifBlank { "unknown" },
        message = (state.loadingMessage ?: history.message)?.let(::redactDiagnosticText),
        progress = state.loadingProgress ?: history.progress,
        elapsedMs = history.elapsedMs,
        phaseElapsedMs = history.phaseElapsedMs,
        reportReason = reportReason,
        loadingOverlayVisible = state.showLoadingOverlay,
        loadingStatusVisible = state.showPlayerLoadingStatus,
        hasRenderedFirstFrame = hasRenderedFirstFrame,
        exoPlayerCreated = player != null,
        exoPlaybackState = player?.playbackState,
        exoPlaybackStateName = player?.playbackState?.playbackStateName(),
        exoIsLoading = player?.isLoading,
        exoPlayWhenReady = player?.playWhenReady,
        mpvAttached = mpvView != null,
        startupRetryCount = retryBudget.startupAttempts,
        errorRetryCount = retryBudget.playbackAttempts,
        timeoutRecoveryAttempts = timeoutRecoveryAttempts,
        isLoadingAddonSubtitles = state.isLoadingAddonSubtitles,
        addonSubtitlesCount = state.addonSubtitles.size,
        isLoadingSourceStreams = state.isLoadingSourceStreams,
        isLoadingEpisodeStreams = state.isLoadingEpisodeStreams,
        torrentDownloadSpeed = state.torrentDownloadSpeed,
        torrentPeers = state.torrentPeers,
        torrentSeeds = state.torrentSeeds,
        rawEventLines = history.rawLines,
        events = history.events
    )
}

private fun Int.playbackStateName(): String =
    when (this) {
        Player.STATE_IDLE -> "IDLE"
        Player.STATE_BUFFERING -> "BUFFERING"
        Player.STATE_READY -> "READY"
        Player.STATE_ENDED -> "ENDED"
        else -> "UNKNOWN"
    }

private fun String.safePlaybackRawHost(): String {
    return runCatching {
        Uri.parse(this).host ?: substringBefore("://").takeIf { it.isNotBlank() } ?: "unknown"
    }.getOrDefault("unknown")
}
