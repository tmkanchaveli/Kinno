package com.nuvio.tv.ui.screens.home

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

/** Synthetic profile-safe data only; no TMDB key or network requests. */
@RunWith(AndroidJUnit4::class)
class HomeGenreRailTest {
    @get:Rule val compose = createComposeRule()
    private val state = mutableStateOf(HomeGenreRailState(phase = HomeGenrePhase.READY, items = listOf(item("old"))))
    private val selections = mutableListOf<Int>()
    private var detail: Pair<String, String>? = null
    private var browsed: Int? = null
    private fun item(id: String) = MetaPreview(id, ContentType.SERIES, name = "Fixture $id", poster = null,
        posterShape = PosterShape.POSTER, background = null, logo = null, description = null,
        releaseInfo = "2020", imdbRating = null, genres = emptyList())

    private fun show() {
        compose.setContent {
            NuvioTheme {
                val current = state.value
                val select: (Int) -> Unit = { id ->
                    if (id != state.value.genre.id) {
                        selections += id
                        state.value = state.value.copy(genre = HOME_GENRES.first { it.id == id },
                            phase = HomeGenrePhase.LOADING, items = emptyList())
                    }
                }
                val binding = HomeGenreRailBinding(current, {}, select, {}, { HomeNetworkPosition() }, { _, _ -> }, {},
                    focusSelect = select, viewAll = { browsed = it.id })
                val row = addHomeGenreRow(ModernHomePresentationState(), current, "Browse by genre", false, false).rows.list.single()
                Box(Modifier.fillMaxSize()) {
                    HomeNetworkRail(binding.asTabRailBinding(), row, FocusRequester(), { true }, { false }, {}, {}, { _, _ -> },
                        { id, type, _ -> detail = id to type }, 110.dp, 165.dp, 12.dp, false, true,
                        tabs = HOME_GENRE_TABS, title = "Browse by genre", tagPrefix = "genre",
                        activateOnComposition = false, browseActionLabel = "Browse Genres")
                }
            }
        }
    }

    @Test fun arrowSelectsGenreAndDownWaitsForNewResultsInsteadOfEnteringOldPosters() {
        show()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithTag("genre_tab_12").assertIsSelected().assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithTag("genre_poster_0").assertDoesNotExist()
        compose.runOnIdle { state.value = state.value.copy(phase = HomeGenrePhase.READY, items = listOf(item("new"))) }
        // ContentCard's tag belongs to its layout; its interactive child owns focus.
        compose.onNode(isFocused() and hasAnyAncestor(hasTestTag("genre_poster_0")), useUnmergedTree = true)
            .assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals("new" to "series", detail); assertEquals(listOf(12), selections) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithTag("genre_tab_12").assertIsFocused()
    }

    @Test fun pointerSelectionAndBrowseUseTheActualSelectedGenreOnce() {
        show()
        compose.onNodeWithTag("genre_tab_35").performTouchInput { click() }
        compose.runOnIdle { assertEquals(listOf(35), selections) }
        compose.onNodeWithText("Browse Genres").performTouchInput { click() }
        compose.runOnIdle { assertEquals(35, browsed) }
    }
}
