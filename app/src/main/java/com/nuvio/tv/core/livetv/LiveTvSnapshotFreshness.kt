package com.nuvio.tv.core.livetv

internal const val LIVE_TV_SNAPSHOT_FRESH_MILLIS = 12 * 60 * 60 * 1000L

/** Only a fully successful recent refresh can suppress the automatic startup request. */
internal fun isFreshLiveTvSnapshot(snapshot: LiveTvSnapshot?, nowMillis: Long): Boolean {
    if (snapshot == null || snapshot.channels.isEmpty()) return false
    val successfulAt = snapshot.lastSuccessfulRefreshMillis ?: return false
    if (successfulAt <= 0 || successfulAt > snapshot.savedAtMillis || snapshot.savedAtMillis > nowMillis) return false
    if (nowMillis - successfulAt >= LIVE_TV_SNAPSHOT_FRESH_MILLIS) return false
    return snapshot.guideCoverageEndMillis?.let { it > nowMillis } ?: true
}
