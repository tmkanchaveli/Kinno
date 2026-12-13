package com.nuvio.tv.ui.navigation

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.compose.LocalSavedStateRegistryOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.LocalSidebarExpanded
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real navigation/owners with synthetic pages: no providers, credentials, or app data. */
@OptIn(ExperimentalComposeUiApi::class)
@RunWith(AndroidJUnit4::class)
class RetainedPrimaryHostTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun visitedPagesMountOnceAndTransparentHiddenPagesDoNotDraw() {
        val fixture = launch()
        listOf(LIVE, SPORTS, LIVE, HOME).forEach { route ->
            navigate(fixture, route)
            compose.runOnIdle {
                assertEquals("Returning pages must resume after saved entries are destroyed", Lifecycle.State.RESUMED,
                    fixture.probe(route).lifecycle!!.currentState)
            }
        }
        compose.runOnIdle {
            PRIMARY.forEach { route ->
                assertEquals("Mount count for $route", 1, fixture.probe(route).mounts)
                assertEquals("Dispose count for $route", 0, fixture.probe(route).disposals)
            }
        }
        navigate(fixture, LIVE)
        val hidden = fixture.probe(HOME)
        var measured = 0
        var drawn = 0
        var activeMeasured = 0
        compose.runOnIdle {
            measured = hidden.measures
            drawn = hidden.draws
            assertTrue("Home must have really been measured and drawn before becoming hidden", measured > 0 && drawn > 0)
            activeMeasured = fixture.probe(LIVE).measures
            hidden.paintVersion.intValue++
            fixture.viewportInset.intValue = 12
        }
        compose.onNodeWithTag("page_$LIVE").captureToImage()
        compose.runOnIdle {
            assertTrue("Retained layers must adopt changed viewport constraints", hidden.measures > measured)
            assertEquals("Hidden draw invalidation must not draw", drawn, hidden.draws)
            assertTrue("The constraint change must really remeasure the visible page",
                fixture.probe(LIVE).measures > activeMeasured)
        }
    }

    @Test fun hiddenSemanticsAndExplicitFocusAreBlockedWhileDownUsesOnlyCurrentEntry() {
        val fixture = launch()
        listOf(LIVE, SPORTS, HOME).forEach { route ->
            navigate(fixture, route)
            compose.onNodeWithTag("header").assertIsFocused()
            PRIMARY.filter { it != route && fixture.hasProbe(it) }.forEach { hidden ->
                compose.onAllNodesWithText("$hidden content").assertCountEquals(0)
                compose.runOnIdle {
                    assertEquals(Lifecycle.State.CREATED, fixture.probe(hidden).lifecycle!!.currentState)
                    assertFalse("A retained hidden child cannot request focus directly",
                        fixture.probe(hidden).focus.requestFocus())
                }
                compose.onNodeWithTag("header").assertIsFocused()
            }
            compose.onNodeWithTag("header").performKeyInput { pressKey(Key.DirectionDown) }
            compose.onNodeWithTag("entry_$route").assertIsFocused()
            compose.onNodeWithTag("entry_$route").performKeyInput { pressKey(Key.DirectionCenter) }
            compose.runOnIdle { assertEquals("Only the current entry activates", 1, fixture.probe(route).clicks) }
            val before = compose.runOnIdle { PRIMARY.filter(fixture::hasProbe).associateWith { fixture.probe(it).clicks } }
            compose.onNodeWithTag("entry_$route").performTouchInput { click() }
            compose.runOnIdle {
                before.forEach { (page, count) ->
                    assertEquals("Pointer input must reach only the visible page", count + if (page == route) 1 else 0,
                        fixture.probe(page).clicks)
                }
            }
        }
    }

    @Test fun hiddenBackHandlersNeverConsumeVisiblePageOrDetailBack() {
        val fixture = launch()
        navigate(fixture, LIVE)
        navigate(fixture, SPORTS)
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.runOnIdle {
            assertEquals(0, fixture.probe(HOME).backs)
            assertEquals(0, fixture.probe(LIVE).backs)
            assertEquals(1, fixture.probe(SPORTS).backs)
            fixture.nav.navigate(DETAIL)
        }
        awaitRoute(fixture, DETAIL)
        compose.runOnIdle {
            PRIMARY.forEach { assertEquals(Lifecycle.State.CREATED, fixture.probe(it).lifecycle!!.currentState) }
            compose.activity.onBackPressedDispatcher.onBackPressed()
        }
        awaitRoute(fixture, SPORTS)
        compose.runOnIdle {
            assertEquals(1, fixture.detailBacks)
            assertEquals(0, fixture.probe(HOME).backs)
            assertEquals(0, fixture.probe(LIVE).backs)
            assertEquals(1, fixture.probe(SPORTS).backs)
        }
    }

    @Test fun homeAnchorAndDefaultSavedStateViewModelSurviveDetailWithDistinctKeyedPageModels() {
        val fixture = launch()
        val home = fixture.probe(HOME)
        val anchor = fixture.anchor!!
        val homeRegistry = compose.runOnIdle { home.savedStateOwner!!.savedStateRegistry }
        compose.runOnIdle {
            assertSame(anchor, home.viewModelOwner)
            // Compose's SaveableStateProvider installs a per-page registry owner wrapper.
            // The ViewModel owner remains the exact Home anchor; the nested registry is ready.
            assertTrue(homeRegistry.isRestored)
            assertSame(ViewModelProvider(anchor)[RetainedHostProbeViewModel::class.java], home.model)
            home.model!!.savedStateHandle["marker"] = "home-owned"
        }
        navigate(fixture, LIVE)
        navigate(fixture, SPORTS)
        compose.runOnIdle {
            assertSame(anchor, fixture.probe(LIVE).viewModelOwner)
            assertSame(anchor, fixture.probe(SPORTS).viewModelOwner)
            assertNotSame(homeRegistry, fixture.probe(LIVE).savedStateOwner!!.savedStateRegistry)
            assertNotSame(fixture.probe(LIVE).savedStateOwner!!.savedStateRegistry,
                fixture.probe(SPORTS).savedStateOwner!!.savedStateRegistry)
            assertNotSame(home.model, fixture.probe(LIVE).model)
            assertNotSame(fixture.probe(LIVE).model, fixture.probe(SPORTS).model)
            fixture.nav.navigate(DETAIL)
        }
        awaitRoute(fixture, DETAIL)
        compose.runOnIdle { assertTrue(fixture.nav.popBackStack()) }
        awaitRoute(fixture, SPORTS)
        navigate(fixture, HOME)
        compose.runOnIdle {
            assertSame(anchor, fixture.anchor)
            assertSame(home.model, fixture.probe(HOME).model)
            assertSame(homeRegistry, fixture.probe(HOME).savedStateOwner!!.savedStateRegistry)
            assertEquals("home-owned", fixture.probe(HOME).model!!.savedStateHandle.get<String>("marker"))
            assertEquals(1, home.mounts)
        }
    }

    @Test fun replacingHomeAnchorStartsFreshCompositionSaveableStateAndModels() {
        val fixture = launch()
        val oldHome = fixture.probe(HOME)
        val oldAnchor = fixture.anchor!!
        compose.runOnIdle { oldHome.increment(); oldHome.model!!.savedStateHandle["marker"] = "old-session" }
        compose.runOnIdle { assertEquals(1, oldHome.savedValue) }
        navigate(fixture, LIVE)
        val oldLive = fixture.probe(LIVE)
        compose.runOnIdle {
            fixture.nav.navigate(HOME) {
                popUpTo(HOME) { inclusive = true; saveState = false }
                launchSingleTop = false
                restoreState = false
            }
        }
        compose.waitUntil(5_000) { fixture.anchor?.id != oldAnchor.id && fixture.currentRoute == HOME }
        compose.waitForIdle()
        val freshHome = fixture.probe(HOME)
        compose.runOnIdle {
            assertNotEquals(oldAnchor.id, fixture.anchor!!.id)
            assertNotSame(oldHome, freshHome)
            assertEquals(1, oldHome.disposals)
            assertEquals(1, oldLive.disposals)
            assertEquals(Lifecycle.State.DESTROYED, oldHome.lifecycle!!.currentState)
            assertEquals(0, freshHome.savedValue)
            assertNotSame(oldHome.model, freshHome.model)
            assertTrue(oldHome.model!!.cleared)
            assertEquals(null, freshHome.model!!.savedStateHandle.get<String>("marker"))
        }
    }

    @Test fun removingRouteDisposesOnlyThatPageAndDoesNotRestoreItsDiscardedSaveableState() {
        val fixture = launch()
        navigate(fixture, LIVE)
        val removed = fixture.probe(LIVE)
        compose.runOnIdle { removed.increment() }
        compose.runOnIdle { assertEquals(1, removed.savedValue) }
        navigate(fixture, HOME)
        compose.runOnIdle { fixture.routes.value = setOf(HOME, SPORTS) }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(1, removed.disposals)
            assertEquals(Lifecycle.State.DESTROYED, removed.lifecycle!!.currentState)
            assertEquals(0, fixture.probe(HOME).disposals)
            fixture.routes.value = PRIMARY
        }
        navigate(fixture, LIVE)
        compose.runOnIdle {
            assertEquals(2, removed.mounts)
            assertEquals(0, removed.savedValue)
            assertEquals(Lifecycle.State.RESUMED, removed.lifecycle!!.currentState)
            assertEquals(1, fixture.probe(HOME).mounts)
        }
    }

    private fun launch(): Fixture {
        val fixture = Fixture()
        compose.setContent { FixtureContent(fixture) }
        compose.waitUntil(5_000) { fixture.anchor != null && fixture.hasProbe(HOME) }
        awaitRoute(fixture, HOME)
        compose.runOnIdle {
            assertTrue(fixture.input.requestInputMode(InputMode.Keyboard))
            assertTrue(fixture.header.requestFocus())
        }
        return fixture
    }

    private fun navigate(fixture: Fixture, route: String) {
        compose.runOnIdle {
            assertTrue(fixture.header.requestFocus())
            fixture.nav.navigate(route) {
                popUpTo(HOME) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
        awaitRoute(fixture, route)
    }

    private fun awaitRoute(fixture: Fixture, route: String) {
        compose.waitUntil(5_000) {
            fixture.currentRoute == route && (route == DETAIL ||
                (fixture.hasProbe(route) && fixture.probe(route).lifecycle?.currentState == Lifecycle.State.RESUMED))
        }
        compose.waitForIdle()
    }

    @Composable
    private fun FixtureContent(fixture: Fixture) {
        val nav = rememberNavController()
        val current by nav.currentBackStackEntryAsState()
        val anchor = current?.let { runCatching { nav.getBackStackEntry(HOME) }.getOrNull() }
        val input = LocalInputModeManager.current
        var chromeFocused by remember { mutableStateOf(false) }
        SideEffect {
            fixture.nav = nav
            fixture.input = input
            fixture.anchor = anchor
            fixture.currentRoute = current?.destination?.route
        }
        CompositionLocalProvider(LocalSidebarExpanded provides chromeFocused,
            LocalContentFocusRequester provides fixture.contentEntry) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().height(48.dp).testTag("header")
                    .focusRequester(fixture.header).onFocusChanged { chromeFocused = it.isFocused }
                    .onPreviewKeyEvent {
                        if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionDown) {
                            fixture.contentEntry.requestFocus()
                            true
                        } else false
                    }.clickable {}) { BasicText("Header") }
                Box(Modifier.weight(1f).padding(end = fixture.viewportInset.intValue.dp)) {
                    NavHost(nav, startDestination = HOME, modifier = Modifier.fillMaxSize(),
                        enterTransition = { EnterTransition.None }, exitTransition = { ExitTransition.None },
                        popEnterTransition = { EnterTransition.None }, popExitTransition = { ExitTransition.None }) {
                        PRIMARY.forEach { route -> composable(route) { Box(Modifier.fillMaxSize()) } }
                        composable(DETAIL) {
                            BackHandler { fixture.detailBacks++; nav.popBackStack() }
                            BasicText("Detail", Modifier.testTag("detail"))
                        }
                    }
                    if (anchor != null) RetainedPrimaryHost(anchor, current, fixture.routes.value) { route ->
                        ProbePage(fixture, anchor, route)
                    }
                }
            }
        }
    }

    @Composable
    private fun ProbePage(fixture: Fixture, anchor: NavBackStackEntry, route: String) {
        val probe = fixture.probes.getOrPut(anchor.id to route) { PageProbe() }
        var saved by rememberSaveable { mutableIntStateOf(0) }
        // Observe during composition: reading only inside SideEffect does not subscribe it.
        val observedSaved = saved
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val owner = LocalViewModelStoreOwner.current
        val savedOwner = LocalSavedStateRegistryOwner.current
        val entry = LocalContentFocusRequester.current
        val model: RetainedHostProbeViewModel = if (route == HOME) viewModel() else viewModel(key = "retained:$route")
        SideEffect {
            probe.lifecycle = lifecycle
            probe.viewModelOwner = owner
            probe.savedStateOwner = savedOwner
            probe.model = model
            probe.savedValue = observedSaved
            probe.increment = { saved++ }
        }
        DisposableEffect(Unit) { probe.mounts++; onDispose { probe.disposals++ } }
        // Deliberately always enabled: the host's lifecycle must exclude hidden callbacks.
        BackHandler { probe.backs++ }
        Box(Modifier.fillMaxSize().testTag("page_$route")
            .layout { measurable, constraints ->
                probe.measures++
                val child = measurable.measure(constraints)
                layout(child.width, child.height) { child.placeRelative(0, 0) }
            }.drawBehind {
                probe.draws++
                drawRect(if (probe.paintVersion.intValue % 2 == 0) Color.DarkGray else Color.Blue)
            }) {
            Box(Modifier.size(180.dp, 48.dp).testTag("entry_$route")
                .focusRequester(entry).focusRequester(probe.focus)
                .clickable { probe.clicks++; saved++ }) { BasicText("$route content") }
        }
    }

    private class Fixture {
        lateinit var nav: NavHostController
        lateinit var input: InputModeManager
        var anchor: NavBackStackEntry? = null
        var currentRoute: String? = null
        val header = FocusRequester()
        val contentEntry = FocusRequester()
        val routes = mutableStateOf(PRIMARY)
        val viewportInset = mutableIntStateOf(0)
        val probes = mutableMapOf<Pair<String, String>, PageProbe>()
        var detailBacks = 0
        fun hasProbe(route: String) = anchor?.let { probes.containsKey(it.id to route) } == true
        fun probe(route: String) = probes.getValue(checkNotNull(anchor).id to route)
    }

    private class PageProbe {
        val focus = FocusRequester()
        val paintVersion = mutableIntStateOf(0)
        var mounts = 0
        var disposals = 0
        var measures = 0
        var draws = 0
        var clicks = 0
        var backs = 0
        var savedValue = 0
        var increment: () -> Unit = {}
        var lifecycle: Lifecycle? = null
        var viewModelOwner: ViewModelStoreOwner? = null
        var savedStateOwner: SavedStateRegistryOwner? = null
        var model: RetainedHostProbeViewModel? = null
    }

    private companion object {
        const val HOME = "home"
        const val LIVE = "live_tv"
        const val SPORTS = "sports"
        const val DETAIL = "detail"
        val PRIMARY = setOf(HOME, LIVE, SPORTS)
    }
}

class RetainedHostProbeViewModel(val savedStateHandle: SavedStateHandle) : ViewModel() {
    var cleared = false
    override fun onCleared() { cleared = true }
}
