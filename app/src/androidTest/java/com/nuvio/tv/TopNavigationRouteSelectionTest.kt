package com.nuvio.tv

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@RunWith(AndroidJUnit4::class)
class TopNavigationRouteSelectionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun primaryFocusNavigatesWithoutOkAndDownEntersTheSelectedPage() {
        val navigated = mutableListOf<String>()
        render(navigated)
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.waitUntil(5_000) { navigated == listOf(Screen.LiveTv.route) }
        compose.onNodeWithTag("top_nav_live_tv").assertIsSelected().assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(listOf(Screen.LiveTv.route), navigated) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithTag("page_${Screen.LiveTv.route}").assertIsFocused()
    }

    @Test fun transitFocusDoesNotLoadAnIntermediatePageAndUtilitiesRemainExplicit() {
        val navigated = mutableListOf<String>()
        render(navigated)
        compose.onRoot().performKeyInput {
            pressKey(Key.DirectionRight)
            pressKey(Key.DirectionRight)
        }
        compose.waitUntil(5_000) { navigated == listOf(Screen.Sports.route) }
        compose.onNodeWithTag("top_nav_search").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(listOf(Screen.Sports.route), navigated) }
        compose.onNodeWithTag("top_nav_search").performClick()
        compose.runOnIdle { assertEquals(listOf(Screen.Sports.route, Screen.Search.route), navigated) }
    }

    @Test fun recreatedDockDoesNotTreatInitialHomeFocusAsNavigationAwayFromLiveTv() {
        val navigated = mutableListOf<String>()
        render(navigated, initialRoute = Screen.LiveTv.route)
        compose.mainClock.advanceTimeBy(600)
        compose.runOnIdle { assertEquals(emptyList<String>(), navigated) }
        compose.onNodeWithTag("top_nav_home").assertIsFocused().assertIsNotSelected()
        compose.onNodeWithTag("top_nav_live_tv").assertIsSelected()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.waitForIdle()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionLeft) }
        compose.waitUntil(5_000) { navigated == listOf(Screen.Home.route) }
    }

    @Test fun restoredHomeFocusDownEntersSportsWithoutSelectingHome() {
        val navigated = mutableListOf<String>()
        render(navigated, initialRoute = Screen.Sports.route)
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithTag("top_nav_home").assertIsFocused().assertIsNotSelected()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithTag("page_${Screen.Sports.route}").assertIsFocused()
        compose.runOnIdle { assertEquals(emptyList<String>(), navigated) }
    }

    @Test fun explicitOkStillSelectsHomeAfterProgrammaticFocusRestoration() {
        val navigated = mutableListOf<String>()
        render(navigated, initialRoute = Screen.Sports.route)
        compose.onNodeWithTag("top_nav_home").assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitUntil(5_000) { navigated == listOf(Screen.Home.route) }
        compose.onNodeWithTag("top_nav_home").assertIsSelected()
    }

    @Test fun leftFromProfileAutomaticallySelectsSportsWhileUtilitiesStayExplicit() =
        checkProfileEntry(LayoutDirection.Ltr, Key.DirectionLeft)

    @Test fun rightFromProfileAutomaticallySelectsSportsInRtlLayout() =
        checkProfileEntry(LayoutDirection.Rtl, Key.DirectionRight)

    private fun checkProfileEntry(layoutDirection: LayoutDirection, key: Key) {
        val navigated = mutableListOf<String>()
        render(navigated, initialRoute = Screen.Settings.route, layoutDirection = layoutDirection)
        compose.onNodeWithTag("top_nav_profile").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.mainClock.advanceTimeBy(600)
        compose.runOnIdle { assertEquals(emptyList<String>(), navigated) }
        compose.onNodeWithTag("top_nav_profile").performKeyInput { pressKey(key) }
        compose.waitUntil(5_000) { navigated == listOf(Screen.Sports.route) }
        compose.onNodeWithTag("top_nav_sports").assertIsFocused().assertIsSelected()
    }

    private fun render(navigated: MutableList<String>, initialRoute: String = Screen.Home.route,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr): Map<String, FocusRequester> {
        val requesters = listOf(Screen.Home.route, Screen.LiveTv.route, Screen.Sports.route,
            Screen.Search.route, Screen.Settings.route).associateWith { FocusRequester() }
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            var route by remember { mutableStateOf(initialRoute) }
            val content = remember { FocusRequester() }
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
              NuvioTheme {
                Column {
                    Box(Modifier.requiredWidth(960.dp)) {
                        TopNavigationDock(route, "Profile", requesters, content, {}, {},
                            { navigated += it; route = it })
                    }
                    NavigationTab("Page content", false, {}, Modifier.focusRequester(content), tag = "page_$route")
                }
              }
            }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); requesters.getValue(Screen.Home.route).requestFocus() }
        return requesters
    }
}
