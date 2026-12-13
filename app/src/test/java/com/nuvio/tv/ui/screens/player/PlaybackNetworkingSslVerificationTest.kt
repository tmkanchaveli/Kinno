package com.nuvio.tv.ui.screens.player

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackNetworkingSslVerificationTest {
    @Test
    fun mediaAndSubtitleRequestsUseThePlatformHostnameVerifier() {
        val platform = OkHttpClient()
        for (client in listOf(PlayerPlaybackNetworking.playbackHttpClient, subtitleHttpClient)) {
            assertSame(platform.hostnameVerifier, client.hostnameVerifier)
            assertTrue(client.retryOnConnectionFailure)
        }
        assertEquals(15_000, PlayerPlaybackNetworking.playbackHttpClient.connectTimeoutMillis)
        assertEquals(15_000, PlayerPlaybackNetworking.playbackHttpClient.readTimeoutMillis)
    }
}
