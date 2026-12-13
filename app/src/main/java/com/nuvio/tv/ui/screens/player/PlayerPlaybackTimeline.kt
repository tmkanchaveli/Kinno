package com.nuvio.tv.ui.screens.player

import androidx.media3.common.Player
import androidx.media3.common.Timeline
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Owns transport samples, live detection and the watch clock for the active playback session. */
internal class PlayerPlaybackTimeline(
    contentType: String?,
    private val elapsedRealtime: () -> Long,
    private val onLiveChanged: (Boolean) -> Unit
) {
    private val initial = PlaybackTimelineState(isLive = LivePlaybackUiPolicy.isLiveContentType(contentType))
    private val published = MutableStateFlow(initial)
    val state = published.asStateFlow()

    private val watchClock = LivePlaybackWatchClock()
    private var durationGrowth = LivePlaybackUiPolicy.DurationGrowth()
    private var nativeWindow: Timeline.Window? = null

    @Synchronized
    fun setPosition(positionMs: Long) {
        published.value = published.value.copy(currentPosition = positionMs.coerceAtLeast(0L))
    }

    @Synchronized
    fun setDuration(durationMs: Long) {
        published.value = published.value.copy(duration = durationMs.coerceAtLeast(0L))
    }

    @Synchronized
    fun nativeLiveEdgeMs(player: Player): Long? {
        if (!player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) return null
        val timeline = player.currentTimeline
        val index = player.currentMediaItemIndex
        if (index !in 0 until timeline.windowCount) return null
        val scratch = nativeWindow ?: Timeline.Window().also { nativeWindow = it }
        val window = timeline.getWindow(index, scratch)
        return LivePlaybackUiPolicy.seekableLiveEdgeMs(
            hasSeekableLiveWindow = window.isLive && window.isSeekable && !window.isPlaceholder && window.isDynamic,
            defaultPositionMs = window.defaultPositionMs,
            durationMs = window.durationMs
        )
    }

    @Synchronized
    fun publishMpv(
        mediaKey: String?,
        fromRequestedMedia: Boolean,
        currentPosition: Long,
        duration: Long,
        bufferedPosition: Long,
        playerReportsLive: Boolean,
        isPlaying: Boolean
    ) {
        durationGrowth = LivePlaybackUiPolicy.nextDurationGrowth(durationGrowth, mediaKey, duration, fromRequestedMedia)
        publish(currentPosition, duration, bufferedPosition, playerReportsLive || durationGrowth.grew, isPlaying)
    }

    @Synchronized
    fun publish(
        currentPosition: Long,
        duration: Long,
        bufferedPosition: Long,
        playerReportsLive: Boolean,
        isPlaying: Boolean,
        seekableLiveEdgeMs: Long? = null
    ) {
        val wasLive = published.value.isLive
        val isLive = LivePlaybackUiPolicy.nextLiveLatch(playerReportsLive, wasLive)
        val watched = watchClock.watchedDurationMs(isLive, isPlaying, elapsedRealtime())
        published.value = PlaybackTimelineState(
            currentPosition = currentPosition.coerceAtLeast(0L),
            duration = duration.coerceAtLeast(0L),
            bufferedPosition = bufferedPosition.coerceAtLeast(0L),
            isLive = isLive,
            watchedDurationMs = watched,
            seekableLiveEdgeMs = seekableLiveEdgeMs
        )
        if (isLive != wasLive) onLiveChanged(isLive)
    }

    @Synchronized
    fun reset() {
        watchClock.reset()
        durationGrowth = LivePlaybackUiPolicy.DurationGrowth()
        nativeWindow = null
        val wasLive = published.value.isLive
        published.value = initial
        if (initial.isLive != wasLive) onLiveChanged(initial.isLive)
    }
}
