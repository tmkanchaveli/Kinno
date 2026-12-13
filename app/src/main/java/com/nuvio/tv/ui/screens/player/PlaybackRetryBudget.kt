package com.nuvio.tv.ui.screens.player

/** Media3 and MPV share playback attempts. Before the first frame, Media3 also has a startup budget. */
internal class PlaybackRetryBudget {
    @Volatile var startupAttempts = 0
        private set
    @Volatile var playbackAttempts = 0
        private set
    private var parsingProbeUsed = false

    /** Both reserve operations return a one-based attempt number for logs and retry policy. */
    @Synchronized fun reserveStartup(): Int? {
        if (startupAttempts >= MAX_ATTEMPTS) return null
        return ++startupAttempts
    }

    @Synchronized fun reservePlayback(): Int? {
        if (playbackAttempts >= MAX_ATTEMPTS) return null
        return ++playbackAttempts
    }

    @Synchronized fun reserveParsingProbe(): Boolean {
        if (parsingProbeUsed) return false
        parsingProbeUsed = true
        return true
    }

    @Synchronized fun resetParsingProbe() { parsingProbeUsed = false }
    @Synchronized fun resetPlaybackAttempts() { playbackAttempts = 0 }

    @Synchronized fun reset() {
        startupAttempts = 0
        playbackAttempts = 0
        parsingProbeUsed = false
    }

    companion object {
        const val MAX_ATTEMPTS = 2
    }
}
