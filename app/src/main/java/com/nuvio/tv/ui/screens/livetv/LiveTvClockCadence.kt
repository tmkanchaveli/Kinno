package com.nuvio.tv.ui.screens.livetv

internal const val LIVE_TV_CLOCK_INTERVAL_MILLIS = 30_000L

/** Keep the existing sample's deadline when a retained page resumes. Zero means refresh now. */
internal fun liveTvClockDelayMillis(sampledAtMillis: Long, currentTimeMillis: Long): Long {
    if (currentTimeMillis < sampledAtMillis) return 0L
    val elapsed = currentTimeMillis - sampledAtMillis
    if (elapsed < 0L || elapsed >= LIVE_TV_CLOCK_INTERVAL_MILLIS) return 0L
    return LIVE_TV_CLOCK_INTERVAL_MILLIS - elapsed
}
