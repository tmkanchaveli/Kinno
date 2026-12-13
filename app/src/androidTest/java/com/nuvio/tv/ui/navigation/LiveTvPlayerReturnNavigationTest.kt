package com.nuvio.tv.ui.navigation

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.*
import androidx.navigation.navArgument
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.TopNavigationDock
import com.nuvio.tv.navigateToDrawerRoute
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.screens.livetv.LiveTvPlaybackBookmark
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real navigation, saved primary entries and retained owners; synthetic player, no streams/accounts. */
@RunWith(AndroidJUnit4::class)
class LiveTvPlayerReturnNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun ordinaryBackReturnsToLiveTvAndKeepsSelectedChannelState() = checkReturn(Screen.LiveTv.route, "system-back")
    @Test fun ordinaryBackReturnsToSportsAndKeepsSelectedFixtureState() = checkReturn(Screen.Sports.route, "system-back")
    @Test fun errorBackFromSportsNeverManufacturesAVodStreamOrDetail() = checkReturn(Screen.Sports.route, "error-back")
    @Test fun endedChannelReturnsToLiveTvRatherThanVodDetail() = checkReturn(Screen.LiveTv.route, "ended")

    @Test fun playerBackDeliversTheSavedChannelAndCategoryToTheActualLiveEntry() {
        val fixture = launch()
        val origin = LiveTvPlaybackBookmark(2, "synthetic", 8L, group = "group:Kids",
            channelIndex = 9, firstChannelId = "other", firstIndex = 7, scrollOffset = 12)
        compose.runOnIdle { navigateToDrawerRoute(fixture.nav, Screen.Home.route, Screen.LiveTv.route) }
        waitForOrigin(fixture, Screen.LiveTv.route)
        compose.runOnIdle {
            fixture.nav.currentBackStackEntry!!.savedStateHandle[LIVE_TV_PLAYBACK_ORIGIN] = origin.encode()
        }
        activate(compose.onNodeWithTag("play:${Screen.LiveTv.route}"))
        compose.waitUntil(5_000) { fixture.nav.currentDestination?.route?.startsWith("player/") == true }
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitForOrigin(fixture, Screen.LiveTv.route)
        compose.runOnIdle {
            val result = fixture.nav.currentBackStackEntry!!.savedStateHandle
            assertEquals(origin, LiveTvPlaybackBookmark.decode(result.get<String>(LIVE_TV_PLAYBACK_RESTORE)))
            assertNull(result.get<String>(LIVE_TV_PLAYBACK_ORIGIN))
            assertNull(fixture.nav.getBackStackEntry(Screen.Home.route).savedStateHandle.get<String>(LIVE_TV_PLAYBACK_RESTORE))
        }
    }

    @Test fun homeFocusRestorationAfterLivePlayerReturnDoesNotNavigateButDirectionalKeysDo() =
        checkProgrammaticHomeFocus(Screen.LiveTv.route)

    @Test fun homeFocusRestorationAfterSportsPlayerReturnDoesNotNavigateButDirectionalKeysDo() =
        checkProgrammaticHomeFocus(Screen.Sports.route)

    private fun checkProgrammaticHomeFocus(origin: String) {
        val fixture = launch()
        compose.runOnIdle { navigateToDrawerRoute(fixture.nav, Screen.Home.route, origin) }
        waitForOrigin(fixture, origin)
        activate(compose.onNodeWithTag("play:$origin"))
        compose.waitUntil(5_000) { fixture.nav.currentDestination?.route?.startsWith("player/") == true }
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitForOrigin(fixture, origin)

        // Model platform/spatial restoration after the dock has been removed for Player.
        // RequestFocus is not a remote navigation event and must not select Home.
        compose.onNodeWithTag("top_nav_home")
            .performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        compose.onNodeWithTag("top_nav_home").assertIsFocused()
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("Restored focus must not change the active primary page", origin,
            fixture.nav.currentDestination?.route) }

        // Real user direction intent must still select primary tabs without Center/OK.
        compose.onNodeWithTag("top_nav_home").performKeyInput { pressKey(Key.DirectionRight) }
        compose.waitUntil(5_000) { fixture.nav.currentDestination?.route == Screen.LiveTv.route }
        compose.onNodeWithTag("top_nav_live_tv").assertIsFocused()
        compose.onNodeWithTag("top_nav_live_tv").performKeyInput { pressKey(Key.DirectionRight) }
        compose.waitUntil(5_000) { fixture.nav.currentDestination?.route == Screen.Sports.route }
        compose.onNodeWithTag("top_nav_sports").assertIsFocused()
        compose.onNodeWithTag("top_nav_sports").performKeyInput { pressKey(Key.DirectionLeft) }
        compose.waitUntil(5_000) { fixture.nav.currentDestination?.route == Screen.LiveTv.route }
        compose.onNodeWithTag("top_nav_live_tv").assertIsFocused()
    }

    @Test fun restoredPlayerWithoutOriginEntryOpensOnlyItsWhitelistedPrimaryPage() {
        val fixture = launch()
        compose.runOnIdle { fixture.nav.navigate(playerRoute(Screen.Sports.route)) }
        compose.waitUntil(5_000) { fixture.nav.currentDestination?.route?.startsWith("player/") == true }
        activate(compose.onNodeWithTag("error-back"))
        waitForOrigin(fixture, Screen.Sports.route)
        compose.runOnIdle {
            assertFalse(fixture.nav.currentBackStack.value.any { it.destination.route.orEmpty().startsWith("player/") })
        }
    }

    private fun checkReturn(origin: String, exit: String) {
        val fixture = launch()
        compose.runOnIdle { navigateToDrawerRoute(fixture.nav, Screen.Home.route, origin) }
        waitForOrigin(fixture, origin)
        activate(compose.onNodeWithTag("selection:$origin"))
        activate(compose.onNodeWithTag("play:$origin"))
        compose.waitUntil(5_000) { fixture.nav.currentDestination?.route?.startsWith("player/") == true }
        if (exit == "system-back") compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        else activate(compose.onNodeWithTag(exit))
        waitForOrigin(fixture, origin)
        // Catch the dock's delayed focus navigation after it is recreated on player exit.
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(origin, fixture.nav.currentDestination?.route)
            assertEquals(1, fixture.mounts[origin])
            assertFalse(fixture.nav.currentBackStack.value.any { it.destination.route.orEmpty().startsWith("player/") })
            assertFalse(fixture.nav.currentBackStack.value.any { it.destination.route.orEmpty().startsWith("stream/") || it.destination.route.orEmpty().startsWith("detail/") })
        }
        compose.onNodeWithTag("selection:$origin").assertTextEquals("Selected channel/fixture 1")
    }

    private fun waitForOrigin(fixture: Fixture, route: String) {
        compose.waitUntil(5_000) { fixture.nav.currentDestination?.route == route }
        compose.onNodeWithTag("play:$route").assertExists()
    }

    private fun activate(node: SemanticsNodeInteraction) {
        node.performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        node.performKeyInput { pressKey(Key.DirectionCenter) }
    }

    private fun launch(): Fixture {
        val fixture = Fixture()
        compose.setContent {
            val nav = rememberNavController()
            fixture.nav = nav
            fixture.input = LocalInputModeManager.current
            val current by nav.currentBackStackEntryAsState()
            val anchor = remember(current) { runCatching { nav.getBackStackEntry(Screen.Home.route) }.getOrNull() }
            val content = remember { FocusRequester() }
            val requesters = remember { (PRIMARY + Screen.Search.route + Screen.Settings.route).associateWith { FocusRequester() } }
            NuvioTheme {
                CompositionLocalProvider(LocalContentFocusRequester provides content) {
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().padding(top = 72.dp)) {
                            NavHost(nav, Screen.Home.route, enterTransition = { EnterTransition.None },
                                exitTransition = { ExitTransition.None }, popEnterTransition = { EnterTransition.None },
                                popExitTransition = { ExitTransition.None }) {
                                PRIMARY.forEach { route -> composable(route) {} }
                                composable(PLAYER, arguments = listOf(
                                    navArgument("contentType") { type = NavType.StringType },
                                    navArgument("contentId") { type = NavType.StringType },
                                    navArgument("liveTvOrigin") { type = NavType.StringType },
                                )) { entry ->
                                    val leave = {
                                        assertTrue(nav.returnFromLiveTvPlayer(entry.arguments?.getString("contentType"),
                                            entry.arguments?.getString("contentId"), entry.arguments?.getString("liveTvOrigin")))
                                    }
                                    BackHandler(onBack = leave)
                                    Column {
                                        BasicText("Synthetic player")
                                        BasicText("Error Back", Modifier.testTag("error-back").clickable { leave() })
                                        BasicText("Playback ended", Modifier.testTag("ended").clickable { leave() })
                                    }
                                }
                            }
                            anchor?.let { home ->
                                RetainedPrimaryHost(home, current, PRIMARY) { route ->
                                    var selection by rememberSaveable { mutableIntStateOf(0) }
                                    DisposableEffect(route) {
                                        fixture.mounts[route] = fixture.mounts.getOrDefault(route, 0) + 1
                                        onDispose { }
                                    }
                                    Column {
                                        BasicText("Selected channel/fixture $selection", Modifier.testTag("selection:$route")
                                            .clickable { selection++ })
                                        BasicText("Open synthetic player", Modifier.testTag("play:$route")
                                            .focusRequester(LocalContentFocusRequester.current)
                                            .clickable { nav.navigate(playerRoute(route)) })
                                    }
                                }
                            }
                        }
                        if (current?.destination?.route in PRIMARY) TopNavigationDock(current?.destination?.route,
                            "Synthetic profile", requesters, content, {}, {}, { route ->
                                navigateToDrawerRoute(nav, current?.destination?.route, route)
                            })
                    }
                }
            }
        }
        compose.runOnIdle { assertTrue(fixture.input.requestInputMode(InputMode.Keyboard)) }
        return fixture
    }

    private class Fixture {
        lateinit var nav: NavHostController
        lateinit var input: InputModeManager
        val mounts = mutableMapOf<String, Int>()
    }
    private companion object {
        val PRIMARY = setOf(Screen.Home.route, Screen.LiveTv.route, Screen.Sports.route)
        const val PLAYER = "player/{token}?contentType={contentType}&contentId={contentId}&liveTvOrigin={liveTvOrigin}"
        fun playerRoute(origin: String) = "player/synthetic?contentType=channel&contentId=livetv%3Asynthetic&liveTvOrigin=$origin"
    }
}
