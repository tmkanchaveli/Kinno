package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.player.ProviderStatusVideo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NaturalPlaybackCompletionRulesTest {

    @Test
    fun `real episode end is treated as natural completion`() {
        assertTrue(
            shouldTreatAsNaturalPlaybackCompletion(
                hasRenderedFirstFrame = true,
                hasFatalError = false,
                durationMs = 2_400_000L // 40 min
            )
        )
    }

    @Test
    fun `short debrid placeholder is not natural completion`() {
        // Comet-style cache-sync / error clips are a few seconds long.
        assertFalse(
            shouldTreatAsNaturalPlaybackCompletion(
                hasRenderedFirstFrame = true,
                hasFatalError = false,
                durationMs = 5_000L, providerStatusVideo = true
            )
        )
        assertFalse(
            shouldTreatAsNaturalPlaybackCompletion(
                hasRenderedFirstFrame = true,
                hasFatalError = false,
                durationMs = 30_000L, providerStatusVideo = true
            )
        )
        assertFalse(
            shouldTreatAsNaturalPlaybackCompletion(
                hasRenderedFirstFrame = true,
                hasFatalError = false,
                durationMs = 120_999L, providerStatusVideo = true
            )
        )
    }

    @Test
    fun `just over placeholder threshold is natural completion`() {
        assertTrue(
            shouldTreatAsNaturalPlaybackCompletion(
                hasRenderedFirstFrame = true,
                hasFatalError = false,
                durationMs = 121_000L
            )
        )
    }

    @Test
    fun `no first frame is not natural completion`() {
        assertFalse(
            shouldTreatAsNaturalPlaybackCompletion(
                hasRenderedFirstFrame = false,
                hasFatalError = false,
                durationMs = 2_400_000L
            )
        )
    }

    @Test
    fun `fatal error is not natural completion`() {
        assertFalse(
            shouldTreatAsNaturalPlaybackCompletion(
                hasRenderedFirstFrame = true,
                hasFatalError = true,
                durationMs = 2_400_000L
            )
        )
    }

    @Test
    fun `zero or unknown duration is still allowed when first frame rendered`() {
        // Match external-player behavior: missing duration is left to the normal path.
        assertTrue(
            shouldTreatAsNaturalPlaybackCompletion(
                hasRenderedFirstFrame = true,
                hasFatalError = false,
                durationMs = 0L
            )
        )
    }

    @Test
    fun `genuine short material can finish, including media returned through a playback gateway`() {
        assertTrue(shouldTreatAsNaturalPlaybackCompletion(true, false, 5_000L))
        assertTrue(shouldTreatAsNaturalPlaybackCompletion(true, false, 90_000L))
        assertFalse(ProviderStatusVideo.matchesUrl("https://example.test/config/playback/file.mp4"))
        assertFalse(ProviderStatusVideo.matchesUrl("https://example.test/media/clip.mp4?ref=/debrid-sync/abc"))
        assertFalse(ProviderStatusVideo.matchesUrl("https://example.test/media/downloading.mp4"))
    }

    @Test
    fun `provider notices are recognized on both source and redirect URLs`() {
        assertTrue(ProviderStatusVideo.matchesUrl("https://example.test/config/debrid-sync/1"))
        assertTrue(ProviderStatusVideo.matchesUrl("https://example.test/assets/status_videos/AUTH_ERROR.mp4"))
        assertTrue(ProviderStatusVideo.matchesUrl("https://example.test/videos/failed_rar_v1.mp4?nonce=test"))
        assertTrue(ProviderStatusVideo.shouldIgnore(120_999L, true))
        assertFalse(ProviderStatusVideo.shouldIgnore(121_000L, true))
    }
}
