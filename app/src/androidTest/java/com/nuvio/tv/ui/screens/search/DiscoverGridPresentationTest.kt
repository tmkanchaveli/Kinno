package com.nuvio.tv.ui.screens.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.ui.components.GridContentCard
import com.nuvio.tv.ui.components.LocalLandscapePosterMode
import com.nuvio.tv.ui.components.PosterCardStyle
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DiscoverGridPresentationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun standardLandscapeKeepsTheFullArtworkWidthOfExistingGridCells() {
        val style = PosterCardStyle(width = 126.dp, height = 189.dp)
        fun movies(prefix: String) = List(4) { index ->
            MetaPreview(
                id = "$prefix-$index", type = ContentType.MOVIE, name = "$prefix $index", poster = null,
                posterShape = PosterShape.POSTER, background = null, logo = null, description = null,
                releaseInfo = null, imdbRating = null, genres = emptyList(),
                landscapePoster = "android.resource://android/${android.R.drawable.ic_menu_gallery}"
            )
        }
        val original = movies("Reference")
        val discover = movies("Discover")
        val first = FocusRequester()
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, 1f), LocalLandscapePosterMode provides true
            ) {
                NuvioTheme {
                    Column {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = style.height), modifier = Modifier.size(864.dp, 145.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(original) { movie ->
                                GridContentCard(movie, {}, Modifier.width(style.width), posterCardStyle = style)
                            }
                        }
                        Box(Modifier.size(864.dp, 145.dp)) {
                            DiscoverGrid(
                                items = discover, viewportHeight = 145.dp, posterCardStyle = style,
                                focusResults = false, firstItemFocusRequester = first, focusedItemIndex = 0,
                                shouldRestoreFocusedItem = false, onRestoreFocusedItemHandled = {}, onItemFocused = {},
                                pendingCount = 0, canLoadMore = false, isLoadingMore = false,
                                onLoadMore = {}, onItemClick = { _, _ -> }
                            )
                        }
                    }
                }
            }
        }
        fun width(name: String) = compose.onNodeWithContentDescription(name).getUnclippedBoundsInRoot().let { it.right - it.left }
        assertEquals(width("Reference 0"), width("Discover 0"))
    }

    @Test fun largeTextFitsFourPostersAndWrappedTitlesThenRestoresAnOffscreenChoice() {
        val scale = mutableStateOf(1f)
        val restore = mutableStateOf(false)
        lateinit var inputMode: InputModeManager
        val titles = List(32) { if (it == 1) "The Mosquito Bowl" else "Movie $it" }
        val movies = titles.mapIndexed { index, name ->
            MetaPreview(
                id = "movie-$index", type = ContentType.MOVIE, name = name, poster = null,
                posterShape = PosterShape.POSTER, background = null, logo = null, description = null,
                releaseInfo = null, imdbRating = null, genres = emptyList()
            )
        }
        val first = FocusRequester()
        var selected = -1
        compose.setContent {
            inputMode = LocalInputModeManager.current
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, scale.value)) {
                NuvioTheme {
                    Box(Modifier.size(864.dp, 330.dp).testTag("grid_bounds")) {
                        DiscoverGrid(
                            items = movies, viewportHeight = 330.dp, posterCardStyle = PosterCardStyle(width = 126.dp),
                            focusResults = false, firstItemFocusRequester = first, focusedItemIndex = 25,
                            shouldRestoreFocusedItem = restore.value, onRestoreFocusedItemHandled = { restore.value = false },
                            onItemFocused = { selected = it }, pendingCount = 0, canLoadMore = false,
                            isLoadingMore = false, onLoadMore = {}, onItemClick = { _, _ -> }
                        )
                    }
                }
            }
        }

        fun card(index: Int) = compose.onNodeWithContentDescription(titles[index])
        val standardWidth = card(0).getUnclippedBoundsInRoot().let { it.right - it.left }
        assertEquals(card(0).getUnclippedBoundsInRoot().top, card(5).getUnclippedBoundsInRoot().top)
        for (fontScale in listOf(1.5f, 2f)) {
            compose.runOnIdle { scale.value = fontScale }
            val firstBounds = card(0).getUnclippedBoundsInRoot()
            val lastBounds = card(3).getUnclippedBoundsInRoot()
            assertEquals(firstBounds.top, lastBounds.top)
            assertTrue(firstBounds.right - firstBounds.left > standardWidth)
            val viewport = compose.onNodeWithTag("grid_bounds").getUnclippedBoundsInRoot()
            // A precomposed fifth poster can have empty clipped bounds. Measure the pitch
            // of two fully visible neighbours in the same row instead.
            val pitch = card(1).getUnclippedBoundsInRoot().left - firstBounds.left
            val columns = ((viewport.right - viewport.left) / pitch).roundToInt()
            assertEquals("Columns at font scale $fontScale with pitch $pitch", 4, columns)
            // Missing artwork has its own title inside the focusable poster.
            val label = compose.onNode(hasText(titles[1]) and !hasAnyAncestor(hasClickAction()), useUnmergedTree = true)
            val layouts = mutableListOf<TextLayoutResult>()
            label.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            assertFalse(layout.hasVisualOverflow)
            assertEquals(TextAlign.Center, layout.layoutInput.style.textAlign)
            val title = label.getUnclippedBoundsInRoot()
            val poster = card(1).getUnclippedBoundsInRoot()
            assertTrue(title.top >= poster.bottom + 3.dp)
            assertTrue("Bottom gap at $fontScale: ${viewport.bottom - title.bottom}", title.bottom <= viewport.bottom - 2.dp)
            assertTrue(title.left >= firstBounds.right && title.right <= card(2).getUnclippedBoundsInRoot().left)
            assertTrue(kotlin.math.abs((title.left + title.right - poster.left - poster.right).value) <= 2f)
            if (fontScale == 2f) assertEquals(2, layout.lineCount)
        }
        compose.runOnIdle {
            inputMode.requestInputMode(InputMode.Keyboard)
            restore.value = true
        }
        compose.waitUntil(5_000) { selected == 25 && !restore.value }
        card(25).assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        card(26).assertIsFocused()
    }
}
