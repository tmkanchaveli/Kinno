package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.tracking.TrackingMediaReference

/** Player events and their main-scope continuations own one tracking session per item. */
internal class PlayerScrobbleSession {
    private enum class Phase { IDLE, STARTING, PLAYING, PAUSED }

    private var phase = Phase.IDLE
    private var completionClaimed = false
    var generation = 0L
        private set
    var item: TrackingMediaReference? = null
        private set
    val active get() = phase == Phase.STARTING || phase == Phase.PLAYING
    val paused get() = phase == Phase.PAUSED
    val started get() = phase == Phase.PLAYING

    fun reset(media: TrackingMediaReference?) {
        stop()
        item = media
        completionClaimed = false
    }

    fun begin(): Long? {
        if (active) return null
        phase = Phase.STARTING
        return ++generation
    }

    fun resolveStart(ticket: Long, media: TrackingMediaReference?): Boolean {
        if (generation != ticket || phase != Phase.STARTING) return false
        item = media
        if (media == null) stop()
        return media != null
    }

    fun markStarted(ticket: Long): Boolean {
        if (generation != ticket || phase != Phase.STARTING) return false
        phase = Phase.PLAYING
        return true
    }

    fun pause() {
        generation++
        phase = Phase.PAUSED
    }

    fun stop() {
        generation++
        phase = Phase.IDLE
    }

    fun claimCompletion(): Boolean {
        if (completionClaimed || item == null) return false
        completionClaimed = true
        return true
    }
}
