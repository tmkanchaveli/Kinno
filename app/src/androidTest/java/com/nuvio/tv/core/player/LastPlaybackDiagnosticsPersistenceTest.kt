package com.nuvio.tv.core.player

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LastPlaybackDiagnosticsPersistenceTest {
    @Test fun legacyJsonIsScrubbedWhenReadAndRewritten() {
        val legacy = JSONObject().put("host", "example.test")
            .put("streamUrl", "https://example.test/live/legacy-user/legacy-password/1.ts")
            .put("headersJson", "{\"Cookie\":\"legacy-cookie\"}")
            .put("result", "Failed https://example.test/live/legacy-user/legacy-password/1.ts")
            .put("videoCodec", "HEVC").toString()
        val read = LastPlaybackDiagnostics.fromJson(legacy)
        assertNull(read.streamUrl)
        assertNull(read.headersJson)
        assertEquals("HEVC", read.videoCodec)
        val rewritten = read.toJson()
        listOf("legacy-user", "legacy-password", "legacy-cookie").forEach { assertFalse(rewritten.contains(it)) }
    }
}
