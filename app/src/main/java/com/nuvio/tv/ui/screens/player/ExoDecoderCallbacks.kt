package com.nuvio.tv.ui.screens.player

import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A retry, source switch or exit supersedes outstanding asynchronous decoder preparation. */
internal class DecoderPreparation {
    private var job: Job? = null

    fun start(scope: CoroutineScope, prepare: suspend CoroutineScope.() -> Unit) {
        cancel()
        val next = scope.launch(start = CoroutineStart.LAZY, block = prepare)
        job = next
        next.start()
    }

    fun cancel() {
        job?.cancel()
        job = null
    }
}

internal fun PlayerRuntimeController.retireDecoderForReplacement() {
    decoderPreparation.cancel()
    cancelStableProgressReset()
    exoDecoderCallbacks?.let { callbacks ->
        callbacks.retire()
        stopProgressUpdates()
        stopWatchProgressSaving()
        // A replacement that starts paused never emits an isPlaying change from its initial false.
        _uiState.update { it.copy(isPlaying = false) }
    }
    errorRetryJob?.cancel()
    mpvInitializationInProgress = false
    cancelAfrPreflight()
}

/** Owns the listeners for one native decoder. All operations run on its application looper. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class ExoDecoderCallbacks(
    private val player: ExoPlayer,
    private val ownsPlayer: () -> Boolean,
) {
    private var retired = false
    private var playback: Player.Listener? = null
    private var analytics: AnalyticsListener? = null
    val isActive: Boolean get() = !retired && ownsPlayer()

    fun attach(playback: Player.Listener, analytics: AnalyticsListener) {
        check(!retired && this.playback == null)
        this.playback = playback
        this.analytics = analytics
        try {
            player.addListener(playback)
            player.addAnalyticsListener(analytics)
        } catch (error: RuntimeException) {
            detach()
            throw error
        }
    }

    /** Revoke delivery before teardown methods that may emit synchronously. */
    fun retire() {
        retired = true
        playback?.let(player::removeListener)
        playback = null
    }

    /** Keep release-only analytics attached until Media3 finishes releasing its decoder. */
    fun detach() {
        retire()
        analytics?.let(player::removeAnalyticsListener)
        analytics = null
    }
}
