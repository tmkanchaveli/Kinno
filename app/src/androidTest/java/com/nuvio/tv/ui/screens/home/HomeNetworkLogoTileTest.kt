@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.home

import android.graphics.Color
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.semantics.SemanticsActions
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

/** Isolated synthetic tiles; no provider calls, profile changes or playback. */
@RunWith(AndroidJUnit4::class)
class HomeNetworkLogoTileTest {
    @get:Rule val compose = createComposeRule()

    @Test fun selectedNetworkStaysQuietWhileOnlyCurrentFocusGetsTheStrongRing() {
        val first = FocusRequester()
        val second = FocusRequester()
        lateinit var input: InputModeManager
        compose.setContent { NuvioTheme {
            input = LocalInputModeManager.current
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HomeNetworkLogoTile(HomeNetwork(213, "Netflix"), true, {},
                    Modifier.testTag("netflix").focusRequester(first))
                HomeNetworkLogoTile(HomeNetwork(2739, "Disney+"), false, {},
                    Modifier.testTag("disney").focusRequester(second))
            }
        } }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); first.requestFocus() }
        compose.onNodeWithTag("netflix").assertIsFocused().assertIsSelected()
        val before = compose.onNodeWithTag("netflix").getUnclippedBoundsInRoot()
        compose.runOnIdle { second.requestFocus() }
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithTag("disney").assertIsFocused().assertIsNotSelected()
        compose.onNodeWithTag("disney").assertContentDescriptionEquals("Disney+")
        compose.onNodeWithTag("netflix").assertIsSelected()
        assertEquals(before, compose.onNodeWithTag("netflix").getUnclippedBoundsInRoot())
        assertEquals(0, ivoryEdgePixels("netflix"))
        assertTrue("Only the focused tile has the ivory outline", ivoryEdgePixels("disney") > 20)
        val selected = compose.onNodeWithTag("netflix").captureToImage().asAndroidBitmap()
        val bodyColor = selected.getPixel(selected.width / 12, selected.height / 2)
        assertTrue("The selected network keeps the same blue-grey material", Color.blue(bodyColor) > Color.red(bodyColor))
        val marker = Color.rgb(255, 173, 82)
        assertTrue("A small amber mark identifies the selected network after focus leaves",
            (selected.height / 2 until selected.height).any { selected.getPixel(selected.width / 2, it) == marker })
        compose.onNodeWithTag("netflix").assertWidthIsEqualTo(136.dp).assertHeightIsEqualTo(48.dp)
    }

    @Test fun unknownNetworkKeepsReadableNameAndDisabledTileDoesNotActivate() {
        val clicks = mutableIntStateOf(0)
        compose.setContent { NuvioTheme {
            HomeNetworkLogoTile(HomeNetwork(-1, "Future Network"), false, { clicks.intValue++ },
                Modifier.testTag("fallback"), enabled = false)
        } }
        compose.onNodeWithTag("fallback").assertIsNotEnabled().assertTextContains("Future Network")
        compose.onNodeWithTag("fallback").performTouchInput { click() }
        compose.runOnIdle { assertEquals(0, clicks.intValue) }
    }

    @Test fun everyConfiguredNetworkHasBundledVisibleArtwork() {
        compose.setContent { NuvioTheme {
            LazyRow(Modifier.testTag("logos"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(HOME_NETWORKS, key = { it.id }) { network ->
                    HomeNetworkLogoTile(network, false, {})
                }
            }
        } }
        HOME_NETWORKS.forEachIndexed { index, network ->
            compose.onNodeWithTag("logos").performScrollToIndex(index)
            val bitmap = compose.onNodeWithTag("network_logo_${network.id}", useUnmergedTree = true)
                .assertIsDisplayed().captureToImage().asAndroidBitmap()
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            assertTrue("Configured network ${network.id} must draw visible logo pixels",
                pixels.count { Color.red(it) > 130 || Color.green(it) > 130 || Color.blue(it) > 130 } > 10)
        }
    }

    private fun ivoryEdgePixels(tag: String): Int {
        val bitmap = compose.onNodeWithTag(tag).captureToImage().asAndroidBitmap()
        // Use the straight top edge; rounded corners can include the host background
        // and tall provider artwork can extend into the area's lower rows.
        val bandHeight = (bitmap.height / 20).coerceAtLeast(1)
        val bandWidth = (bitmap.width / 2).coerceAtLeast(1)
        val pixels = IntArray(bandWidth * bandHeight)
        val plateTop = (bitmap.height * 4 / 48)
        bitmap.getPixels(pixels, 0, bandWidth, bitmap.width / 4, plateTop, bandWidth, bandHeight)
        return pixels.count { Color.red(it) in 238..250 && Color.green(it) in 233..245 && Color.blue(it) in 222..234 }
    }

    @Test fun defaultTextKeepsFullNetworkNamesAndBrandArtwork() = assertLargeText(1f, LayoutDirection.Ltr)

    @Test fun largerTextKeepsFullNetworkNamesAndBrandArtwork() = assertLargeText(1.3f, LayoutDirection.Ltr)

    @Test fun largerRtlTextKeepsFullNetworkNamesAndBrandArtwork() = assertLargeText(1.3f, LayoutDirection.Rtl)

    @Test fun maximumTextKeepsFullNetworkNamesAndBrandArtwork() = assertLargeText(2f, LayoutDirection.Ltr)

    private fun assertLargeText(fontScale: Float, direction: LayoutDirection) {
        compose.setContent { NuvioTheme {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale),
                LocalLayoutDirection provides direction) {
                LazyRow(Modifier.testTag("large_logos"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(HOME_NETWORKS, key = { it.id }) { network ->
                        HomeNetworkLogoTile(network, false, {}, Modifier.testTag("large_tile_${network.id}"))
                    }
                }
            }
        } }
        HOME_NETWORKS.forEachIndexed { index, network ->
            compose.onNodeWithTag("large_logos").performScrollToIndex(index)
            val tile = compose.onNodeWithTag("large_tile_${network.id}").assertIsDisplayed()
                .assertHeightIsAtLeast(40.dp).getUnclippedBoundsInRoot()
            val image = compose.onNodeWithTag("network_logo_${network.id}", useUnmergedTree = true)
                .assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("${network.id}: brand artwork remains inside the control", image.left >= tile.left &&
                image.right <= tile.right && image.top >= tile.top && image.bottom <= tile.bottom)
            if (network.id in listOf(213, 3353, 4330, 67, 1112)) {
                val label = compose.onNode(hasText(network.label) and
                    hasAnyAncestor(hasTestTag("large_tile_${network.id}")), useUnmergedTree = true)
                val layouts = mutableListOf<TextLayoutResult>()
                label.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                assertTrue("${network.label}: larger text must be complete at $fontScale; " +
                    layouts.joinToString { "size=${it.size}, lines=${it.lineCount}, widthOverflow=${it.didOverflowWidth}, heightOverflow=${it.didOverflowHeight}" },
                    layouts.isNotEmpty() &&
                    layouts.all { !it.hasVisualOverflow && !it.isLineEllipsized(0) && it.lineCount == 1 })
                val bounds = label.getUnclippedBoundsInRoot()
                assertTrue("${network.label}: label is inside the control", bounds.left >= tile.left &&
                    bounds.right <= tile.right && bounds.top >= tile.top && bounds.bottom <= tile.bottom)
            }
        }
    }
}
