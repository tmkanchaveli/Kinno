@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
package com.nuvio.tv.ui.screens.livetv

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.R
import com.nuvio.tv.core.livetv.LiveTvChannel
import com.nuvio.tv.core.livetv.LiveTvProgram
import com.nuvio.tv.core.livetv.LiveTvNowNext
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LiveTvReferenceLayoutTest {
    @get:Rule val compose = createComposeRule()
    @Test fun toolbarLabelsFitAtNormalText() = toolbar(1f, LayoutDirection.Ltr)
    @Test fun toolbarWrapsWithoutClippingAtMaximumTextAndRtl() = toolbar(2f, LayoutDirection.Rtl)
    private fun toolbar(scale: Float, direction: LayoutDirection) {
        compose.setContent { NuvioTheme {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, scale), LocalLayoutDirection provides direction) {
                LiveTvReferenceToolbar("All channels", 181, false, true, {}, {}, {}, {}, Modifier.width(732.dp), onGuide = {})
            }
        } }
        if (scale == 1f) {
            val height = compose.onNodeWithTag("livetv_reference_toolbar").getUnclippedBoundsInRoot().height
            assertTrue("The category title and compact action row fit in 90 dp: $height", height <= 90.dp)
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        listOf(R.string.livetv_search, R.string.kinno_livetv_options, R.string.livetv_guide).forEach { id ->
            val label = context.getString(id)
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(label, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertTrue("Complete $label at $scale", layouts.isNotEmpty() && layouts.none { it.hasVisualOverflow })
            compose.onNodeWithText(label).assertHasClickAction().assertHeightIsAtLeast(48.dp)
        }
    }

    @Test fun sixWideRowsShareHeadingsAndUseOneClockForProgress() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val programme = LiveTvProgram("On air", 0L, 100_000L)
        val next = LiveTvProgram("Up next", 100_000L, 200_000L)
        var listingNext by mutableStateOf(false)
        var sample by mutableLongStateOf(25_000L)
        compose.setContent { NuvioTheme {
            Column(Modifier.width(690.dp)) {
                ChannelListingHeadings(listingNext)
                repeat(6) { index ->
                    ChannelRow(LiveTvChannel("ch$index", "Channel $index", "https://example.invalid/test"),
                        if (listingNext) LiveTvNowNext(next, null) else LiveTvNowNext(programme, next),
                        false, sample, Modifier.testTag("channel-$index"), {}, listingNext)
                }
            }
        } }
        compose.onAllNodesWithText(context.getString(R.string.livetv_now), useUnmergedTree = true).assertCountEquals(1)
        val first = compose.onNodeWithTag("channel-0").getUnclippedBoundsInRoot()
        val last = compose.onNodeWithTag("channel-5").getUnclippedBoundsInRoot()
        assertTrue("Six channels occupy at most 330 dp at the default text size", last.bottom - first.top <= 330.dp)
        compose.onNodeWithTag("channel-5").assertIsDisplayed()
        fun checkProgress(expected: Float) {
            val nodes = compose.onAllNodesWithTag("livetv_listing_progress", useUnmergedTree = true).fetchSemanticsNodes()
            assertEquals(6, nodes.size)
            nodes.forEach { node -> assertEquals(expected, node.config[androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo].current, .001f) }
        }
        checkProgress(.25f)
        compose.runOnIdle { sample = 75_000L }
        checkProgress(.75f)
        compose.runOnIdle { listingNext = true }
        compose.onAllNodesWithText(context.getString(R.string.kinno_livetv_later), useUnmergedTree = true).assertCountEquals(1)
        compose.onAllNodesWithTag("livetv_listing_progress", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test fun largeTextRtlRowKeepsItsOwnLabelsAndEmptyScheduleHasOneMessage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var schedule by mutableStateOf(LiveTvNowNext(LiveTvProgram("Programme A", 0L, 100_000L), LiveTvProgram("Programme B", 100_000L, 200_000L)))
        compose.setContent { NuvioTheme {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, 1.6f), LocalLayoutDirection provides LayoutDirection.Rtl) {
                ChannelRow(LiveTvChannel("sample", "Long channel name", "https://example.invalid/sample"),
                    schedule, false, 50_000L, Modifier.width(380.dp), {}, inlineLabels = true)
            }
        } }
        val now = compose.onNodeWithText(context.getString(R.string.livetv_now), useUnmergedTree = true).getUnclippedBoundsInRoot()
        val next = compose.onNodeWithText(context.getString(R.string.livetv_next), useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("Upcoming programming follows the current programme vertically", next.top >= now.bottom)
        compose.onNodeWithText("Programme A").assertHasClickAction()
        compose.runOnIdle { schedule = LiveTvNowNext(null, null) }
        compose.onAllNodesWithText(context.getString(R.string.livetv_no_programme), useUnmergedTree = true).assertCountEquals(1)
        compose.onNodeWithText(context.getString(R.string.livetv_no_upcoming)).assertDoesNotExist()
    }
    @Test fun optionsOpenAndCloseWithoutMovingTheChannelListAndKeepSourceToolsAvailable() {
        var open by mutableStateOf(false)
        var refresh = 0
        var sources = 0
        compose.setContent { NuvioTheme {
            Column(Modifier.width(732.dp)) {
                LiveTvReferenceToolbar("Cartoons", 11, false, true, {}, {}, {}, { open = true })
                androidx.tv.material3.Text("Channel row")
            }
            if (open) LiveTvOptionsDialog(true, { refresh++ }, { sources++ }, { open = false }) {}
        } }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val initialTop = compose.onNodeWithText("Channel row").getUnclippedBoundsInRoot().top
        compose.onNodeWithTag("livetv_options").performClick()
        compose.onNodeWithTag("livetv_options_dialog").assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.livetv_refresh)).performClick()
        compose.onNodeWithText(context.getString(R.string.livetv_sources)).performClick()
        compose.onNodeWithText(context.getString(R.string.livetv_back)).performClick()
        compose.onNodeWithTag("livetv_options_dialog").assertDoesNotExist()
        assertEquals(initialTop, compose.onNodeWithText("Channel row").getUnclippedBoundsInRoot().top)
        compose.runOnIdle { assertEquals(1, refresh); assertEquals(1, sources) }
    }

    @Test fun programmeDetailsShowLatestSelectionAndCloseWithoutPlayback() {
        val first = LiveTvChannel("first", "First channel", "https://example.invalid/first")
        val second = LiveTvChannel("second", "Second channel", "https://example.invalid/second")
        val selected = mutableStateOf<LiveTvChannel?>(first)
        var plays = 0
        val programs = mapOf(first.id to listOf(LiveTvProgram("First programme", 0L, 100000L, "First description")),
            second.id to listOf(LiveTvProgram("Second programme", 0L, 100000L, "Second description")))
        compose.setContent { NuvioTheme {
            SelectedProgrammePreview(selected, programs, emptySet(), false, 20000L, Modifier.width(700.dp), {}, { plays++ }, {}, {})
        } }
        compose.runOnIdle { selected.value = second }
        compose.onNodeWithTag("livetv_programme_details").performClick()
        compose.onNodeWithTag("livetv_programme_dialog").assertIsDisplayed()
        compose.onNodeWithText("Second description").assertIsDisplayed()
        compose.onNodeWithText("First description").assertDoesNotExist()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        compose.onNodeWithText(context.getString(R.string.livetv_back)).performClick()
        compose.onNodeWithTag("livetv_programme_dialog").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, plays) }
    }
    @Test fun nowNextAndAllDayUseRealCallbacksOnlyOnActivation() {
        var next by mutableStateOf(false)
        var guide = 0
        compose.setContent { NuvioTheme { Box(Modifier.width(732.dp)) {
            LiveTvReferenceToolbar("Cartoons", 11, next, true, { next = it }, { guide++ }, {}, {})
        } } }
        compose.onNodeWithTag("livetv_listing_next").performClick()
        compose.runOnIdle { assertTrue(next); assertEquals(0, guide) }
        compose.onNodeWithTag("livetv_listing_all_day").performClick()
        compose.runOnIdle { assertEquals(1, guide) }
        compose.onNodeWithTag("livetv_listing_now").performClick()
        compose.runOnIdle { assertFalse(next) }
    }
}
