@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
package com.nuvio.tv.ui.screens.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import com.nuvio.tv.domain.model.*
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DetailSectionNavigationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun focusedTabShowsArtworkBehindItsShortActiveMark() {
        val requesters = DetailSection.entries.associateWith { FocusRequester() }
        var markInsetPx = 0
        compose.setContent { NuvioTheme {
            markInsetPx = with(LocalDensity.current) { 3.dp.roundToPx() }
            LocalInputModeManager.current.requestInputMode(InputMode.Keyboard)
            Box(Modifier.fillMaxWidth().background(Color.Magenta)) {
                DetailSectionTabs(listOf(DetailSection.EPISODES), DetailSection.EPISODES, requesters, {})
            }
        } }
        compose.runOnIdle { requesters.getValue(DetailSection.EPISODES).requestFocus() }
        val node = compose.onNodeWithTag("detail_tab_episodes").assertIsFocused()
        val pixels = node.captureToImage().toPixelMap()
        assertEquals(Color.Magenta, pixels[pixels.width / 2, pixels.height / 8])
        val markY = pixels.height - markInsetPx
        assertEquals(Color(0xFFFFAD52), pixels[pixels.width / 2, markY])
        assertEquals(Color.Magenta, pixels[pixels.width / 4, markY])
    }

    @Test fun traversingTabsSelectsRealContentWithoutCenterAndDownEntersIt() {
        val requesters = DetailSection.entries.associateWith { FocusRequester() }
        val contentFocus = FocusRequester()
        var selected by mutableStateOf(DetailSection.EPISODES)
        var activations = 0
        compose.setContent { NuvioTheme {
            LocalInputModeManager.current.requestInputMode(InputMode.Keyboard)
            Column {
                DetailSectionTabs(DetailSection.entries, selected, requesters,
                    onSelected = { selected = it; activations++ }, downFocusRequester = contentFocus)
                Button(onClick = {}, modifier = Modifier.focusRequester(contentFocus).testTag("content")) {
                    Text("Content ${selected.name}")
                }
            }
        } }
        compose.runOnIdle { requesters.getValue(DetailSection.TRAILER).requestFocus() }
        compose.onNodeWithTag("detail_tab_trailer").assertIsFocused().assertIsSelected()
        compose.onNodeWithText("Content TRAILER").assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, activations) }
        compose.onNodeWithTag("detail_tab_trailer").performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionRight) }
        compose.onNodeWithTag("detail_tab_starring").assertIsFocused().assertIsSelected()
        compose.onNodeWithText("Content STARRING").assertIsDisplayed()
        compose.runOnIdle { assertEquals(2, activations) }
        compose.onNodeWithTag("detail_tab_starring").performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }
        compose.onNodeWithTag("content").assertIsFocused()
    }

    @Test fun pendingChildReturnIgnoresFallbackFocusButAllowsDeliberateTraversal() {
        val requesters = DetailSection.entries.associateWith { FocusRequester() }
        var selected by mutableStateOf(DetailSection.STARRING)
        var pending by mutableStateOf(true)
        var activations = 0
        compose.setContent { NuvioTheme {
            LocalInputModeManager.current.requestInputMode(InputMode.Keyboard)
            Column {
                DetailSectionTabs(listOf(DetailSection.EPISODES, DetailSection.STARRING, DetailSection.TRAILER),
                    selected, requesters, { selected = it; pending = false; activations++ },
                    autoSelectOnFocus = !pending)
                Text("Content ${selected.name}")
            }
        } }
        compose.runOnIdle { requesters.getValue(DetailSection.EPISODES).requestFocus() }
        compose.onNodeWithTag("detail_tab_episodes").assertIsFocused().assertIsNotSelected()
        compose.onNodeWithText("Content STARRING").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, activations) }
        compose.onNodeWithTag("detail_tab_episodes").performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionRight) }
        compose.onNodeWithTag("detail_tab_starring").assertIsFocused().assertIsSelected()
        compose.onNodeWithTag("detail_tab_starring").performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionRight) }
        compose.onNodeWithTag("detail_tab_trailer").assertIsFocused().assertIsSelected()
        compose.onNodeWithText("Content TRAILER").assertIsDisplayed()
        compose.runOnIdle { assertFalse(pending); assertEquals(1, activations) }
    }

    @Test fun sectionControlsFitAtNormalText() = geometry(1f, LayoutDirection.Ltr)
    @Test fun sectionControlsWrapAtLargeText() = geometry(1.3f, LayoutDirection.Ltr)
    @Test fun sectionControlsWrapAtMaximumTextAndRtl() = geometry(2f, LayoutDirection.Rtl)

    private fun geometry(scale: Float, direction: LayoutDirection) {
        val requesters = DetailSection.entries.associateWith { FocusRequester() }
        compose.setContent { NuvioTheme {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, scale), LocalLayoutDirection provides direction) {
                Box(Modifier.width(640.dp).testTag("viewport")) {
                    DetailSectionTabs(DetailSection.entries, DetailSection.EPISODES, requesters, {})
                }
            }
        } }
        val viewport = compose.onNodeWithTag("viewport").getUnclippedBoundsInRoot()
        DetailSection.entries.filterNot { it == DetailSection.DETAILS || it == DetailSection.RATINGS }.forEach { section ->
            val node = compose.onNodeWithTag("detail_tab_${section.name.lowercase(java.util.Locale.ROOT)}")
            node.assertIsDisplayed()
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue("48dp minimum target for $section", bounds.bottom - bounds.top >= 48.dp)
            assertTrue("Complete control stays inside viewport for $section", bounds.left >= viewport.left && bounds.right <= viewport.right)
        }
    }

    @Test fun legacyDetailsAndRatingsCannotCreateRedundantTabs() {
        val requesters = DetailSection.entries.associateWith { FocusRequester() }
        compose.setContent { NuvioTheme {
            DetailSectionTabs(DetailSection.entries, DetailSection.DETAILS, requesters, {})
        } }
        compose.onAllNodesWithText("Details").assertCountEquals(0)
        compose.onNodeWithTag("detail_tab_episodes").assertIsDisplayed()
        compose.onNodeWithTag("detail_tab_ratings").assertDoesNotExist()
        compose.onNodeWithTag("detail_tab_starring").assertIsDisplayed()
        compose.onNodeWithTag("detail_tab_trailer").assertIsDisplayed()
    }

    @Test fun movieOverallRatingRemainsImdbAndIsNotAnEpisodeFixture() {
        compose.setContent { NuvioTheme {
            DetailOverallRatingsPanel(7.9f, null, emptyList(), FocusRequester(), FocusRequester())
        } }
        compose.onNodeWithText("7.9").assertIsDisplayed()
        compose.onAllNodesWithText("Episode").assertCountEquals(0)
        compose.onAllNodesWithText("TMDB").assertCountEquals(0)
    }

}
