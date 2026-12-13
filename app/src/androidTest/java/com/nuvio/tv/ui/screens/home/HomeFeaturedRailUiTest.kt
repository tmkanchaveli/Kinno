package com.nuvio.tv.ui.screens.home

import androidx.activity.compose.BackHandler
import androidx.activity.ComponentActivity
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.*
import androidx.lifecycle.*
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.domain.model.*
import com.nuvio.tv.domain.model.Collection
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.saveControlFixture
import com.nuvio.tv.ui.util.asStable
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

internal object FeaturedNativeData {
    val collection = Collection("fixture-featured", "Featured", folders = listOf(
        CollectionFolder("a", "Audience favourites"), CollectionFolder("b", "Award winners"),
        CollectionFolder("c", "Independent"), CollectionFolder("d", "New releases")))
    fun entry(id: String) = HomeFeaturedEntry(MetaPreview(id, ContentType.MOVIE, name = "Poster $id", poster = null,
        posterShape = PosterShape.POSTER, background = null, logo = null, description = null,
        releaseInfo = "2020", imdbRating = null, genres = emptyList()),
        CatalogRow("fixture", "Fixture", "https://source.invalid", "featured", "Source", ContentType.MOVIE, items = emptyList()))
    fun result(id: String) = HomeFeaturedLoadResult(listOf(entry("$id-0"), entry("$id-1")))
    val choices = collection.folders.mapIndexed { i, folder -> HomeFeaturedChoice(i + 1, folder) }
    fun state() = HomeFeaturedRailState(1, collection, choices, choices[0], HomeNetworkPhase.READY, result("a").entries)
    val base = HeroCarouselRow("collection_${collection.id}", "Featured", 0,
        collection.folders.map { buildCollectionFolderItem(collection, it, 0) }.asStable())
}

@RunWith(AndroidJUnit4::class)
class HomeFeaturedRailUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private var state by mutableStateOf(FeaturedNativeData.state())
    private var deferSelection = false
    private var opened: Triple<String, String, String>? = null
    private var latest: ModernHomePresentationState? = null

    private fun show(scale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr) {
        compose.setContent { NuvioTheme {
            LocalInputModeManager.current.requestInputMode(InputMode.Keyboard)
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, scale), LocalLayoutDirection provides direction) {
                val binding = HomeFeaturedRailBinding(state, {}, { id ->
                    if (!deferSelection) state.choices.firstOrNull { it.tabId == id }?.let {
                        state = state.copy(selected = it, phase = HomeNetworkPhase.READY, entries = FeaturedNativeData.result(it.folder.id).entries)
                    }
                }, {}, {}, { HomeNetworkPosition() }, { _, _ -> }, {}, {})
                val row = buildHomeFeaturedRow(FeaturedNativeData.base, state, false, false, "")
                val presentation = assembleAddedHomePresentation(ModernHomePresentationState(listOf(FeaturedNativeData.base).asStable()),
                    null, null, null, row)
                val observation = arrayOf(presentation)
                SideEffect { latest = observation[0] }
                Box(Modifier.width(640.dp).testTag("featured_viewport")) {
                    binding.asTabRailBinding()?.let { tabs -> HomeNetworkRail(tabs, row, remember { FocusRequester() },
                        { true }, { false }, {}, {}, { _, _ -> }, { id, type, url -> opened = Triple(id, type, url) },
                        110.dp, 165.dp, 12.dp, false, true, false, availableHeight = 400.dp,
                        tabs = tabs.tabs, tagPrefix = "featured", activateOnComposition = false,
                        browseActionLabel = "Browse Featured", showSettingsAction = false) }
                }
            }
        } }
        compose.onNodeWithTag("featured_tab_1").assertIsFocused()
    }

    @Test fun actualTabsReplaceTheLookupModelAndOpenTheSelectedProvidersPoster() {
        show()
        compose.onNodeWithTag("featured_viewport").saveControlFixture("featured-first-tab")
        compose.onNodeWithTag("featured_tab_2").performTouchInput { click() }
        compose.onNodeWithTag("featured_tab_2").assertIsSelected()
        compose.runOnIdle {
            assertEquals(listOf("movie:b-0", "movie:b-1"), latest!!.lookups.itemIdentitiesByRow.getValue(FeaturedNativeData.base.key).list)
            assertTrue(latest!!.lookups.rowByKey.getValue(FeaturedNativeData.base.key).items.all { it.payload is ModernPayload.Catalog })
        }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        poster(0).assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(Triple("b-0", "movie", "https://source.invalid"), opened) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithTag("featured_tab_2").assertIsFocused().assertIsSelected()
        compose.onNodeWithTag("featured_viewport").saveControlFixture("featured-second-tab")
    }

    @Test fun downWaitsForTheActualLatestPosterPublicationAndUsesItsIdentity() {
        state = state.copy(phase = HomeNetworkPhase.LOADING, entries = emptyList()); deferSelection = true
        show(); compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithTag("featured_tab_1").assertIsFocused()
        compose.runOnIdle { state = state.copy(phase = HomeNetworkPhase.READY, entries = FeaturedNativeData.result("latest").entries) }
        poster(0).assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(Triple("latest-0", "movie", "https://source.invalid"), opened)
            assertEquals(listOf("movie:latest-0", "movie:latest-1"), latest!!.lookups.itemIdentitiesByRow.getValue(FeaturedNativeData.base.key).list)
        }
    }

    @Test fun largeRtlSelectorsKeepCompleteFocusableTargetsAndEnterTheirOwnPosters() {
        show(2f, LayoutDirection.Rtl)
        compose.onNodeWithTag("featured_tabs").performScrollToIndex(3)
        compose.onNodeWithTag("featured_tab_4").performTouchInput { click() }
        val tab = compose.onNodeWithTag("featured_tab_4"); tab.assertIsSelected().assertIsDisplayed()
        val viewport = compose.onNodeWithTag("featured_viewport").getUnclippedBoundsInRoot()
        val bounds = tab.getUnclippedBoundsInRoot()
        assertTrue(bounds.height >= 48.dp)
        assertTrue(bounds.left >= viewport.left && bounds.right <= viewport.right)
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        poster(0).assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals("d-0", opened!!.first) }
    }

    @Test fun remoteFocusAloneSettlesTheRealControllerAndEntersTheNewFoldersProviderPoster() {
        lateinit var scope: CoroutineScope
        lateinit var controller: HomeFeaturedRailController
        compose.runOnUiThread {
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            controller = HomeFeaturedRailController(scope) { request ->
                FeaturedNativeData.result(request.folder.id).let { result -> result.copy(entries = result.entries.map {
                    it.copy(catalog = it.catalog.copy(addonBaseUrl = "https://source.invalid/${request.folder.id}"))
                }) }
            }
            controller.configure(HomeFeaturedContext(1, ready = true), FeaturedNativeData.collection)
            controller.setPageActive(true); controller.setVisible(true)
        }
        compose.setContent { NuvioTheme {
            LocalInputModeManager.current.requestInputMode(InputMode.Keyboard)
            val current by controller.state.collectAsState()
            val binding = HomeFeaturedRailBinding(current, controller::setVisible, controller::select,
                controller::focusSelect, controller::retry, controller::position,
                { id, position -> controller.rememberPosition(current.profileId, id, position) }, {}, controller::consumeReturnFocus)
            val row = buildHomeFeaturedRow(FeaturedNativeData.base, current, false, false, "")
            val presentation = assembleAddedHomePresentation(ModernHomePresentationState(listOf(FeaturedNativeData.base).asStable()),
                null, null, null, row)
            SideEffect { latest = presentation }
            Box(Modifier.width(960.dp)) {
                binding.asTabRailBinding()?.let { tabs -> HomeNetworkRail(tabs, row, remember { FocusRequester() },
                    { true }, { false }, {}, {}, { _, _ -> }, { id, type, url -> opened = Triple(id, type, url) },
                    110.dp, 165.dp, 12.dp, false, true, false, tabs = tabs.tabs, tagPrefix = "featured",
                    activateOnComposition = false, browseActionLabel = "Browse Featured", showSettingsAction = false) }
            }
        } }
        try {
            compose.onNodeWithTag("featured_tab_1").assertIsFocused()
            compose.waitUntil(5_000) { controller.state.value.phase == HomeNetworkPhase.READY }
            compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
            compose.onNodeWithTag("featured_tab_2").assertIsFocused()
            compose.waitUntil(5_000) {
                controller.state.value.selected?.folder?.id == "b" && controller.state.value.phase == HomeNetworkPhase.READY &&
                    latest?.lookups?.itemIdentitiesByRow?.get(FeaturedNativeData.base.key)?.list == listOf("movie:b-0", "movie:b-1")
            }
            compose.onNodeWithTag("featured_tab_2").assertIsSelected()
            compose.runOnIdle { assertNull(opened) }
            compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
            poster(0).assertIsFocused()
            compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.runOnIdle { assertEquals(Triple("b-0", "movie", "https://source.invalid/b"), opened) }
        } finally { compose.runOnUiThread { scope.cancel() } }
    }

    @Test fun browseReturnAfterFullRailRecreationRestoresSelectedFolderAndConsumesOnlyTheActualFocusNonce() {
        lateinit var owner: ControlledOwner; lateinit var scope: CoroutineScope; lateinit var controller: HomeFeaturedRailController
        val covered = mutableStateOf(false); val chromeFocused = mutableStateOf(false); val active = mutableStateOf(true)
        val header = FocusRequester(); val consumed = mutableListOf<Long>(); var browsed: String? = null
        compose.runOnUiThread {
            owner = ControlledOwner().apply { moveTo(Lifecycle.State.RESUMED) }
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            controller = HomeFeaturedRailController(scope) { FeaturedNativeData.result(it.folder.id) }
            controller.configure(HomeFeaturedContext(1, ready = true), FeaturedNativeData.collection)
            controller.setPageActive(true); controller.setVisible(true)
        }
        compose.setContent { NuvioTheme {
            LocalInputModeManager.current.requestInputMode(InputMode.Keyboard)
            BackHandler(enabled = covered.value) { covered.value = false }
            Column(Modifier.width(960.dp)) {
                Box(Modifier.width(100.dp).height(48.dp).focusRequester(header).onFocusChanged {
                    chromeFocused.value = it.isFocused
                }.testTag("featured_chrome").focusable())
                if (!covered.value) CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                    val current by controller.state.collectAsState()
                    val binding = HomeFeaturedRailBinding(current, controller::setVisible, controller::select,
                        controller::focusSelect, controller::retry, controller::position,
                        { id, position -> controller.rememberPosition(current.profileId, id, position) },
                        browse = { id ->
                            browsed = controller.prepareBrowse(id)?.folder?.id
                            covered.value = true; active.value = false; header.requestFocus()
                        }, consumeReturnFocus = { consumed += it; controller.consumeReturnFocus(it) })
                    val row = buildHomeFeaturedRow(FeaturedNativeData.base, current, false, false, "")
                    binding.asTabRailBinding()?.let { tabs -> HomeNetworkRail(tabs, row, remember { FocusRequester() },
                        { active.value }, { false }, {}, { active.value = true }, { _, _ -> }, { _, _, _ -> },
                        110.dp, 165.dp, 12.dp, false, true, false, tabs = tabs.tabs, tagPrefix = "featured",
                        activateOnComposition = false, canRestoreFocus = !chromeFocused.value,
                        browseActionLabel = "Browse Featured", showSettingsAction = false) }
                }
            }
        } }
        try {
            compose.onNodeWithTag("featured_tab_2").performTouchInput { click() }
            compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
            poster(0).assertIsFocused()
            compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
            poster(1).assertIsFocused()
            compose.waitUntil(5_000) { controller.position(2).focusedIndex == 1 }
            compose.onNodeWithText("Browse Featured").performTouchInput { click() }
            compose.onNodeWithTag("featured_tabs").assertDoesNotExist()
            compose.onNodeWithTag("featured_chrome").assertIsFocused()
            compose.runOnIdle {
                assertEquals("b", browsed); assertEquals(0L, controller.state.value.returnFocusRequest)
                owner.moveTo(Lifecycle.State.CREATED); controller.setPageActive(false); controller.setVisible(false)
                owner.moveTo(Lifecycle.State.STARTED); compose.activity.onBackPressedDispatcher.onBackPressed()
            }
            compose.onNodeWithTag("featured_tab_2").assertIsSelected().assertIsNotFocused()
            compose.runOnIdle {
                assertTrue(consumed.isEmpty()); assertEquals(0L, controller.state.value.returnFocusRequest)
                owner.moveTo(Lifecycle.State.RESUMED); controller.setPageActive(true); controller.setVisible(true)
            }
            compose.waitUntil(5_000) { consumed.size == 1 }
            compose.onNodeWithTag("featured_tab_2").assertIsFocused().assertIsSelected()
            compose.runOnIdle { assertEquals(0L, controller.state.value.returnFocusRequest); assertTrue(consumed.single() > 0L) }
            compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
            poster(1).assertIsFocused()
        } finally { compose.runOnUiThread { scope.cancel() } }
    }

    private fun poster(index: Int) = compose.onNode(isFocused() and hasAnyAncestor(hasTestTag("featured_poster_$index")), true)
    private class ControlledOwner : LifecycleOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
        fun moveTo(state: Lifecycle.State) { registry.currentState = state }
    }
}
