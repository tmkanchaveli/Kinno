package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises real card/text measurement with synthetic metadata and no image or TMDB requests. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class HomeNetworkRailShortViewportTest {
    @get:Rule val compose = createComposeRule()

    @Test fun shortViewportContainsCompletePosterTitleAndYear() {
        showRail(245.dp)

        val viewport = compose.onNodeWithTag(VIEWPORT).getUnclippedBoundsInRoot()
        assertEquals(245f, (viewport.bottom - viewport.top).value, 0.1f)
        val body = compose.onNodeWithTag("network_poster_area").getUnclippedBoundsInRoot()
        assertContained("poster area", body, viewport)
        assertTrue("Short viewport must reduce the poster body", (body.bottom - body.top) < 221.dp)

        val poster = compose.onNodeWithContentDescription(TITLE, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue("Poster remains visible", (poster.bottom - poster.top) > 0.dp)
        assertTrue("Poster must shrink below its normal height", (poster.bottom - poster.top) < 171.dp)
        assertEquals("Poster aspect ratio is preserved", 114f / 171f,
            (poster.right - poster.left).value / (poster.bottom - poster.top).value, 0.02f)
        assertContained("poster artwork", poster, body)
        assertCompleteLabel(TITLE, body, viewport)
        assertCompleteLabel(YEAR, body, viewport)
    }

    @Test fun roomyViewportPreservesOriginalPosterAndBodySize() {
        showRail(360.dp)

        compose.onNodeWithTag("network_poster_area").assertHeightIsEqualTo(221.dp)
        compose.onNodeWithContentDescription(TITLE, useUnmergedTree = true)
            .assertHeightIsEqualTo(171.dp)
            .assertWidthIsEqualTo(114.dp)
        val viewport = compose.onNodeWithTag(VIEWPORT).getUnclippedBoundsInRoot()
        val body = compose.onNodeWithTag("network_poster_area").getUnclippedBoundsInRoot()
        assertContained("poster area", body, viewport)
        assertCompleteLabel(TITLE, body, viewport)
        assertCompleteLabel(YEAR, body, viewport)
    }

    @Test fun standardViewportFitsLabelsBelowFullSizeInteractionTargets() {
        showRail(320.dp)
        val viewport = compose.onNodeWithTag(VIEWPORT).getUnclippedBoundsInRoot()
        val body = compose.onNodeWithTag("network_poster_area").getUnclippedBoundsInRoot()
        val tab = compose.onNodeWithTag("network_tab_213").getUnclippedBoundsInRoot()
        assertEquals("The remote target keeps its full height around the inset plate", 48.dp, tab.bottom - tab.top)
        // This fixture explicitly uses Density(1f): touch bounds are raw pixels.
        val touch = compose.onNodeWithTag("network_tab_213").fetchSemanticsNode().touchBoundsInRoot
        assertTrue("Slim body retains a 48dp interaction target", touch.height >= 48f)
        assertContained("poster area", body, viewport)
        assertCompleteLabel(TITLE, body, viewport)
        assertCompleteLabel(YEAR, body, viewport)
    }

    @Test fun increasedFontScaleKeepsCompleteLabelsInsideShortNativeBody() {
        showRail(320.dp, fontScale = 1.3f)
        val viewport = compose.onNodeWithTag(VIEWPORT).getUnclippedBoundsInRoot()
        val body = compose.onNodeWithTag("network_poster_area").getUnclippedBoundsInRoot()
        assertContained("poster area", body, viewport)
        assertCompleteLabel(TITLE, body, viewport)
        assertCompleteLabel(YEAR, body, viewport)
    }

    private fun showRail(availableHeight: Dp, fontScale: Float = 1f) {
        val state = HomeNetworkRailState(
            phase = HomeNetworkPhase.READY,
            items = listOf(MetaPreview(
                id = "tmdb:123", type = ContentType.SERIES, name = TITLE,
                poster = null, posterShape = PosterShape.POSTER,
                background = null, logo = null, description = "Synthetic fixture",
                releaseInfo = YEAR, imdbRating = null, genres = emptyList(),
            )),
        )
        compose.setContent {
            // A fixed logical viewport makes the regression independent of emulator density.
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                NuvioTheme {
                    val rowFocus = remember { FocusRequester() }
                    val binding = HomeNetworkRailBinding(
                        state, {}, {}, {}, { HomeNetworkPosition() }, { _, _ -> }, {}, {},
                    )
                    val row = addHomeNetworkRow(ModernHomePresentationState(), state,
                        "Weekly trending by network", false, false).rows.list.single()
                    Box(Modifier.requiredSize(998.dp, availableHeight)
                        .clipToBounds().testTag(VIEWPORT)) {
                        HomeNetworkRail(
                            binding, row, rowFocus, isActiveRow = { true }, pendingFocus = { false },
                            onPendingFocusCleared = {}, onHeaderFocus = {}, onItemFocus = { _, _ -> },
                            onNavigateToDetail = { _, _, _ -> }, cardWidth = 114.dp, cardHeight = 171.dp,
                            cornerRadius = 12.dp, landscape = false, showLabels = true,
                            showImdbRatings = false, availableHeight = availableHeight,
                        )
                    }
                }
            }
        }
    }

    private fun assertCompleteLabel(text: String, body: DpRect, viewport: DpRect) {
        val label = compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
        assertContained("$text label", label.getUnclippedBoundsInRoot(), body)
        assertContained("$text label", label.getUnclippedBoundsInRoot(), viewport)
        val layouts = mutableListOf<TextLayoutResult>()
        label.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { getLayout ->
            assertTrue("Text layout is available", getLayout(layouts))
        }
        val layout = layouts.single()
        assertEquals("Each metadata label has one complete line", 1, layout.lineCount)
        // assertIsDisplayed accepts partial visibility. Compare the actual clipped
        // semantics bounds with the full line height to catch a clipped year baseline.
        val visibleHeight = label.fetchSemanticsNode().boundsInRoot.height
        val completeLineHeight = layout.getLineBottom(0) - layout.getLineTop(0)
        assertTrue("$text line must be fully visible: $visibleHeight < $completeLineHeight",
            visibleHeight + 1f >= completeLineHeight)
    }

    private fun assertContained(name: String, bounds: DpRect, container: DpRect) {
        assertTrue("$name starts above its container", bounds.top.value >= container.top.value - 1f)
        assertTrue("$name extends below its container", bounds.bottom.value <= container.bottom.value + 1f)
    }

    private companion object {
        const val VIEWPORT = "network_short_viewport"
        const val TITLE = "Fixture"
        const val YEAR = "2026"
    }
}
