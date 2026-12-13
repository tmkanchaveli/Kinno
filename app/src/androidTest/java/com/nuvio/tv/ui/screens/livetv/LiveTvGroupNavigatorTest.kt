@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.nuvio.tv.ui.screens.livetv

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the production navigator with synthetic groups; no channels or provider traffic. */
@RunWith(AndroidJUnit4::class)
class LiveTvGroupNavigatorTest {
    @get:Rule val compose = createComposeRule()

    @Test fun defaultTvRailKeepsProviderWordsWholeBesideFourDigitCounts() = checkEnglishRail(1f)

    @Test fun enlargedTvRailKeepsProviderWordsWholeBesideFourDigitCounts() = checkEnglishRail(2f)

    @Test fun scrollingAndRefreshingTheListingReleaseDetachedFocusTargets() {
        val requesters = mutableMapOf<String, FocusRequester>()
        var rowCount by mutableIntStateOf(128)
        compose.setContent {
            LazyColumn(Modifier.height(144.dp).testTag("listing")) {
                items(rowCount, key = { it }) { index ->
                    val id = "station-$index"
                    val requester = rememberLiveTvRowFocusRequester(id, requesters)
                    BasicText(id, Modifier.height(48.dp).focusRequester(requester))
                }
            }
        }
        val listing = compose.onNodeWithTag("listing")
        compose.runOnIdle { assertTrue("station-0" in requesters) }
        for (index in listOf(20, 40, 60, 80, 100)) {
            listing.performScrollToIndex(index)
            compose.runOnIdle {
                assertFalse("station-0" in requesters)
                assertTrue("station-$index" in requesters)
            }
        }
        compose.runOnIdle { rowCount = 0 }
        compose.runOnIdle { assertTrue("Removed stations still registered: ${requesters.keys}", requesters.isEmpty()) }
    }

    private fun checkEnglishRail(scale: Float) {
        val groups = listOf(LiveTvGroupCategory("all", "All channels", 1_342),
            LiveTvGroupCategory("favorites", "Favourites", 0), LiveTvGroupCategory("recent", "Recently watched", 13),
            LiveTvGroupCategory("group:Cartoons", "Cartoons", 11), LiveTvGroupCategory("group:Georgia", "Georgia", 12),
            LiveTvGroupCategory("group:Soccer", "Soccer", 39), LiveTvGroupCategory("group:Sport", "Sport", 9),
            LiveTvGroupCategory("group:UK Entertainment", "UK Entertainment", 28))
        compose.setContent { NuvioTheme {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, scale)) {
                LiveTvGroupNavigator(groups, "group:Cartoons", 0, {}, {},
                    Modifier.width(channelGroupRailWidth(960.dp, scale)).height(430.dp))
            }
        } }
        for ((index, group) in groups.withIndex()) {
            compose.onNodeWithTag("livetv_group_navigation").performScrollToIndex(index)
            val results = mutableListOf<TextLayoutResult>()
            compose.onNodeWithTag("livetv_group_label_${group.id}", useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            val layout = results.single()
            assertFalse("${group.label} should be completely readable", layout.hasVisualOverflow)
            if (!group.label.contains(' ')) assertEquals("Keep ${group.label} on one line", 1, layout.lineCount)
            if (layout.lineCount == 2) {
                val firstLine = group.label.substring(0, layout.getLineEnd(0, visibleEnd = true))
                assertEquals("Wrap ${group.label} at its word boundary", group.label.substringBefore(' '), firstLine.trim())
            }
        }
    }

    @Test fun explicitRestoreScrollsToAnOffscreenSelectionWithoutSelectingItAgain() {
        val state = fixture(selectedId = "group17")
        compose.onNodeWithTag("channels").assertIsFocused()
        compose.onNodeWithTag("livetv_group_group17").assertDoesNotExist()

        compose.runOnIdle { state.restoreRequest++ }
        awaitFocused("livetv_group_group17")
        compose.onNodeWithTag("livetv_group_group17").assertIsFocused().assertIsSelected()
        compose.runOnIdle { assertEquals(emptyList<String>(), state.selections) }
        compose.onNodeWithTag("livetv_group_group17").assertHeightIsAtLeast(48.dp)
        val icon = compose.onNodeWithTag("livetv_group_icon_group17", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val label = compose.onNodeWithTag("livetv_group_label_group17", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val count = compose.onNodeWithTag("livetv_group_count_group17", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals((icon.top.value + icon.bottom.value) / 2f, (label.top.value + label.bottom.value) / 2f, 0.5f)
        assertEquals((icon.top.value + icon.bottom.value) / 2f, (count.top.value + count.bottom.value) / 2f, 0.5f)
        assertTrue(icon.right < label.left)
        assertTrue(label.right < count.left)
        val countLayout = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag("livetv_group_count_group17", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(countLayout) }
        assertEquals(1, countLayout.single().lineCount)
        assertFalse(countLayout.single().hasVisualOverflow)
    }

    @Test fun remoteFocusSelectsImmediatelyWhileOkDoesNotRepeatAndRightEntersChannels() {
        val state = fixture(selectedId = "group2")
        compose.runOnIdle { state.restoreRequest++ }
        awaitFocused("livetv_group_group2")
        compose.onNodeWithTag("livetv_group_group2").assertIsFocused().assertIsSelected()

        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithTag("livetv_group_group1").assertIsFocused().assertIsSelected()
        compose.onNodeWithTag("livetv_group_group2").assertIsNotSelected()
        compose.runOnIdle { assertEquals(listOf("group1"), state.selections) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithTag("livetv_group_group2").assertIsFocused().assertIsSelected()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithTag("livetv_group_group3").assertIsFocused().assertIsSelected()
        compose.runOnIdle { assertEquals(listOf("group1", "group2", "group3"), state.selections) }

        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithTag("livetv_group_group3").assertIsSelected().assertIsFocused()
        compose.runOnIdle { assertEquals(listOf("group1", "group2", "group3"), state.selections) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithTag("channels").assertIsFocused()
        compose.runOnIdle {
            assertEquals(1, state.channelEntries)
            assertEquals(listOf("group1", "group2", "group3"), state.selections)
        }
    }

    @Test fun firstTouchSelectsAZeroCountGroupExactlyOnceAndKeepsItFocusable() {
        val state = fixture(selectedId = "group2")
        compose.onNodeWithTag("channels").assertIsFocused()
        compose.onNodeWithTag("livetv_group_group0")
            .assertIsNotFocused().assertIsEnabled().performTouchInput { click() }

        compose.onNodeWithTag("livetv_group_group0").assertIsSelected().assertIsFocused()
        compose.runOnIdle { assertEquals(listOf("group0"), state.selections) }
        compose.runOnIdle { state.keyboardMode() }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithTag("livetv_group_group0").assertIsFocused().assertIsSelected()
        compose.runOnIdle { assertEquals(0, state.channelEntries) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithTag("livetv_group_group1").assertIsFocused().assertIsSelected()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithTag("livetv_group_group0").assertIsFocused().assertIsSelected()
        compose.runOnIdle { assertEquals(listOf("group0", "group1", "group0"), state.selections) }
    }

    @Test fun leftEntersTheChannelPaneWhenTheGroupRailIsOnTheRight() {
        val state = fixture("group2", LayoutDirection.Rtl)
        compose.runOnIdle { state.restoreRequest++ }
        awaitFocused("livetv_group_group2")
        compose.onRoot().performKeyInput { pressKey(Key.DirectionLeft) }
        awaitFocused("channels")
        compose.runOnIdle {
            assertEquals(1, state.channelEntries)
            assertEquals(Key.DirectionRight, groupRailKey(LayoutDirection.Rtl))
            assertEquals(Key.DirectionLeft, groupRailKey(LayoutDirection.Ltr))
        }
    }

    private fun fixture(selectedId: String, direction: LayoutDirection = LayoutDirection.Ltr): FixtureState {
        val state = FixtureState(selectedId)
        val channelsFocus = FocusRequester()
        lateinit var inputMode: InputModeManager
        val categories = (0 until 25).map {
            LiveTvGroupCategory("group$it", "Synthetic group $it", if (it == 0) 0 else if (it == 17) 10000 else it + 1)
        }
        compose.setContent {
            inputMode = LocalInputModeManager.current
            NuvioTheme {
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    Column {
                    Button(onClick = {}, modifier = Modifier.testTag("channels").focusRequester(channelsFocus)) {
                        Text("Channels")
                    }
                    LiveTvGroupNavigator(
                        categories = categories,
                        selectedId = state.selectedId,
                        restoreFocusRequest = state.restoreRequest,
                        onSelect = { state.selections += it; state.selectedId = it },
                        onEnterChannels = { state.channelEntries++; channelsFocus.requestFocus() },
                        modifier = Modifier.width(180.dp).height(240.dp),
                    )
                    }
                }
            }
        }
        compose.runOnIdle {
            assertTrue("Fixture must establish keyboard mode", inputMode.requestInputMode(InputMode.Keyboard))
        }
        state.keyboardMode = { assertTrue("Keyboard mode after touch", inputMode.requestInputMode(InputMode.Keyboard)) }
        compose.runOnIdle {
            assertTrue("Initial channel control must accept focus", channelsFocus.requestFocus())
        }
        awaitFocused("channels")
        return state
    }

    private fun awaitFocused(tag: String) {
        // Restore intentionally scrolls the lazy list and waits one frame before
        // requesting focus. Wait for that public outcome, without relaxing it.
        compose.waitUntil(timeoutMillis = 3_000) {
            compose.onAllNodes(hasTestTag(tag) and isFocused()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(tag).assertIsFocused()
    }

    private class FixtureState(initialSelectedId: String) {
        var selectedId by mutableStateOf(initialSelectedId)
        var restoreRequest by mutableIntStateOf(0)
        val selections = mutableListOf<String>()
        var channelEntries = 0
        lateinit var keyboardMode: () -> Unit
    }
}
