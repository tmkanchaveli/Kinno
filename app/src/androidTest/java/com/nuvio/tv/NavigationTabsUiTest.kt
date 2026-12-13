package com.nuvio.tv

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.focusable
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.data.local.NavigationTabs
import com.nuvio.tv.data.local.ProfileNavigationTabs
import com.nuvio.tv.data.local.ProfileStorageOwner
import com.nuvio.tv.ui.navigation.LocalNavigationTabs
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.navigation.leaveHiddenPrimaryDestination
import com.nuvio.tv.ui.screens.settings.LayoutHomeLayoutSection
import com.nuvio.tv.ui.screens.settings.LayoutSettingsEvent
import com.nuvio.tv.ui.screens.settings.LayoutSettingsUiState
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NavigationTabsUiTest {
    @get:Rule val compose = createComposeRule()
    private val tabs = mutableStateOf(NavigationTabs())
    private val owner = ProfileStorageOwner(2, 0, 0)
    private lateinit var nav: NavHostController

    @Test fun settingsHideAndRestoreEachTabWithoutMovingTheOther() {
        render()
        val live = compose.onNodeWithText("Show Live TV tab")
        val sports = compose.onNodeWithText("Show Sports tab")
        live.performClick()
        compose.onNodeWithTag("top_nav_live_tv").assertDoesNotExist()
        compose.onNodeWithTag("top_nav_sports").assertExists()
        compose.onNodeWithTag("top_nav_home").performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        compose.onNodeWithTag("top_nav_home").performKeyInput { pressKey(Key.DirectionRight) }
        waitForRoute(Screen.Sports.route)
        sports.performClick()
        waitForRoute(Screen.Home.route)
        compose.onNodeWithTag("top_nav_home").assertDoesNotExist()
        compose.onNodeWithTag("top_nav_primary").assertDoesNotExist()
        compose.onNodeWithTag("top_nav_sports").assertDoesNotExist()
        compose.onNodeWithTag("top_nav_profile").assertIsFocused()
        compose.onNodeWithTag("top_nav_search").assertIsDisplayed()
        compose.onNodeWithTag("top_nav_settings").assertIsDisplayed()
        compose.onNodeWithTag("top_nav_profile").performKeyInput { pressKey(Key.DirectionLeft) }
        compose.onNodeWithTag("top_nav_profile").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithTag("top_nav_profile").performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText(Screen.Home.route).assertIsFocused()
        live.performClick()
        compose.onNodeWithTag("top_nav_home").assertExists()
        compose.onNodeWithTag("top_nav_live_tv").assertExists()
        compose.onNodeWithTag("top_nav_sports").assertDoesNotExist()
        sports.performClick()
        compose.onNodeWithTag("top_nav_sports").assertExists()
    }

    @Test fun restoredHiddenLiveAndSportsDestinationsAreRemovedFromBackStack() {
        tabs.value = NavigationTabs(false, false)
        render()
        for (hidden in listOf(Screen.LiveTv.route, Screen.Sports.route)) {
            compose.runOnIdle { nav.navigate(hidden) }
            compose.waitForIdle()
            waitForRoute(Screen.Home.route)
            compose.runOnIdle { assertTrue(nav.currentBackStack.value.none { it.destination.route == hidden }) }
        }
    }

    private fun render() {
        compose.setContent {
            nav = rememberNavController()
            val current by nav.currentBackStackEntryAsState()
            val visible = tabs.value
            val contentRequester = remember { FocusRequester() }
            val requesters = remember { listOf(Screen.Home, Screen.LiveTv, Screen.Sports, Screen.Search,
                Screen.Settings).associate { it.route to FocusRequester() } }
            LaunchedEffect(current, visible) { nav.leaveHiddenPrimaryDestination(visible) }
            CompositionLocalProvider(LocalNavigationTabs provides visible) {
                NuvioTheme {
                    Column {
                        TopNavigationDock(current?.destination?.route, "Profile", requesters,
                            contentRequester, {}, {}, { nav.navigate(it) })
                        NavHost(nav, Screen.Home.route, Modifier.height(24.dp)) {
                            listOf(Screen.Home, Screen.LiveTv, Screen.Sports).forEach { screen ->
                                composable(screen.route) {
                                    BasicText(screen.route, Modifier.focusRequester(contentRequester).focusable())
                                }
                            }
                        }
                        LayoutHomeLayoutSection(LayoutSettingsUiState(navigation = ProfileNavigationTabs(owner, visible))) { event ->
                            when (event) {
                                is LayoutSettingsEvent.SetLiveTvTab -> {
                                    assertEquals(owner, event.owner)
                                    tabs.value = visible.copy(liveTv = event.enabled)
                                }
                                is LayoutSettingsEvent.SetSportsTab -> {
                                    assertEquals(owner, event.owner)
                                    tabs.value = visible.copy(sports = event.enabled)
                                }
                                else -> error("Unexpected settings action")
                            }
                        }
                    }
                }
            }
        }
        waitForRoute(Screen.Home.route)
    }

    private fun waitForRoute(route: String) {
        compose.waitUntil(5_000) { nav.currentDestination?.route == route }
    }
}
