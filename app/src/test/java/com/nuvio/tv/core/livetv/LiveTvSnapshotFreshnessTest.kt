package com.nuvio.tv.core.livetv

import org.junit.Assert.*
import org.junit.Test

class LiveTvSnapshotFreshnessTest {
    private val now = 1_800_000_000_000L
    private val channel = LiveTvChannel("one", "Fixture", "https://example.test/live")
    private fun snapshot(at: Long = now - 60_000) = LiveTvSnapshot("fixture", at, listOf(channel), emptyMap())

    @Test fun `no guide ever is a legitimate fresh channel snapshot`() {
        assertTrue(isFreshLiveTvSnapshot(snapshot(), now))
    }

    @Test fun `twelve hour boundary refreshes while one millisecond younger stays fresh`() {
        assertFalse(isFreshLiveTvSnapshot(snapshot(now - LIVE_TV_SNAPSHOT_FRESH_MILLIS), now))
        assertTrue(isFreshLiveTvSnapshot(snapshot(now - LIVE_TV_SNAPSHOT_FRESH_MILLIS + 1), now))
    }

    @Test fun `expired known guide refreshes even when pruning removed every programme`() {
        assertFalse(isFreshLiveTvSnapshot(snapshot().copy(guideCoverageEndMillis = now), now))
        assertFalse(isFreshLiveTvSnapshot(snapshot().copy(guideCoverageEndMillis = now - 1), now))
        assertTrue(isFreshLiveTvSnapshot(snapshot().copy(guideCoverageEndMillis = now + 1), now))
    }

    @Test fun `future or inconsistent clock values cannot suppress refresh`() {
        assertFalse(isFreshLiveTvSnapshot(snapshot(now + 1), now))
        assertFalse(isFreshLiveTvSnapshot(snapshot().copy(lastSuccessfulRefreshMillis = now), now))
        assertFalse(isFreshLiveTvSnapshot(snapshot(0), now))
        assertFalse(isFreshLiveTvSnapshot(snapshot(), -1))
    }

    @Test fun `missing success or empty channels must refresh`() {
        assertFalse(isFreshLiveTvSnapshot(null, now))
        assertFalse(isFreshLiveTvSnapshot(snapshot().copy(channels = emptyList()), now))
        assertFalse(isFreshLiveTvSnapshot(snapshot().copy(lastSuccessfulRefreshMillis = null), now))
    }

    @Test fun `success time controls freshness rather than later persistence time`() {
        assertFalse(isFreshLiveTvSnapshot(snapshot().copy(lastSuccessfulRefreshMillis = now - LIVE_TV_SNAPSHOT_FRESH_MILLIS), now))
    }
}
