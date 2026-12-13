package com.nuvio.tv.core.player

internal object ProviderStatusVideo {
    private val torrentioNotice = Regex(
        """/videos/(?:failed_(?:access|infringement|opening|rar|too_big|unavailable|unexpected)|download_failed|blocked_access|downloading|limits_exceeded)_v\d+\.mp4$"""
    )

    fun matchesUrl(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return "/debrid-sync/" in path ||
            ("/status_videos/" in path && path.endsWith(".mp4")) ||
            torrentioNotice.containsMatchIn(path)
    }

    fun shouldIgnore(durationMs: Long, isStatusVideo: Boolean): Boolean =
        isStatusVideo && durationMs in 1..120_999L
}
