@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.nuvio.tv.ui.screens.home

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.LocalSidebarExpanded
import com.nuvio.tv.NavigationTab
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.ui.navigation.RetainedPrimaryHost
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.flow.collect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real retained navigation and shared rails, with deterministic metadata and no provider requests. */
@RunWith(AndroidJUnit4::class)
class HomeRailDetailReturnTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun networkPosterDetailReturnOverridesFallbackHeaderOnceButPrimaryTabReturnDoesNot() {
        exerciseReturn(genre = false)
    }

    @Test fun genrePosterDetailReturnFollowsStableItemAfterReorderingWithoutPrimaryTabFocusSteal() {
        exerciseReturn(genre = true)
    }

    private fun exerciseReturn(genre: Boolean) {
        val fixture = Fixture(genre)
        compose.setContent { FixtureContent(fixture) }
        compose.waitUntil(5_000) { fixture.homeLifecycle?.currentState == Lifecycle.State.RESUMED }
        compose.runOnIdle {
            assertTrue(fixture.input.requestInputMode(InputMode.Keyboard))
            assertTrue(fixture.header.requestFocus())
        }
        compose.onNodeWithTag("${fixture.prefix}_tab_${fixture.tabId}")
            .performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        poster(fixture, 0).assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        poster(fixture, 1).assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitUntil(5_000) {
            fixture.route == DETAIL && fixture.chromeFocused.value &&
                fixture.homeLifecycle?.currentState == Lifecycle.State.CREATED && fixture.detailReturn.ready
        }
        compose.onNodeWithTag(HEADER).assertIsFocused()
        compose.runOnIdle {
            assertEquals(listOf("tmdb:202"), fixture.openedDetails)
            assertEquals(listOf(false, true), fixture.requestTransitions)
            assertEquals(1, fixture.homeMounts)
            assertEquals(0, fixture.homeDisposals)
            assertEquals(1, fixture.detailReturn.target!!.itemIndex)
            // A refreshed genre result must still return to the same identity, not the old index.
            if (genre) fixture.items.value = listOf(fixture.items.value[2], fixture.items.value[0], fixture.items.value[1])
        }
        compose.waitForIdle()
        compose.onNodeWithTag(HEADER).assertIsFocused()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(5_000) {
            fixture.route == HOME && fixture.homeLifecycle?.currentState == Lifecycle.State.RESUMED &&
                !fixture.detailReturn.requested
        }
        poster(fixture, if (genre) 2 else 1).assertIsFocused()
        compose.runOnIdle {
            assertEquals("tmdb:202", fixture.lastFocusedId)
            assertEquals(1, fixture.detailBacks)
            assertEquals(listOf(false, true, false), fixture.requestTransitions)
            assertEquals(null, fixture.detailReturn.target)
            assertEquals(1, fixture.homeMounts)
            assertEquals(0, fixture.homeDisposals)
            assertTrue(fixture.header.requestFocus())
        }
        // A consumed request must not pull focus back on a later frame.
        compose.mainClock.advanceTimeBy(400)
        compose.waitForIdle()
        compose.onNodeWithTag(HEADER).assertIsFocused()
        compose.runOnIdle { fixture.nav.navigate(LIVE) { launchSingleTop = true } }
        compose.waitUntil(5_000) { fixture.route == LIVE && fixture.homeLifecycle?.currentState == Lifecycle.State.CREATED }
        compose.onNodeWithTag(HEADER).assertIsFocused()
        compose.runOnIdle { assertTrue(fixture.nav.popBackStack()) }
        compose.waitUntil(5_000) { fixture.route == HOME && fixture.homeLifecycle?.currentState == Lifecycle.State.RESUMED }
        compose.mainClock.advanceTimeBy(400)
        compose.waitForIdle()
        compose.onNodeWithTag(HEADER).assertIsFocused()
        compose.runOnIdle {
            assertFalse(fixture.detailReturn.ready)
            assertEquals(listOf(false, true, false), fixture.requestTransitions)
            assertEquals(listOf("tmdb:202"), fixture.openedDetails)
            assertEquals(1, fixture.homeMounts)
            assertEquals(0, fixture.homeDisposals)
        }
    }

    private fun poster(fixture: Fixture, index: Int) = compose.onNode(
        isFocused() and hasAnyAncestor(hasTestTag("${fixture.prefix}_poster_$index")), useUnmergedTree = true,
    )

    @Composable
    private fun FixtureContent(fixture: Fixture) {
        val nav = rememberNavController()
        val current by nav.currentBackStackEntryAsState()
        val anchor = current?.let { runCatching { nav.getBackStackEntry(HOME) }.getOrNull() }
        val input = LocalInputModeManager.current
        SideEffect { fixture.nav = nav; fixture.input = input; fixture.route = current?.destination?.route }
        LaunchedEffect(fixture.detailReturn) {
            snapshotFlow { fixture.detailReturn.requested }.collect { fixture.requestTransitions += it }
        }
        NuvioTheme {
            CompositionLocalProvider(LocalSidebarExpanded provides fixture.chromeFocused.value,
                LocalContentFocusRequester provides fixture.contentEntry,
                LocalHomeDetailReturn provides fixture.detailReturn) {
                Column(Modifier.fillMaxSize()) {
                    NavigationTab("Home", false, {}, Modifier.focusRequester(fixture.header), tag = HEADER,
                        onFocus = { fixture.chromeFocused.value = it })
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        NavHost(nav, startDestination = HOME, modifier = Modifier.fillMaxSize(),
                            enterTransition = { EnterTransition.None }, exitTransition = { ExitTransition.None },
                            popEnterTransition = { EnterTransition.None }, popExitTransition = { ExitTransition.None }) {
                            composable(HOME) { Box(Modifier.fillMaxSize()) }
                            composable(LIVE) { Box(Modifier.fillMaxSize()) }
                            composable(DETAIL) {
                                BasicText("Synthetic detail")
                                LaunchedEffect(Unit) { withFrameNanos { }; fixture.header.requestFocus() }
                                BackHandler { fixture.detailBacks++; nav.popBackStack() }
                            }
                        }
                        if (anchor != null) RetainedPrimaryHost(anchor, current, setOf(HOME, LIVE)) { route ->
                            if (route == HOME) RailPage(fixture) else BasicText("Synthetic Live TV")
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun RailPage(fixture: Fixture) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val rowFocus = remember { FocusRequester() }
        val contentFocus = LocalContentFocusRequester.current
        var activeRow by remember { mutableStateOf(false) }
        var focusedIndex by remember { mutableIntStateOf(0) }
        val items = fixture.items.value
        val binding: HomeNetworkRailBinding
        val row: HeroCarouselRow
        if (fixture.genre) {
            val state = HomeGenreRailState(genre = HOME_GENRES.single { it.id == fixture.tabId },
                phase = HomeGenrePhase.READY, items = items)
            binding = HomeGenreRailBinding(state, {}, {}, {}, { fixture.position },
                { _, value -> fixture.position = value }, {}).asTabRailBinding()
            row = addHomeGenreRow(ModernHomePresentationState(), state, "Browse by genre", false, false).rows.list.single()
        } else {
            val state = HomeNetworkRailState(network = HOME_NETWORKS.single { it.id == fixture.tabId },
                phase = HomeNetworkPhase.READY, items = items)
            binding = HomeNetworkRailBinding(state, {}, {}, {}, { fixture.position },
                { _, value -> fixture.position = value }, {}, {})
            row = addHomeNetworkRow(ModernHomePresentationState(), state, "Popular by network", false, false).rows.list.single()
        }
        SideEffect { fixture.homeLifecycle = lifecycle }
        DisposableEffect(Unit) { fixture.homeMounts++; onDispose { fixture.homeDisposals++ } }
        HomePageOnExitEffect {
            fixture.detailReturn.onHidden(HomeDetailReturnTarget(row.key,
                row.items.list.getOrNull(focusedIndex)?.key, focusedIndex, fixture.tabId))
        }
        LazyColumn(Modifier.fillMaxWidth().height(360.dp).focusRequester(contentFocus)
            .modernHomeFocusRestorer(networkOwnsFocus = true, fallback = { rowFocus })) {
            item {
                HomeNetworkRail(binding, row, rowFocus, isActiveRow = { activeRow }, pendingFocus = { false },
                    onPendingFocusCleared = {}, onHeaderFocus = { activeRow = true },
                    onItemFocus = { index, item ->
                        focusedIndex = index
                        fixture.lastFocusedId = item.metaPreview?.id
                    },
                    onNavigateToDetail = { id, _, _ ->
                        fixture.detailReturn.arm()
                        fixture.openedDetails += id
                        activeRow = false
                        fixture.nav.navigate(DETAIL)
                    }, cardWidth = 110.dp, cardHeight = 130.dp, cornerRadius = 12.dp,
                    landscape = false, showLabels = true, showImdbRatings = false,
                    // Keep the real fallback chrome gate closed until the explicit return wins focus.
                    canRestoreFocus = !fixture.chromeFocused.value,
                    tabs = binding.tabs, title = if (fixture.genre) "Browse by genre" else "Popular by network",
                    tagPrefix = fixture.prefix, activateOnComposition = !fixture.genre,
                    browseActionLabel = if (fixture.genre) "Browse Genres" else "Browse Networks")
            }
        }
    }

    private class Fixture(val genre: Boolean) {
        val prefix = if (genre) "genre" else "network"
        val tabId = if (genre) 35 else 213
        val items = mutableStateOf(listOf(201, 202, 203).map { id ->
            MetaPreview("tmdb:$id", if (genre) ContentType.MOVIE else ContentType.SERIES,
                name = "Synthetic poster $id", poster = null, posterShape = PosterShape.POSTER,
                background = null, logo = null, description = null, releaseInfo = "2020",
                imdbRating = null, genres = emptyList())
        })
        val detailReturn = HomeDetailReturnState()
        val requestTransitions = mutableListOf<Boolean>()
        val header = FocusRequester()
        val contentEntry = FocusRequester()
        val chromeFocused = mutableStateOf(false)
        lateinit var nav: NavHostController
        lateinit var input: InputModeManager
        var route: String? = null
        var homeLifecycle: Lifecycle? = null
        var position = HomeNetworkPosition()
        var lastFocusedId: String? = null
        val openedDetails = mutableListOf<String>()
        var detailBacks = 0
        var homeMounts = 0
        var homeDisposals = 0
    }

    private companion object {
        const val HOME = "home"
        const val LIVE = "live_tv"
        const val DETAIL = "detail"
        const val HEADER = "detail_return_header"
    }
}
