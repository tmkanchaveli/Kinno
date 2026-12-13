package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic UI fixtures only: these tests never configure or contact TMDB. */
@RunWith(AndroidJUnit4::class)
class HomeNetworkRailTest {
    @get:Rule val compose = createComposeRule()
    private val state = mutableStateOf(HomeNetworkRailState(phase = HomeNetworkPhase.SETUP))
    private val selections = mutableListOf<Int>()
    private var settingsClicks = 0
    private var detailId: String? = null

    private fun showRail() {
        compose.setContent {
            NuvioTheme {
                val current = state.value
                val binding = HomeNetworkRailBinding(current, {}, { id ->
                    if (id != state.value.network.id) {
                        selections += id
                        state.value = state.value.copy(network = HOME_NETWORKS.first { it.id == id })
                    }
                }, {}, { HomeNetworkPosition() }, { _, _ -> }, { settingsClicks++ }, {})
                val row = addHomeNetworkRow(ModernHomePresentationState(), current, "Popular by network", false, true).rows.list.single()
                Box(Modifier.fillMaxSize().background(NuvioTheme.colors.Background)) {
                    HomeNetworkRail(binding, row, FocusRequester(), isActiveRow = { true },
                        pendingFocus = { false }, onPendingFocusCleared = {}, onHeaderFocus = {},
                        onItemFocus = { _, _ -> }, onNavigateToDetail = { id, _, _ -> detailId = id },
                        cardWidth = 110.dp, cardHeight = 165.dp, cornerRadius = 12.dp,
                        landscape = false, showLabels = true)
                }
            }
        }
    }

    @Test fun movingFocusSelectsWithoutRemoteActivationAndOkDoesNotDuplicateIt() {
        showRail()
        compose.onNodeWithTag("network_tab_213").assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithTag("network_tab_2739").assertIsFocused()
        compose.runOnIdle { assertEquals(listOf(2739), selections) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(listOf(2739), selections) }
        compose.onNodeWithTag("network_tab_2739").assertIsSelected()
    }

    @Test fun touchSelectsOnceAndSetupActionWorks() {
        showRail()
        compose.onNodeWithTag("network_tab_2739").performTouchInput { click() }
        compose.runOnIdle { assertEquals(listOf(2739), selections) }
        compose.onNodeWithText("Set up TMDB").performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, settingsClicks) }
    }

    @Test fun keyboardTabAndReverseTabSelectBeforeEnteringPosters() {
        state.value = HomeNetworkRailState(phase = HomeNetworkPhase.READY, items = listOf(fixture()))
        showRail()
        compose.onRoot().performKeyInput { pressKey(Key.Tab) }
        compose.onNodeWithTag("network_tab_2739").assertIsSelected().assertIsFocused()
        compose.onRoot().performKeyInput {
            keyDown(Key.ShiftLeft); pressKey(Key.Tab); keyUp(Key.ShiftLeft)
        }
        compose.onNodeWithTag("network_tab_213").assertIsSelected().assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.Tab) }
        compose.onNodeWithTag("network_tab_2739").assertIsSelected().assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNode(isFocused() and hasAnyAncestor(hasTestTag("network_poster_0")), useUnmergedTree = true)
            .assertIsFocused()
        compose.runOnIdle { assertEquals(listOf(2739, 213, 2739), selections) }
    }

    @Test fun allRequestStatesKeepPosterAreaHeight() {
        showRail()
        val original = compose.onNodeWithTag("network_poster_area").fetchSemanticsNode().boundsInRoot
        for (phase in listOf(HomeNetworkPhase.LOADING, HomeNetworkPhase.EMPTY, HomeNetworkPhase.ERROR, HomeNetworkPhase.READY)) {
            compose.runOnIdle { state.value = state.value.copy(phase = phase, items = if (phase == HomeNetworkPhase.READY) listOf(fixture()) else emptyList()) }
            val bounds = compose.onNodeWithTag("network_poster_area").fetchSemanticsNode().boundsInRoot
            assertEquals(original.height, bounds.height, 0.1f)
            assertEquals(original.top, bounds.top, 0.1f)
        }
    }

    @Test fun loadedPosterOpensDetailAndUpReturnsToSelectedTab() {
        state.value = HomeNetworkRailState(phase = HomeNetworkPhase.READY, items = listOf(fixture()))
        showRail()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals("tmdb:123", detailId) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithTag("network_tab_213").assertIsFocused()
    }

    private fun fixture() = MetaPreview("tmdb:123", ContentType.SERIES, name = "Synthetic network fixture",
        poster = null, posterShape = PosterShape.POSTER, background = null, logo = null,
        description = "Synthetic test data", releaseInfo = "2026", imdbRating = null, genres = emptyList())
}
