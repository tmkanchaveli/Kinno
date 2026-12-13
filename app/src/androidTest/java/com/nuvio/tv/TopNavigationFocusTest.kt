package com.nuvio.tv

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.navigation.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@RunWith(AndroidJUnit4::class)
class TopNavigationFocusTest {
    @get:Rule val compose = createComposeRule()

    @Test fun profileMenuFocusesSavedAndKeepsProfilesReachableWithTheRemote() {
        var savedClicks = 0
        var profileClicks = 0
        compose.setContent {
            NuvioTheme { ProfileActionsDialog("Guest", {}, { savedClicks++ }, { profileClicks++ }) }
        }
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val saved = compose.onNodeWithText(context.getString(R.string.library_title))
        saved.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        saved.performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText(context.getString(R.string.settings_profiles))
            .assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(1, savedClicks)
            assertEquals(1, profileClicks)
        }
    }

    @Test fun dockCentresPrimaryTabsAtTvWidthAndLargeFontWithoutCrowdingUtilities() {
        renderDock(960.dp, 1.3f)
        assertCentredDockAndSeparatedActions()
    }

    @Test fun compactDockKeepsEveryActionAtFortyEightDpAndCentresPrimaryIcons() {
        renderDock(640.dp, 1.3f)
        assertCentredDockAndSeparatedActions()
        listOf("top_nav_home", "top_nav_live_tv", "top_nav_sports").forEach { tag ->
            compose.onNodeWithTag(tag).assertWidthIsEqualTo(48.dp)
        }
    }

    @Test fun narrowDockScrollsToEveryUtilityAndBackToPrimaryWithoutShrinkingTargets() {
        renderDock(440.dp, 1.3f)
        compose.onNodeWithTag("top_nav_settings").performScrollTo().assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        compose.onNodeWithTag("top_nav_home").performScrollTo().assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
    }

    private fun renderDock(width: Dp, fontScale: Float) {
        compose.setContent {
            val nativeDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(nativeDensity.density, fontScale)) {
                NuvioTheme {
                    Box(Modifier.requiredWidth(width)) {
                        val requesters = remember {
                            listOf(Screen.Home.route, Screen.LiveTv.route, Screen.Sports.route,
                                Screen.Search.route, Screen.Settings.route).associateWith { FocusRequester() }
                        }
                        TopNavigationDock(Screen.Home.route, "Profile", requesters,
                            remember { FocusRequester() }, {}, {}, {})
                    }
                }
            }
        }
    }

    private fun assertCentredDockAndSeparatedActions() {
        val dock = compose.onNodeWithTag("top_nav_dock").fetchSemanticsNode().boundsInRoot
        val primary = compose.onNodeWithTag("top_nav_primary").fetchSemanticsNode().boundsInRoot
        val brand = compose.onNodeWithTag("top_nav_brand").fetchSemanticsNode().boundsInRoot
        val utilities = compose.onNodeWithTag("top_nav_utilities").fetchSemanticsNode().boundsInRoot
        assertEquals(dock.center.x, primary.center.x, 1f)
        assertTrue("Logo must float outside the primary glass capsule", brand.right < primary.left)
        assertTrue("Primary and utility glass capsules must remain separate", primary.right < utilities.left)
        assertTrue("Glass must not enclose the full header", primary.width + utilities.width < dock.width)
        val tags = listOf("top_nav_home", "top_nav_live_tv", "top_nav_sports",
            "top_nav_profile", "top_nav_search", "top_nav_settings")
        val bounds = tags.map { tag ->
            compose.onNodeWithTag(tag).assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
                .fetchSemanticsNode().boundsInRoot
        }
        bounds.zipWithNext().forEachIndexed { index, (left, right) ->
            assertTrue("Header actions must not overlap: ${tags[index]}=$left; ${tags[index + 1]}=$right; " +
                "dock=$dock primary=$primary utilities=$utilities all=${tags.zip(bounds)}", left.right <= right.left)
        }
        assertTrue(bounds.first().left >= dock.left)
        assertTrue(bounds.last().right <= dock.right)
        assertTrue("Primary focus targets need clearance within glass", bounds.first().top > primary.top)
        assertTrue("Utility focus targets need clearance within glass", bounds.last().bottom < utilities.bottom)
    }

    @Test fun upFromOffCentreContentReturnsToActiveTabWithoutNavigating() {
        val content = FocusRequester()
        val current = mutableStateOf(Screen.Sports.route)
        val activations = mutableListOf<String>()
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            NuvioTheme {
                val tabs = remember {
                    listOf(Screen.Home.route, Screen.LiveTv.route, Screen.Sports.route,
                        Screen.Search.route, Screen.Settings.route).associateWith { FocusRequester() }
                }
                Column {
                    TopNavigationDock(current.value, "Profile", tabs, content, {}, {}, { activations.add(it) })
                    NavigationTab("Content", false, {}, Modifier.focusRequester(content), tag = "content")
                }
            }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        for ((route, tag) in listOf(Screen.Sports.route to "top_nav_sports",
            Screen.LiveTv.route to "top_nav_live_tv", Screen.Home.route to "top_nav_home")) {
            compose.runOnIdle { current.value = route }
            compose.onNodeWithTag("content").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
            compose.onNodeWithTag(tag).assertIsFocused()
            compose.mainClock.advanceTimeBy(200)
            compose.runOnIdle { assertTrue(activations.isEmpty()) }
        }
    }

    @Test fun downEntersPageContentDirectlyWithoutRetiredCategoryStop() {
        val contentRequester = FocusRequester()
        var fallbacks = 0
        lateinit var inputModeManager: InputModeManager
        compose.setContent {
            inputModeManager = LocalInputModeManager.current
            NuvioTheme {
                Column {
                    Row(Modifier.topNavigationContentEntry(contentRequester) { fallbacks++ }) {
                        NavigationTab("Home", true, {}, tag = "home_nav")
                    }
                    NavigationTab("First content", false, {},
                        modifier = Modifier.focusRequester(contentRequester), tag = "home_content")
                }
            }
        }
        compose.runOnIdle { inputModeManager.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithTag("home_nav").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithTag("home_content").assertIsFocused()
        compose.runOnIdle { assertEquals(0, fallbacks) }
    }

    @Test fun utilityTabFocusDoesNotClickAndSelectionSurvivesFocusMovement() {
        var activations = 0
        lateinit var inputModeManager: InputModeManager
        compose.setContent {
            inputModeManager = LocalInputModeManager.current
            var selected by remember { mutableStateOf(0) }
            NuvioTheme {
                Row {
                    listOf("Profile", "Search", "Settings").forEachIndexed { index, title ->
                        NavigationTab(title, selected == index, { selected = index; activations++ },
                            tag = "tab_$index")
                    }
                }
            }
        }
        compose.runOnIdle { inputModeManager.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithTag("tab_0").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.onNodeWithTag("tab_0").assertIsFocused()
        compose.onNodeWithTag("tab_0").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithTag("tab_1").assertIsFocused().assertIsNotSelected()
        compose.onNodeWithTag("tab_0").assertIsSelected()
        compose.runOnIdle { assertEquals(0, activations) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithTag("tab_1").assertIsSelected()
        compose.runOnIdle { assertEquals(1, activations) }
    }

    @Test fun pointerActivatesOnceAndCanRetainChromeFocus() {
        var activations = 0
        lateinit var inputModeManager: InputModeManager
        val requester = FocusRequester()
        compose.setContent {
            inputModeManager = LocalInputModeManager.current
            NuvioTheme {
                NavigationTab("Settings", false, { activations++; requester.requestFocus() },
                    modifier = Modifier.focusRequester(requester), tag = "settings")
            }
        }
        compose.runOnIdle { inputModeManager.requestInputMode(InputMode.Touch) }
        compose.onNodeWithTag("settings").performTouchInput { click() }
        compose.onNodeWithTag("settings").assertIsFocused()
        compose.onNodeWithTag("settings").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        compose.runOnIdle { assertEquals(1, activations) }
    }
}
