package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Production service/genre tiles: shared geometry, complete labels and actual pointer dispatch. */
@RunWith(AndroidJUnit4::class)
class HomeNetworkTabLayoutTest {
    @get:Rule val compose = createComposeRule()
    @Test fun serviceAndGenreTilesMatchAtDefaultText() = assertTiles(1f, LayoutDirection.Ltr)
    @Test fun serviceAndGenreTilesMatchAtLargerText() = assertTiles(1.3f, LayoutDirection.Ltr)
    @Test fun serviceAndGenreTilesMatchAtMaximumText() = assertTiles(2f, LayoutDirection.Ltr)
    @Test fun serviceAndGenreTilesMatchInRtl() = assertTiles(1.3f, LayoutDirection.Rtl)

    private fun assertTiles(scale: Float, direction: LayoutDirection) {
        val clicks = mutableListOf<Int>()
        compose.setContent { NuvioTheme {
            val actualDensity = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(actualDensity, scale),
                LocalLayoutDirection provides direction) {
                Column {
                    HomeNetworkLogoTile(HomeNetwork(4330, "Paramount+"), false, {}, Modifier.testTag("service"))
                    LazyRow(Modifier.testTag("genres"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(HOME_GENRES, key = { it.id }) { genre ->
                            HomeGenreIconTile(HomeNetwork(genre.id, genre.label), false,
                                { clicks += genre.id }, Modifier.testTag("genre_${genre.id}"))
                        }
                    }
                }
            }
        } }
        val service = compose.onNodeWithTag("service").getUnclippedBoundsInRoot()
        HOME_GENRES.forEachIndexed { index, genre ->
            compose.onNodeWithTag("genres").performScrollToIndex(index)
            val tile = compose.onNodeWithTag("genre_${genre.id}").assertHasClickAction().getUnclippedBoundsInRoot()
            assertEquals("${genre.label}: same width as service", (service.right - service.left), (tile.right - tile.left))
            assertEquals("${genre.label}: same height as service", (service.bottom - service.top), (tile.bottom - tile.top))
            val label = compose.onNodeWithTag("genre_label_${genre.id}", useUnmergedTree = true)
            val layouts = mutableListOf<TextLayoutResult>()
            label.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertTrue("${genre.label}: complete text at $scale", layouts.isNotEmpty() && layouts.none { it.hasVisualOverflow })
            val text = label.getUnclippedBoundsInRoot()
            val icon = compose.onNodeWithTag("genre_icon_${genre.id}", useUnmergedTree = true)
                .assertIsDisplayed().getUnclippedBoundsInRoot()
            assertEquals("${genre.label}: icon and label vertically centred", ((icon.top.value + icon.bottom.value) / 2f), ((text.top.value + text.bottom.value) / 2f), 0.5f)
            assertEquals("${genre.label}: group optically centred", ((tile.left.value + tile.right.value) / 2f),
                (minOf(icon.left.value, text.left.value) + maxOf(icon.right.value, text.right.value)) / 2f, 0.5f)
            assertTrue(text.left >= tile.left && text.right <= tile.right && text.top >= tile.top && text.bottom <= tile.bottom)
        }
        compose.runOnIdle { assertTrue("Scrolling does not activate a tile", clicks.isEmpty()) }
        compose.onNodeWithTag("genres").performScrollToIndex(HOME_GENRES.indexOfFirst { it.id == 99 })
        compose.onNodeWithTag("genre_99").performTouchInput { click() }
        compose.runOnIdle { assertEquals(listOf(99), clicks) }
    }
}
