package com.nuvio.tv.ui.screens.detail

import android.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.ui.theme.NuvioTheme
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Reproduces the opaque-panel gap and unequal title baselines with real episode cards. */
@RunWith(AndroidJUnit4::class)
class KinnoEpisodePanelTest {
    @get:Rule val compose = createComposeRule()

    @Test fun unequalDescriptionsKeepOpaqueAlignedPanels() = panels(1f)
    @Test fun largerTextKeepsRatingsInsideCompactPanels() = panels(1.3f)
    @Test fun maximumTextKeepsRatingsInsideOpaqueAlignedPanels() = panels(2f)

    private fun panels(fontScale: Float) {
        val up = FocusRequester()
        val longTitle = "The Investigation Continues Across the Entire City"
        var viewportWidthDp = 0
        compose.setContent { NuvioTheme {
            viewportWidthDp = LocalConfiguration.current.screenWidthDp
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Magenta)) {
                    EpisodesRow(episodes = listOf(
                        Video(id = "test:1:1", title = longTitle, released = "2020-01-01T00:00:00Z",
                            thumbnail = null, overview = "A long overview tests the two-line episode preview alongside ratings, runtime and date.",
                            season = 1, episode = 1, runtime = 52),
                        Video(id = "test:1:2", title = "Second", released = "2020-01-08T00:00:00Z",
                            thumbnail = null, overview = null, season = 1, episode = 2, runtime = 50)),
                        episodeRatings = mapOf((1 to 1) to 7.5, (1 to 2) to 8.2),
                        onEpisodeClick = {}, onToggleEpisodeWatched = {}, upFocusRequester = up)
                }
            }
        } }
        compose.waitForIdle()
        val first = compose.onNodeWithTag("episode_card_1_1")
        val second = compose.onNodeWithTag("episode_card_1_2")
        val firstBounds = first.getUnclippedBoundsInRoot()
        val secondBounds = second.getUnclippedBoundsInRoot()
        if (fontScale == 1f) {
            val originalWidth = when {
                viewportWidthDp >= 1300 -> 400f
                viewportWidthDp >= 1000 -> 360f
                viewportWidthDp >= 760 -> 320f
                else -> 280f
            }
            assertEquals("Episode cards are thirty percent narrower", originalWidth * .7f,
                firstBounds.right.value - firstBounds.left.value, .6f)
            val originalHeight = originalWidth * 9f / 16f + 168f
            assertTrue("Compact cards reclaim roughly thirty percent of their height",
                firstBounds.bottom.value - firstBounds.top.value <= originalHeight * .76f)
        }
        val badge = compose.onNodeWithTag("episode_badge_1_1", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue("Episode badge belongs on the artwork", badge.bottom <=
            firstBounds.top + (firstBounds.right - firstBounds.left) * 9f / 16f)
        val runtime = compose.onNodeWithTag("episode_runtime_1_1", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue("Runtime stays inside the card", runtime.right <= firstBounds.right && runtime.bottom <= firstBounds.bottom)
        val longTitleNode = compose.onNodeWithText(longTitle, useUnmergedTree = true)
        val titleLayouts = mutableListOf<TextLayoutResult>()
        longTitleNode.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(titleLayouts)) }
        assertEquals("A long episode title uses both lines", 2, titleLayouts.single().lineCount)
        val firstTitle = longTitleNode.getUnclippedBoundsInRoot()
        val secondTitle = compose.onNodeWithText("Second", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals("Descriptions must not move the panel's title", firstTitle.top.value, secondTitle.top.value, 0.6f)
        for ((card, bounds, rating) in listOf(Triple(first, firstBounds, "7.5"), Triple(second, secondBounds, "8.2"))) {
            val image = card.captureToImage().asAndroidBitmap()
            val artworkBottom = image.width * 9 / 16
            assertTrue(artworkBottom + 4 < image.height)
            assertEquals("The petrol caption begins immediately beneath the artwork", Color.rgb(23, 43, 50),
                image.getPixel(image.width / 2, artworkBottom + 3))
            val ratingBounds = compose.onNodeWithText(rating, useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertTrue("IMDb must remain inside the card", ratingBounds.top >= bounds.top && ratingBounds.bottom <= bounds.bottom)
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(rating, useUnmergedTree = true).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
            assertTrue("IMDb text must retain visible, unclipped glyphs",
                layouts.isNotEmpty() && layouts.none { it.hasVisualOverflow })
        }
        val proof = first.captureToImage().asAndroidBitmap()
        val folder = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "kinno-episode-panel-proof").apply { mkdirs() }
        File(folder, "font-$fontScale.png").outputStream().use { proof.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
}
