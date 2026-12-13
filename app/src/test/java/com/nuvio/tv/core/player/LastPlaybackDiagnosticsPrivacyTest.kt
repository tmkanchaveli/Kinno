package com.nuvio.tv.core.player

import org.junit.Assert.*
import org.junit.Test

class LastPlaybackDiagnosticsPrivacyTest {
    @Test fun redactedSnapshotOmitsPlayableCredentialsAndKeepsTechnicalData() {
        val diagnostic = LastPlaybackDiagnostics(host = "https://fixture-user:fixture-password@example.test/private-path",
            streamUrl = "https://example.test/live/fixture-user/fixture-password/1.ts", headersJson = "Cookie: fixture-cookie",
            videoCodec = "HEVC", firstFrameMs = 230, result = "Error at https://example.test/live/fixture-user/fixture-password/1.ts")
        val safe = diagnostic.redacted()
        assertEquals("example.test", safe.host)
        assertNull(safe.streamUrl)
        assertNull(safe.headersJson)
        assertEquals("HEVC", safe.videoCodec)
        assertEquals(230L, safe.firstFrameMs)
        assertFalse(safe.result.contains("fixture-password"))
        assertFalse(diagnostic.toString().contains("fixture-password"))
        assertEquals(safe, safe.redacted())
    }
}
