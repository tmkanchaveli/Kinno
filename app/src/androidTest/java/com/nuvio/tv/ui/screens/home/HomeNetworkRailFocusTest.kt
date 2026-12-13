package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real focus/scroll behavior with synthetic metadata; never contacts TMDB. */
@RunWith(AndroidJUnit4::class)
class HomeNetworkRailFocusTest {
    @get:Rule val compose = createComposeRule()

    @Test fun remoteOverflowThenViewAllDownRestoresSelectedTabAndPosterUpReturnsToIt() {
        var selections = 0
        var state by mutableStateOf(HomeNetworkRailState(
            phase = HomeNetworkPhase.READY,
            items = listOf(MetaPreview(
                "tmdb:123", ContentType.SERIES, name = "Synthetic fixture",
                poster = null, posterShape = PosterShape.POSTER,
                background = null, logo = null, description = "Test fixture",
                releaseInfo = null, imdbRating = null, genres = emptyList()
            ))
        ))
        compose.setContent {
            NuvioTheme {
                val rowFocus = remember { FocusRequester() }
                val binding = HomeNetworkRailBinding(
                    state, {}, { id -> if (id != state.network.id) {
                        selections++; state = state.copy(network = HOME_NETWORKS.single { it.id == id })
                    } }, {}, { HomeNetworkPosition() }, { _, _ -> }, {}, {}
                )
                val row = addHomeNetworkRow(ModernHomePresentationState(), state,
                    "Popular by network", false, false).rows.list.single()
                // The narrow fixture guarantees tab overflow on both phone and TV emulators.
                val header = remember { FocusRequester() }
                Column(Modifier.width(640.dp).onKeyEvent { event ->
                    event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp && header.requestFocus()
                }) {
                    Box(Modifier.size(24.dp).testTag("top_navigation").focusRequester(header).focusable())
                    HomeNetworkRail(
                        binding, row, rowFocus, isActiveRow = { true }, pendingFocus = { false },
                        onPendingFocusCleared = {}, onHeaderFocus = {}, onItemFocus = { _, _ -> },
                        onNavigateToDetail = { _, _, _ -> }, cardWidth = 110.dp, cardHeight = 165.dp,
                        cornerRadius = 12.dp, landscape = false, showLabels = true, showImdbRatings = false
                    )
                }
            }
        }
        compose.onNodeWithTag("network_tab_213").assertIsFocused()
        repeat(10) {
            compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
            compose.waitForIdle()
        }
        compose.runOnIdle { assertEquals(10, selections) }
        compose.onNodeWithTag("network_tab_213").assertDoesNotExist()

        compose.onNodeWithText("Browse Networks").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.onNodeWithText("Browse Networks").assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithTag("network_tab_88").assertIsSelected().assertIsFocused()
        val tabBounds = compose.onNodeWithTag("network_tab_88").getUnclippedBoundsInRoot()
        val railBounds = compose.onNodeWithTag("network_tabs").getUnclippedBoundsInRoot()
        org.junit.Assert.assertTrue("Focused network stays fully visible after overflow",
            tabBounds.left >= railBounds.left && tabBounds.right <= railBounds.right)


        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNode(isFocused() and hasAnyAncestor(hasTestTag("network_poster_0")), useUnmergedTree = true).assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithTag("network_tab_88").assertIsSelected().assertIsFocused()
        compose.runOnIdle { assertEquals(10, selections) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithText("Browse Networks").assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithTag("top_navigation").assertIsFocused()
    }
}
