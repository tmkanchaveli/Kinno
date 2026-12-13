package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.input.key.Key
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

/** Actual shared rail with a deliberately deferred owner; no network or playback. */
@RunWith(AndroidJUnit4::class)
class HomeRailDeferredSelectionTest {
    @get:Rule val compose = createComposeRule()
    private var state by mutableStateOf(ready(213))
    private val passive = mutableListOf<Int>()
    private val explicit = mutableListOf<Int>()
    private var opened: String? = null
    private var browsed: Int? = null

    private fun ready(id: Int) = HomeNetworkRailState(
        network = HOME_NETWORKS.single { it.id == id }, phase = HomeNetworkPhase.READY,
        items = listOf(MetaPreview("fixture:$id", ContentType.SERIES, name = "Fixture $id",
            poster = null, posterShape = PosterShape.POSTER, background = null, logo = null,
            description = "Synthetic", releaseInfo = null, imdbRating = null, genres = emptyList())))

    private fun show(deferPublication: Boolean = false, tabs: List<HomeNetwork> = HOME_NETWORKS) {
        compose.setContent {
            NuvioTheme {
                val requester = remember { FocusRequester() }
                val binding = HomeNetworkRailBinding(state, {}, { id ->
                    explicit += id
                    if (!deferPublication) state = ready(id)
                }, {}, { HomeNetworkPosition() }, { _, _ -> }, {}, { browsed = it.id },
                    focusSelect = { passive += it })
                val row = addHomeNetworkRow(ModernHomePresentationState(), state,
                    "Test network", false, false).rows.list.single()
                Column(Modifier.width(640.dp)) {
                    HomeNetworkRail(binding, row, requester, { true }, { false }, {}, {}, { _, _ -> },
                        { id, _, _ -> opened = id }, 110.dp, 165.dp, 12.dp, false, true, false, tabs = tabs)
                    Box(Modifier.width(100.dp).height(48.dp).testTag("after_rail").focusable())
                }
            }
        }
        compose.onNodeWithTag("network_tab_${state.network.id}").assertIsFocused()
    }

    @Test fun downCommitsFocusedFilterAndWaitsForItsPublicationBeforeEnteringPoster() {
        show(deferPublication = true)
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithTag("network_tab_2739").assertIsFocused()
        compose.runOnIdle {
            assertEquals(listOf(2739), passive)
            assertEquals(213, state.network.id)
        }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithTag("network_tab_2739").assertIsFocused()
        compose.runOnIdle {
            assertEquals(listOf(2739), explicit)
            assertEquals(null, opened)
            state = ready(2739)
        }
        compose.onNode(isFocused() and hasAnyAncestor(hasTestTag("network_poster_0")), true).assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals("fixture:2739", opened) }
    }

    @Test fun upCommitsFocusedFilterBeforeBrowseActivation() {
        show(deferPublication = true)
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithText("Browse Networks").assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(listOf(2739), passive)
            assertEquals(listOf(2739), explicit)
            assertEquals(2739, browsed)
        }
    }

    @Test fun keyboardTabCommitsImmediatelyAndDoesNotUsePassivePreview() {
        show()
        compose.onRoot().performKeyInput { pressKey(Key.Tab) }
        compose.onNodeWithTag("network_tab_2739").assertIsFocused().assertIsSelected()
        compose.runOnIdle {
            assertEquals(emptyList<Int>(), passive)
            assertEquals(listOf(2739), explicit)
        }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNode(isFocused() and hasAnyAncestor(hasTestTag("network_poster_0")), true).assertIsFocused()
    }
    private fun enterNewFilterFromUnavailableCommittedCatalog(phase: HomeNetworkPhase) {
        state = ready(213).copy(phase = phase, items = emptyList())
        show()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithTag("network_tab_2739").assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNode(isFocused() and hasAnyAncestor(hasTestTag("network_poster_0")), true).assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(listOf(2739), explicit)
            assertEquals("fixture:2739", opened)
        }
    }

    @Test fun downFromOldEmptyCatalogCommitsAndEntersFocusedFilter() {
        enterNewFilterFromUnavailableCommittedCatalog(HomeNetworkPhase.EMPTY)
    }

    @Test fun downFromOldErrorCatalogCommitsAndEntersFocusedFilter() {
        enterNewFilterFromUnavailableCommittedCatalog(HomeNetworkPhase.ERROR)
    }

    @Test fun tabLeavingLastFilterWaitsForItsCatalogInsteadOfEnteringOldPosters() {
        show(deferPublication = true, tabs = HOME_NETWORKS.take(2))
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithTag("network_tab_2739").assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.Tab) }
        compose.onNodeWithTag("network_tab_2739").assertIsFocused()
        compose.runOnIdle {
            assertEquals(listOf(2739), explicit)
            assertEquals(null, opened)
            state = ready(2739)
        }
        compose.onNode(isFocused() and hasAnyAncestor(hasTestTag("network_poster_0")), true).assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals("fixture:2739", opened) }
    }

    @Test fun reverseTabLeavingFirstFilterBrowsesIntendedFilterBeforePublication() {
        state = ready(2739)
        show(deferPublication = true, tabs = HOME_NETWORKS.take(2))
        compose.onRoot().performKeyInput { pressKey(Key.DirectionLeft) }
        compose.onNodeWithTag("network_tab_213").assertIsFocused()
        compose.onRoot().performKeyInput {
            keyDown(Key.ShiftLeft); pressKey(Key.Tab); keyUp(Key.ShiftLeft)
        }
        compose.onNodeWithText("Browse Networks").assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(listOf(213), explicit); assertEquals(213, browsed) }
    }

    private fun tabCanLeaveCommittedTerminalFilter(phase: HomeNetworkPhase) {
        state = ready(2739).copy(phase = phase, items = emptyList())
        show(tabs = HOME_NETWORKS.take(2))
        compose.onRoot().performKeyInput { pressKey(Key.Tab) }
        compose.onNodeWithTag("network_tab_2739").assertIsNotFocused()
        compose.onAllNodes(isFocused(), useUnmergedTree = true).assertCountEquals(1)
    }
    @Test fun tabLeavesCommittedEmptyFilter() { tabCanLeaveCommittedTerminalFilter(HomeNetworkPhase.EMPTY) }
    @Test fun tabLeavesCommittedErrorFilter() { tabCanLeaveCommittedTerminalFilter(HomeNetworkPhase.ERROR) }
    @Test fun tabLeavesCommittedSetupFilter() { tabCanLeaveCommittedTerminalFilter(HomeNetworkPhase.SETUP) }

    @Test fun downStillEntersExistingPartialErrorResultsWithoutRestartingThem() {
        state = ready(213).copy(phase = HomeNetworkPhase.ERROR)
        show()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNode(isFocused() and hasAnyAncestor(hasTestTag("network_poster_0")), true).assertIsFocused()
        compose.runOnIdle { assertEquals(emptyList<Int>(), explicit) }
    }

    @Test fun browseDownReturnsToExplicitFilterEvenBeforeItsPublication() {
        show(deferPublication = true)
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithText("Browse Networks").assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithTag("network_tab_2739").assertIsFocused()
        compose.runOnIdle { assertEquals(listOf(2739), explicit); state = ready(2739) }
        compose.onNodeWithTag("network_tab_2739").assertIsFocused().assertIsSelected()
    }

}
