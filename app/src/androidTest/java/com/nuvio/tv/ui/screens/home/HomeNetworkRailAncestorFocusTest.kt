@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Regression fixture includes ModernHomeRowsList's actual ancestor restoration contract. */
@RunWith(AndroidJUnit4::class)
class HomeNetworkRailAncestorFocusTest {
    @get:Rule val compose = createComposeRule()

    @Test fun pointerTabEntryFromChromeAppliesNetworkOwnershipBeforeRequestingFocus() {
        lateinit var movieFocus: FocusRequester
        lateinit var chromeFocus: FocusRequester
        var networkOwnsFocus by mutableStateOf(false)
        var chromeOwnsFocus by mutableStateOf(false)
        var selected by mutableStateOf(HOME_NETWORKS.first())
        compose.setContent {
            NuvioTheme {
                movieFocus = remember { FocusRequester() }
                chromeFocus = remember { FocusRequester() }
                val rowFocus = remember { FocusRequester() }
                val state = HomeNetworkRailState(network = selected, phase = HomeNetworkPhase.READY)
                val binding = HomeNetworkRailBinding(state, {}, { id -> selected = HOME_NETWORKS.single { it.id == id } }, {},
                    { HomeNetworkPosition() }, { _, _ -> }, {}, {})
                val row = addHomeNetworkRow(ModernHomePresentationState(), state,
                    "Network fixture", false, false).rows.list.single()
                Column {
                    Button(onClick = {}, modifier = Modifier.testTag("chrome").focusRequester(chromeFocus)
                        .onFocusChanged { chromeOwnsFocus = it.isFocused }) { Text("Category") }
                    LazyColumn(Modifier.width(640.dp).height(360.dp)
                        .modernHomeFocusRestorer(networkOwnsFocus) { if (networkOwnsFocus) rowFocus else movieFocus }) {
                        item {
                            Button(onClick = {}, modifier = Modifier.testTag("ordinary_poster").focusRequester(movieFocus)
                                .onFocusChanged { if (it.isFocused) networkOwnsFocus = false }) { Text("Movie fixture") }
                        }
                        item {
                            HomeNetworkRail(binding, row, rowFocus, isActiveRow = { networkOwnsFocus }, pendingFocus = { false },
                                onPendingFocusCleared = {}, onHeaderFocus = { networkOwnsFocus = true }, onItemFocus = { _, _ -> },
                                onNavigateToDetail = { _, _, _ -> }, cardWidth = 110.dp, cardHeight = 130.dp,
                                cornerRadius = 12.dp, landscape = false, showLabels = true,
                                canRestoreFocus = !chromeOwnsFocus)
                        }
                    }
                }
            }
        }
        compose.runOnIdle { movieFocus.requestFocus() }
        compose.onNodeWithTag("ordinary_poster").assertIsFocused()
        compose.runOnIdle { chromeFocus.requestFocus() }
        compose.onNodeWithTag("chrome").assertIsFocused()
        compose.onNodeWithTag("network_tabs").performScrollToIndex(14)
        compose.onNodeWithTag("network_tab_13").performTouchInput { click() }
        compose.onNodeWithTag("network_tab_13").assertIsSelected().assertIsFocused()
        compose.onNodeWithTag("ordinary_poster").assertIsNotFocused()
        compose.runOnIdle { assertEquals(true, networkOwnsFocus) }
    }

    @Test fun pointerRouteReturnRestoresSelectedNetworkDespitePreviouslyFocusedAncestorChild() {
        lateinit var routeOwner: ControlledLifecycleOwner
        var selections = 0
        var openedNetwork: Int? = null
        var allowContentRestore by mutableStateOf(true)
        var state by mutableStateOf(HomeNetworkRailState(
            network = HOME_NETWORKS.single { it.id == 13 },
            phase = HomeNetworkPhase.READY,
        ))
        compose.runOnUiThread {
            routeOwner = ControlledLifecycleOwner()
            routeOwner.moveTo(Lifecycle.State.RESUMED)
        }
        compose.setContent {
            NuvioTheme {
                val outsideFocus = remember { FocusRequester() }
                val contentFocus = remember { FocusRequester() }
                val rowFocus = remember { FocusRequester() }
                val binding = HomeNetworkRailBinding(
                    state, {}, { id -> if (id != state.network.id) {
                        selections++; state = state.copy(network = HOME_NETWORKS.single { it.id == id })
                    } }, {}, { HomeNetworkPosition() }, { _, _ -> }, {},
                    viewAll = { network ->
                        openedNetwork = network.id
                        // A separate destination owns focus, outside Home's focus restorer.
                        outsideFocus.requestFocus()
                        // Returning chrome may win automatic focus before Home resumes.
                        allowContentRestore = false
                        routeOwner.moveTo(Lifecycle.State.CREATED)
                    },
                )
                val row = addHomeNetworkRow(ModernHomePresentationState(), state,
                    "Popular by network", false, false).rows.list.single()
                Column {
                    Button(onClick = {}, modifier = Modifier.testTag("outside_route").focusRequester(outsideFocus)) {
                        Text("Synthetic destination")
                    }
                    CompositionLocalProvider(LocalLifecycleOwner provides routeOwner) {
                        // Use the real parent policy: the network rail owns restoration to its selected tab.
                        LazyColumn(
                            Modifier.width(640.dp).height(360.dp)
                                .focusRequester(contentFocus)
                                .modernHomeFocusRestorer(networkOwnsFocus = true, fallback = { rowFocus }),
                        ) {
                            item {
                                HomeNetworkRail(
                                    binding, row, rowFocus, isActiveRow = { true }, pendingFocus = { false },
                                    onPendingFocusCleared = {}, onHeaderFocus = {}, onItemFocus = { _, _ -> },
                                    onNavigateToDetail = { _, _, _ -> }, cardWidth = 110.dp, cardHeight = 130.dp,
                                    cornerRadius = 12.dp, landscape = false, showLabels = true, showImdbRatings = false,
                                    canRestoreFocus = allowContentRestore,
                                )
                            }
                        }
                    }
                }
            }
        }
        try {
            // Establish a known focused child after the ancestor's initial fallback entry.
            // The regression assertion below exercises the production return request itself.
            compose.onNodeWithTag("network_tab_13").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            compose.onNodeWithTag("network_tab_13").assertIsSelected().assertIsFocused()
            // A programmatic ancestor fallback must not select its spatial neighbour.
            // Directional user navigation now selects; restoration itself remains idempotent.
            compose.onNodeWithTag("network_tabs").performScrollToIndex(6)
            compose.onNodeWithTag("network_tab_49").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            compose.onNodeWithTag("network_tab_49").assertIsFocused().assertIsNotSelected()
            compose.runOnIdle { assertEquals(0, selections) }

            // Pointer navigation does not first focus the View all button as remote navigation does.
            compose.onNodeWithText("Browse Networks").performTouchInput { click() }
            compose.onNodeWithTag("outside_route").assertIsFocused()
            compose.runOnIdle { assertEquals(13, openedNetwork) }
            compose.runOnIdle { routeOwner.moveTo(Lifecycle.State.STARTED) }
            compose.waitForIdle()
            compose.onNodeWithTag("outside_route").assertIsFocused()

            compose.runOnIdle { routeOwner.moveTo(Lifecycle.State.RESUMED) }
            // Assert the actual destination, not requestFocus's Boolean: redirected focus can return true.
            // Explicit Browse return owns this one restore despite incidental chrome focus.
            compose.onNodeWithTag("network_tab_13").assertIsSelected().assertIsFocused()
            compose.runOnIdle { assertEquals(0, selections) }
        } finally {
            compose.runOnIdle { routeOwner.moveTo(Lifecycle.State.DESTROYED) }
        }
    }

    private class ControlledLifecycleOwner : LifecycleOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
        fun moveTo(state: Lifecycle.State) { registry.currentState = state }
    }
}
