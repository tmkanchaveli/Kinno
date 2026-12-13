@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.math.max

/** Tests the actual visible artwork, not only the equally sized Image layout boxes. */
@RunWith(AndroidJUnit4::class)
class HomeReferenceAlignmentTest {
    @get:Rule val compose = createComposeRule()
    @Test fun allServiceArtworkIsCentredAtDefaultText() = alignment(1f, LayoutDirection.Ltr)
    @Test fun allServiceArtworkIsCentredAtLargerText() = alignment(1.3f, LayoutDirection.Ltr)
    @Test fun allServiceArtworkIsCentredAtMaximumText() = alignment(2f, LayoutDirection.Ltr)
    @Test fun allServiceArtworkIsCentredInRtl() = alignment(1.3f, LayoutDirection.Rtl)

    private fun alignment(scale: Float, direction: LayoutDirection) {
        compose.setContent { NuvioTheme {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, scale),
                LocalLayoutDirection provides direction) {
                Column {
                    HomeGenreIconTile(HomeNetwork(99, "Documentary"), false, {}, Modifier.testTag("reference_genre"))
                    LazyRow(Modifier.testTag("reference_services"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(HOME_NETWORKS, key = { it.id }) { service ->
                            HomeNetworkLogoTile(service, false, {}, Modifier.testTag("reference_service_${service.id}"))
                        }
                    }
                }
            }
        } }
        val genre = compose.onNodeWithTag("reference_genre").getUnclippedBoundsInRoot()
        HOME_NETWORKS.forEachIndexed { index, service ->
            compose.onNodeWithTag("reference_services").performScrollToIndex(index)
            val tag = "reference_service_${service.id}"
            val tile = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertEquals("${service.label}: width equals genre", (genre.right - genre.left), (tile.right - tile.left))
            assertEquals("${service.label}: height equals genre", (genre.bottom - genre.top), (tile.bottom - tile.top))
            val artwork = compose.onNodeWithTag("network_logo_${service.id}", useUnmergedTree = true)
            val art = artwork.getUnclippedBoundsInRoot()
            var left = art.left.value; var right = art.right.value
            var top = art.top.value; var bottom = art.bottom.value
            if (service.id in listOf(213, 3353, 4330, 67, 1112)) {
                val text = compose.onNode(hasText(service.label) and hasAnyAncestor(hasTestTag(tag)),
                    useUnmergedTree = true).getUnclippedBoundsInRoot()
                left = minOf(left, text.left.value); right = maxOf(right, text.right.value)
                top = minOf(top, text.top.value); bottom = maxOf(bottom, text.bottom.value)
            }
            assertEquals("${service.label}: complete artwork/label group centred horizontally",
                ((tile.left.value + tile.right.value) / 2f), (left + right) / 2f, 0.6f)
            assertEquals("${service.label}: artwork and name share the centre of the inset visible plate",
                ((tile.top.value + 4f + tile.bottom.value - 12f) / 2f), (top + bottom) / 2f, 0.6f)

            val bitmap = artwork.captureToImage().asAndroidBitmap()
            var inkLeft = bitmap.width; var inkRight = -1
            for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                // Charcoal is below this threshold; bundled white and coloured marks are above it.
                if (maxOf(android.graphics.Color.red(pixel), android.graphics.Color.green(pixel),
                        android.graphics.Color.blue(pixel)) > 130) {
                    inkLeft = minOf(inkLeft, x); inkRight = maxOf(inkRight, x)
                }
            }
            assertTrue("${service.label}: logo has visible ink", inkRight >= inkLeft)
            assertTrue("${service.label}: logo ink is centred inside its own canvas",
                abs((inkLeft + inkRight) / 2f - (bitmap.width - 1) / 2f) <= max(2f, bitmap.width * 0.03f))
        }
    }
}
