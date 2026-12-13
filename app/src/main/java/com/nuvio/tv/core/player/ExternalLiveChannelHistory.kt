package com.nuvio.tv.core.player

/** Android returns an untagged result. Overlapping activity launches cannot prove which stream advanced. */
internal class ExternalLiveChannelHistory {
    private var outstandingResults = 0
    private var uniqueResultOwner: ExternalPlaybackMetadata? = null
    private var owner: ExternalPlaybackMetadata? = null
    private var launchPositionMs = 0L
    private var notify: (() -> Unit)? = null

    fun launched(metadata: ExternalPlaybackMetadata, positionMs: Long, expectsResult: Boolean, onPlayed: (() -> Unit)?) {
        owner = metadata
        launchPositionMs = positionMs.coerceAtLeast(0)
        notify = onPlayed
        if (expectsResult) {
            outstandingResults++
            uniqueResultOwner = metadata.takeIf { outstandingResults == 1 }
        }
    }

    fun activityReturned(metadata: ExternalPlaybackMetadata?, positionMs: Long?) {
        if (outstandingResults == 0) return
        outstandingResults--
        val identified = uniqueResultOwner
        uniqueResultOwner = null
        if (identified != null && metadata === identified) monitorReported(identified, positionMs)
    }

    fun monitorReported(metadata: ExternalPlaybackMetadata, positionMs: Long?) {
        if (metadata !== owner || positionMs == null || positionMs <= launchPositionMs) return
        val confirmed = notify ?: return
        notify = null
        confirmed()
    }

    fun forgetChannel() {
        owner = null
        notify = null
    }
}
