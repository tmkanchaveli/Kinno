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
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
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
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.ui.navigation.RetainedPrimaryHost
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.asStable
import kotlinx.coroutines.flow.collect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Full production Home/lookup/row return path; only metadata and child destinations are synthetic. */
@RunWith(AndroidJUnit4::class)
class HomeFeaturedDetailReturnTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun selectedFeaturedPosterOwnsHeroDetailIdentityAndReturnsThroughTheRealHomeRestorers() {
        val fixture = Fixture()
        compose.setContent { FixtureContent(fixture) }
        compose.waitUntil(5_000) { fixture.homeLifecycle?.currentState == Lifecycle.State.RESUMED }
        compose.waitUntil(5_000) { fixture.featuredVisibility.lastOrNull() == true }
        compose.runOnIdle {
            assertTrue(fixture.input.requestInputMode(InputMode.Keyboard)); assertTrue(fixture.header.requestFocus())
        }
        compose.onNodeWithTag("featured_tab_1").performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        compose.onNodeWithTag("featured_tab_1").assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        poster(0).assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        poster(1).assertIsFocused()
        compose.waitUntil(5_000) { fixture.selectedIndex == 1 && fixture.lastFocusedId == "a-1" }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitUntil(5_000) { fixture.route == DETAIL && fixture.detailReturn.ready && fixture.homeLifecycle?.currentState == Lifecycle.State.CREATED }
        compose.waitUntil(5_000) { fixture.featuredVisibility.lastOrNull() == false }
        compose.runOnIdle {
            assertEquals(listOf(Triple("a-1", "movie", "https://source.invalid")), fixture.openedProviders)
            assertEquals(fixture.row.key, fixture.detailReturn.target!!.rowKey)
            assertEquals(fixture.row.items[1].key, fixture.detailReturn.target!!.itemKey)
            assertEquals(1, fixture.detailReturn.target!!.tabId)
            compose.activity.onBackPressedDispatcher.onBackPressed()
        }
        compose.waitUntil(5_000) { fixture.route == HOME && fixture.homeLifecycle?.currentState == Lifecycle.State.RESUMED && !fixture.detailReturn.requested }
        compose.waitUntil(5_000) { fixture.featuredVisibility.lastOrNull() == true }
        poster(1).assertIsFocused()
        compose.runOnIdle {
            assertEquals("a-1", fixture.lastFocusedId); assertEquals(1, fixture.selectedIndex)
            assertEquals(1, fixture.detailBacks); assertEquals(1, fixture.homeMounts); assertEquals(0, fixture.homeDisposals)
            assertTrue(fixture.header.requestFocus()); fixture.nav.navigate(LIVE)
        }
        compose.waitUntil(5_000) { fixture.route == LIVE && fixture.homeLifecycle?.currentState == Lifecycle.State.CREATED }
        compose.waitUntil(5_000) { fixture.featuredVisibility.lastOrNull() == false }
        compose.runOnIdle { assertTrue(fixture.nav.popBackStack()) }
        compose.waitUntil(5_000) { fixture.route == HOME && fixture.homeLifecycle?.currentState == Lifecycle.State.RESUMED }
        compose.waitUntil(5_000) { fixture.featuredVisibility.lastOrNull() == true }
        compose.mainClock.advanceTimeBy(500); compose.waitForIdle()
        compose.onNodeWithTag(HEADER).assertIsFocused()
        compose.runOnIdle { assertFalse(fixture.detailReturn.requested); assertEquals(listOf("a-1"), fixture.openedDetails) }
    }

    @Test fun libraryBackKeepsItsHeroActionFocusedAfterTheActiveRailResumes() {
        val fixture = Fixture()
        compose.setContent { FixtureContent(fixture) }
        compose.waitUntil(5_000) { fixture.homeLifecycle?.currentState == Lifecycle.State.RESUMED }
        compose.runOnIdle { fixture.input.requestInputMode(InputMode.Keyboard) }
        val tab = compose.onNodeWithTag("featured_tab_1")
        tab.performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        tab.assertIsFocused()
        val library = compose.onNodeWithTag("hero_library_action")
        library.performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        library.assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitUntil(5_000) {
            fixture.route == LIBRARY && fixture.detailReturn.ready && fixture.homeLifecycle?.currentState == Lifecycle.State.CREATED
        }
        compose.runOnIdle {
            assertEquals(HomeHeroAction.LIBRARY, fixture.detailReturn.target?.heroAction)
            compose.activity.onBackPressedDispatcher.onBackPressed()
        }
        compose.waitUntil(5_000) {
            fixture.route == HOME && fixture.homeLifecycle?.currentState == Lifecycle.State.RESUMED && !fixture.detailReturn.requested
        }
        compose.mainClock.advanceTimeBy(500)
        library.assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        tab.assertIsFocused()
    }

    private fun poster(index: Int) = compose.onNode(hasContentDescription("Poster a-$index") and isFocusable())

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
            CompositionLocalProvider(
                LocalSidebarExpanded provides fixture.chromeFocused.value,
                LocalContentFocusRequester provides fixture.contentEntry,
                LocalHomeDetailReturn provides fixture.detailReturn,
            ) {
                Column(Modifier.fillMaxSize()) {
                    NavigationTab("Home", false, {}, Modifier.focusRequester(fixture.header), tag = HEADER,
                        onFocus = { fixture.chromeFocused.value = it })
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        NavHost(nav, startDestination = HOME, modifier = Modifier.fillMaxSize(),
                            enterTransition = { EnterTransition.None }, exitTransition = { ExitTransition.None },
                            popEnterTransition = { EnterTransition.None }, popExitTransition = { ExitTransition.None }) {
                            composable(HOME) { Box(Modifier.fillMaxSize()) }
                            composable(LIVE) { Box(Modifier.fillMaxSize()) }
                            composable(LIBRARY) { BasicText("Synthetic library") }
                            composable(DETAIL) {
                                BasicText("Synthetic detail")
                                LaunchedEffect(Unit) { withFrameNanos { }; fixture.header.requestFocus() }
                                BackHandler { fixture.detailBacks++; nav.popBackStack() }
                            }
                        }
                        if (anchor != null) RetainedPrimaryHost(anchor, current, setOf(HOME, LIVE)) { route ->
                            if (route == HOME) HomePage(fixture) else BasicText("Synthetic Live TV")
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun HomePage(fixture: Fixture) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        SideEffect { fixture.homeLifecycle = lifecycle }
        DisposableEffect(Unit) { fixture.homeMounts++; onDispose { fixture.homeDisposals++ } }
        // Host fallback is registered first; the real content's index>0 handler must win initially.
        BackHandler(enabled = !fixture.chromeFocused.value) {
            fixture.headerBacks++
            check(fixture.header.requestFocus())
        }
        ModernHomeContent(
            uiState = fixture.uiState,
            modernPresentation = fixture.presentation,
            featuredRail = HomeFeaturedRailBinding(fixture.featured, { fixture.featuredVisibility += it }, {}, {}, {}, { HomeNetworkPosition() }, { _, _ -> }, {}, {}),
            focusState = HomeScreenFocusState(),
            enrichingItemId = fixture.enriching,
            enrichedPreviews = fixture.enriched,
            failedEnrichmentIds = fixture.failed,
            onNavigateToDetail = { id, type, provider ->
                fixture.detailReturn.arm()
                fixture.openedDetails += id
                fixture.openedProviders += Triple(id, type, provider)
                fixture.nav.navigate(DETAIL)
            },
            onNavigateToLibrary = { fixture.nav.navigate(LIBRARY) },
            onContinueWatchingClick = {},
            onRequestTrailerPreview = { _, _, _, _ -> },
            onLoadMoreCatalog = { _, _, _, _ -> },
            onRemoveContinueWatching = { _, _, _, _ -> },
            onSaveFocusState = { _, _, _, _, _, _, _, _ -> },
            onItemFocus = { fixture.lastFocusedId = it.id },
            onRowItemFocusedCallback = { key, index, _ ->
                assertEquals(fixture.row.key, key)
                fixture.selectedIndex = index
            },
        )
    }

    private class Fixture {
        val featured = FeaturedNativeData.state()
        val row = buildHomeFeaturedRow(FeaturedNativeData.base, featured, false, false, "")
        val presentation = ModernHomePresentationState(listOf(FeaturedNativeData.base).asStable(),
            buildCarouselRowLookups(listOf(FeaturedNativeData.base)))
        val uiState = HomeUiState(isLoading = false, layoutPreferencesReady = true,
            homeRows = listOf(HomeRow.CollectionRow(FeaturedNativeData.collection)), modernHomePresentation = presentation)
        val enriching = mutableStateOf<String?>(null)
        val enriched = mutableStateOf<Map<String, MetaPreview>>(emptyMap())
        val failed = mutableStateOf<Set<String>>(emptySet())
        val detailReturn = HomeDetailReturnState()
        val requestTransitions = mutableListOf<Boolean>()
        val featuredVisibility = mutableListOf<Boolean>()
        val header = FocusRequester()
        val contentEntry = FocusRequester()
        val chromeFocused = mutableStateOf(false)
        lateinit var nav: NavHostController
        lateinit var input: InputModeManager
        var route: String? = null
        var homeLifecycle: Lifecycle? = null
        var selectedIndex = -1
        var lastFocusedId: String? = null
        val openedDetails = mutableListOf<String>()
        val openedProviders = mutableListOf<Triple<String, String, String>>()
        var detailBacks = 0
        var headerBacks = 0
        var homeMounts = 0
        var homeDisposals = 0
    }

    private companion object {
        const val HOME = "home"
        const val LIVE = "live_tv"
        const val DETAIL = "detail"
        const val LIBRARY = "library"
        const val HEADER = "featured_detail_return_header"
    }
}
