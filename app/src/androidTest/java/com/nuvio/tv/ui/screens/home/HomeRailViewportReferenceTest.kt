package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.focusable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeRailViewportReferenceTest {
    @get:Rule val compose = createComposeRule()
    @Test fun servicesUseFullPosterTrailingEdgeAndBrowseReplacesHeading() = check(1f, LayoutDirection.Ltr, false)
    @Test fun genresKeepTheSameTrailingViewportAtLargeText() = check(2f, LayoutDirection.Ltr, true)
    @Test fun rtlUsesFullPosterTrailingEdge() = check(1.3f, LayoutDirection.Rtl, false)

    @Test fun bothDiscoveryCataloguesStayVisibleWithFocusOnWatchingOrEitherShelf() {
        val opened = mutableListOf<String>()
        compose.setContent { NuvioTheme {
            val active = remember { mutableStateOf("") }
            val watching = remember { FocusRequester() }
            val input = LocalInputModeManager.current
            Column(Modifier.width(960.dp)) {
                Box(Modifier.size(120.dp, 60.dp).focusRequester(watching).focusable())
                for ((prefix, tabs) in listOf("network" to HOME_NETWORKS, "genre" to HOME_GENRE_TABS)) {
                    val item = MetaPreview("fixture:$prefix", ContentType.MOVIE, name = "Fixture $prefix", poster = null,
                        posterShape = PosterShape.POSTER, background = null, logo = null, description = null,
                        releaseInfo = null, imdbRating = null, genres = emptyList())
                    val state = HomeNetworkRailState(tabs.first(), HomeNetworkPhase.READY, listOf(item))
                    val binding = HomeNetworkRailBinding(state, {}, {}, {}, { HomeNetworkPosition() },
                        { _, _ -> }, {}, {}, tabs = tabs)
                    val row = addHomeNetworkRow(ModernHomePresentationState(), state, prefix, true, false).rows.list.single()
                    HomeNetworkRail(binding, row, remember { FocusRequester() }, { active.value == prefix },
                        { false }, {}, { active.value = prefix }, { _, _ -> }, { id, _, _ -> opened += id },
                        90.dp, 50.dp, 7.dp, true, false, tabs = tabs, tagPrefix = prefix,
                        browseActionLabel = if (prefix == "network") "Browse Networks" else "Browse Genres",
                        canRestoreFocus = false)
                }
            }
            LaunchedEffect(Unit) {
                input.requestInputMode(InputMode.Keyboard)
                watching.requestFocus()
            }
        } }
        for ((prefix, tabs) in listOf("network" to HOME_NETWORKS, "genre" to HOME_GENRE_TABS)) {
            val results = compose.onNodeWithTag("${prefix}_poster_area").assertIsDisplayed().getUnclippedBoundsInRoot()
            compose.onNodeWithTag("${prefix}_poster_0").assertIsDisplayed()
            val rail = compose.onNodeWithTag("${prefix}_tabs").getUnclippedBoundsInRoot()
            assertTrue("The $prefix results immediately follow their selector", results.top >= rail.bottom)
            for (entry in tabs.take(6)) {
                val tile = compose.onNodeWithTag("${prefix}_tab_${entry.id}").assertIsDisplayed()
                    .assertHeightIsAtLeast(48.dp).getUnclippedBoundsInRoot()
                assertTrue("All six $prefix choices fit", tile.left >= rail.left && tile.right <= rail.right)
            }
        }
        for ((prefix, first) in listOf("network" to HOME_NETWORKS.first(), "genre" to HOME_GENRE_TABS.first())) {
            val tile = compose.onNodeWithTag("${prefix}_tab_${first.id}")
            tile.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            tile.assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
            compose.onNode(isFocused() and hasAnyAncestor(hasTestTag("${prefix}_poster_0")), true)
                .performKeyInput { pressKey(Key.DirectionCenter) }
            assertTrue("The real $prefix result opens", "fixture:$prefix" in opened)
            compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
            tile.assertIsFocused()
        }
        compose.onNodeWithTag("network_poster_0").assertIsDisplayed()
        compose.onNodeWithTag("genre_poster_0").assertIsDisplayed()
    }

    private fun check(scale: Float, direction: LayoutDirection, genre: Boolean) {
        val prefix = if (genre) "genre" else "network"
        val label = if (genre) "Browse Genres" else "Browse Networks"
        compose.setContent { NuvioTheme {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, scale), LocalLayoutDirection provides direction) {
                val tabs = if (genre) HOME_GENRE_TABS else HOME_NETWORKS
                val state = HomeNetworkRailState(network = tabs.first(), phase = HomeNetworkPhase.EMPTY)
                val binding = HomeNetworkRailBinding(state, {}, {}, {}, { HomeNetworkPosition() }, { _, _ -> }, {}, {}, tabs = tabs)
                val row = addHomeNetworkRow(ModernHomePresentationState(), state, "Removed heading", false, false).rows.list.single()
                Box(Modifier.width(700.dp).height(420.dp)) {
                    HomeNetworkRail(binding, row, FocusRequester(), { true }, { false }, {}, {}, { _, _ -> }, { _, _, _ -> },
                        110.dp, 165.dp, 12.dp, false, true, canRestoreFocus = false,
                        tabs = tabs, title = "Removed heading", tagPrefix = prefix, browseActionLabel = label)
                }
            }
        } }
        compose.onNodeWithText("Removed heading").assertDoesNotExist()
        val browse = compose.onNodeWithText(label).assertHasClickAction().getUnclippedBoundsInRoot()
        val tabs = compose.onNodeWithTag("${prefix}_tabs").getUnclippedBoundsInRoot()
        val posters = compose.onNodeWithTag("${prefix}_poster_area").getUnclippedBoundsInRoot()
        if (direction == LayoutDirection.Ltr) {
            assertEquals("Six-column shelf has a trailing safe margin", posters.right - 50.dp, tabs.right)
            assertEquals("Browse occupies heading origin", 50.dp, browse.left)
        } else {
            assertEquals("Six-column shelf has a trailing RTL safe margin", posters.left + 50.dp, tabs.left)
            assertEquals("Browse occupies RTL heading origin", 650.dp, browse.right)
        }
    }
}
