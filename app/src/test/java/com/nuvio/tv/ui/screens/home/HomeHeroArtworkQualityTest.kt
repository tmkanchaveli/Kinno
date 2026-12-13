package com.nuvio.tv.ui.screens.home

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeHeroArtworkQualityTest {
    @Test fun currentOutputAndUiSurfaceBoundTheSettledHeroIndependently() {
        assertEquals(HomeHeroArtworkQuality(1920, 1080, 1920),
            homeHeroArtworkQuality(1920, 1080, 1920, 1080, false))
        assertEquals(HomeHeroArtworkQuality(1920, 1080, 1920),
            homeHeroArtworkQuality(1920, 1080, 3840, 2160, false))
        assertEquals(HomeHeroArtworkQuality(1920, 1080, 1920),
            homeHeroArtworkQuality(3840, 2160, 3840, 2160, false))
        assertEquals(HomeHeroArtworkQuality(1920, 1080, 1920),
            homeHeroArtworkQuality(3840, 2160, 1920, 1080, false))
        assertEquals(HomeHeroArtworkQuality(1920, 1080, 1920),
            homeHeroArtworkQuality(2560, 1440, null, null, false))
    }

    @Test fun lowerRamSmallViewportsAndUnknownOutputStayBounded() {
        assertEquals(HomeHeroArtworkQuality(1280, 720, 1280),
            homeHeroArtworkQuality(3840, 2160, 3840, 2160, true))
        assertEquals(HomeHeroArtworkQuality(800, 300, 800),
            homeHeroArtworkQuality(800, 300, 3840, 2160, false))
        assertEquals(HomeHeroArtworkQuality(1920, 1080, 1920),
            homeHeroArtworkQuality(7680, 4320, 7680, 4320, false))
        assertEquals(HomeHeroArtworkQuality(1, 1, 1),
            homeHeroArtworkQuality(0, -1, null, null, false))
    }

    @Test fun tmdbRequestsAVerifiedPublicRenditionOfTheSameFile() {
        val base = "https://image.tmdb.org/t/p"
        val source = "$base/w500/QbtctI8EzlhsyFDMUMyG3fli8B.jpg"
        for ((width, expected) in listOf(720 to "w780", 1280 to "w1280", 1920 to "w1920", 3840 to "w1920")) {
            assertEquals(source.replace("/w500/", "/$expected/"), homeHeroArtworkSource(source, quality(width)))
        }
        val original = source.replace("/w500/", "/original/")
        assertEquals(source.replace("/w500/", "/w1280/"), homeHeroArtworkSource(original, quality(1280)))
    }

    @Test fun metahubResolvesTheSameSeriesAtTheLargerBackdropTier() {
        val base = "https://images.metahub.space/background"
        val title = "tt27995113/img"
        assertEquals("$base/medium/$title", homeHeroArtworkSource("$base/small/$title", quality(1280)))
        assertEquals("$base/large/$title", homeHeroArtworkSource("$base/medium/$title", quality(1920)))
        assertEquals("$base/medium/$title", homeHeroArtworkSource("$base/medium/$title", quality(1280)))
        assertEquals("$base/large/$title", homeHeroArtworkSource("$base/original/$title", quality(3840)))
    }

    @Test fun customSignedCroppedAndUnrecognizedRoutesRetainTheirExactUrls() {
        val paths = listOf(
            "https://image.tmdb.org/t/p/w1280/backdrop.jpg?signature=fixture",
            "https://image.tmdb.org/t/p/w1280/backdrop.jpg#variant",
            "https://image.tmdb.org/t/p/w1920_and_h800_multi_faces/backdrop.jpg",
            "https://image.tmdb.org/t/p/w1280/directory/backdrop.jpg",
            "https://image.tmdb.org/t/p/w1280/file%2Fbackdrop.jpg",
            "https://cdn.example/image.tmdb.org/t/p/w1280/backdrop.jpg",
            "https://image.tmdb.org.example/t/p/w500/backdrop.jpg",
            "https://image.tmdb.org@custom.example/t/p/w500/backdrop.jpg",
            "https://images.metahub.space/background/medium/tt27995113/img?style=custom",
            "https://images.metahub.space/poster/medium/tt27995113/img",
            "https://cdn.artstation.com/p/assets/images/medium/art.jpg",
        )
        paths.forEach { assertEquals(it, it, homeHeroArtworkSource(it, quality(3840))) }
    }

    private fun quality(width: Int) = HomeHeroArtworkQuality(width, width * 9 / 16, width)
}
