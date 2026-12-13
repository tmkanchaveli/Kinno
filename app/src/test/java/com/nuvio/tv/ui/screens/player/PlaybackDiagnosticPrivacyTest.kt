package com.nuvio.tv.ui.screens.player

import org.junit.After
import org.junit.Before
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackDiagnosticPrivacyTest {
    private val unsafeLine = "request failed https://provider.example/live/fixture-user/fixture-password/123.ts?token=fixture-token Authorization: Bearer fixture-bearer"

    @After
    @Before
    fun clearDiagnosticBuffers() {
        LoggingDataSource.clear()
        PlaybackConnectionEvents.clear()
    }

    @Test
    fun `data source diagnostic buffer redacts credentials before keeping the event`() {
        LoggingDataSource.recordEvent(unsafeLine)
        assertSafe(LoggingDataSource.recentEvents().single())
    }

    @Test
    fun `connection diagnostic buffer redacts credentials before keeping the event`() {
        PlaybackConnectionEvents.recordEvent(unsafeLine)
        assertSafe(PlaybackConnectionEvents.recentEvents().single())
    }

    @Test
    fun `analytics redacts before truncation and report snapshot assembly`() {
        val diagnostics = PlayerPlaybackAnalyticsDiagnostics()
        diagnostics.recordRawEventLine(unsafeLine + "x".repeat(2500))
        val snapshot = diagnostics.snapshot(null, false, 0, 0L, 0L)
        assertTrue(snapshot.rawEventLines.isNotEmpty())
        snapshot.rawEventLines.forEach(::assertSafe)
        snapshot.rawEvents.forEach(::assertSafe)
    }

    private fun assertSafe(value: String) {
        for (secret in listOf("fixture-user", "fixture-password", "fixture-token", "fixture-bearer")) {
            assertFalse("Diagnostic exposed a synthetic credential", value.contains(secret))
        }
    }
}
