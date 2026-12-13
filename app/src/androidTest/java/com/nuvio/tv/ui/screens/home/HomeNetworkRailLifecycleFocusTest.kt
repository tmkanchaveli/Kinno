package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Keeps the rail composed like a retained route; no provider or navigation traffic. */
@RunWith(AndroidJUnit4::class)
class HomeNetworkRailLifecycleFocusTest {
    @get:Rule val compose = createComposeRule()

    @Test fun retainedRouteRestoresOffscreenSelectionOnlyAfterResume() {
        lateinit var owner: ControlledLifecycleOwner
        var selections = 0
        var activations = 0
        var deactivations = 0
        var state by mutableStateOf(HomeNetworkRailState(
            network = HOME_NETWORKS.single { it.id == 13 },
            phase = HomeNetworkPhase.READY,
        ))
        compose.runOnUiThread {
            owner = ControlledLifecycleOwner()
            owner.moveTo(Lifecycle.State.RESUMED)
        }
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                NuvioTheme {
                    val rowFocus = remember { FocusRequester() }
                    val binding = HomeNetworkRailBinding(
                        state, { activations++ }, { id -> if (id != state.network.id) {
                            selections++; state = state.copy(network = HOME_NETWORKS.single { it.id == id })
                        } }, {}, { HomeNetworkPosition() }, { _, _ -> }, {}, {},
                        deactivate = { deactivations++ },
                    )
                    val row = addHomeNetworkRow(ModernHomePresentationState(), state,
                        "Popular by network", false, false).rows.list.single()
                    Box(Modifier.width(640.dp)) {
                        HomeNetworkRail(
                            binding, row, rowFocus, isActiveRow = { true }, pendingFocus = { false },
                            onPendingFocusCleared = {}, onHeaderFocus = {}, onItemFocus = { _, _ -> },
                            onNavigateToDetail = { _, _, _ -> }, cardWidth = 110.dp, cardHeight = 165.dp,
                            cornerRadius = 12.dp, landscape = false, showLabels = true, showImdbRatings = false,
                        )
                    }
                }
            }
        }
        try {
            compose.onNodeWithTag("network_tab_13").assertIsSelected().assertIsFocused()
            // Simulate a spatial restoration target without a user directional-selection event.
            compose.onNodeWithTag("network_tabs").performScrollToIndex(4)
            compose.onNodeWithTag("network_tab_3353").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            compose.onNodeWithTag("network_tab_13").assertDoesNotExist()
            compose.runOnIdle {
                assertEquals(0, selections)
                assertEquals(1, activations)
            }

            // Navigation can retain composition while lowering its owner to CREATED.
            compose.runOnIdle { owner.moveTo(Lifecycle.State.CREATED) }
            compose.waitForIdle()
            compose.onNodeWithTag("network_tab_13").assertDoesNotExist()
            compose.runOnIdle { assertEquals(1, deactivations) }
            // STARTED is the incoming transition, before the destination owns focus.
            compose.runOnIdle { owner.moveTo(Lifecycle.State.STARTED) }
            compose.waitForIdle()
            compose.onNodeWithTag("network_tab_13").assertDoesNotExist()
            compose.runOnIdle { assertEquals(1, deactivations); assertEquals(1, activations) }

            compose.runOnIdle { owner.moveTo(Lifecycle.State.RESUMED) }
            compose.onNodeWithTag("network_tab_13").assertIsSelected().assertIsFocused()
            compose.runOnIdle {
                assertEquals(0, selections)
                assertEquals(2, activations)
                assertEquals(1, deactivations)
            }
        } finally {
            compose.runOnIdle { owner.moveTo(Lifecycle.State.DESTROYED) }
        }
    }

    private class ControlledLifecycleOwner : LifecycleOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
        fun moveTo(state: Lifecycle.State) { registry.currentState = state }
    }
}
