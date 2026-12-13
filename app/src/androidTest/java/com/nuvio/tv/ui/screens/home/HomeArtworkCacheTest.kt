package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.ui.theme.kinnoArtworkInset
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** Real raster comparison across the extended header; foreground controls are separate siblings. */
@RunWith(AndroidJUnit4::class)
class HomeArtworkCacheTest {
    @get:Rule val compose = createComposeRule()
    private val color = mutableStateOf(Color(0xFFE26F37))
    private val active = mutableStateOf(true)
    private val trailer = mutableStateOf(false)
    private val focus = FocusRequester()
    private var clicks = 0

    @Test fun scrollingShelfFadesTheCardsAndKeepsTheUnderlyingPictureContinuous() {
        val scrolling = mutableStateOf(true)
        compose.setContent {
            Box(Modifier.requiredSize(240.dp, 120.dp).background(Color.Cyan).testTag("shelf_edge")) {
                Box(Modifier.offset(y = 32.dp).fillMaxWidth().height(80.dp).clipToBounds()
                    .shelfViewportEdge(true, Color(0xFF172B32)) { scrolling.value }
                    .graphicsLayer {}) {
                    Box(Modifier.align(Alignment.TopCenter).width(140.dp).fillMaxHeight().background(Color.White))
                }
            }
        }
        val node = compose.onNodeWithTag("shelf_edge")
        val frame = node.captureToImage()
        val pixels = frame.toPixelMap()
        val density = pixels.height / 120f
        val edge = (32 * density).toInt()
        val height = (18 * density).toInt()
        for (y in edge - 2 .. edge + height + 2) {
            val gutter = pixels[pixels.width / 10, y]
            assertTrue("No opaque strip may enter the artwork gutter at $y", gutter.red < 0.02f &&
                gutter.green > 0.98f && gutter.blue > 0.98f)
        }
        val x = pixels.width / 2
        assertTrue("Card enters from the visible picture", pixels[x, edge].red < 0.09f)
        assertTrue("Intermediate card opacity is visible", pixels[x, edge + height / 2].red in 0.38f..0.65f)
        assertTrue("The body of the card retains full opacity", pixels[x, edge + height + 2].red > 0.98f)
        for (y in edge until edge + height + 1) {
            assertTrue("The crossing is gradual at $y", abs(pixels[x, y + 1].red - pixels[x, y].red) < 0.12f)
        }
        val dir = java.io.File(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
            .targetContext.cacheDir, "home-shelf-edge-proof").apply { mkdirs() }
        java.io.File(dir, "moving.png").outputStream().use {
            assertTrue(frame.asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
        }
        compose.runOnIdle { scrolling.value = false }
        assertTrue("Settled focus retains the complete card", node.captureToImage().toPixelMap()[x, edge].red > 0.98f)
    }

    @Composable private fun panel(cached: Boolean) {
        val prefix = if (cached) "cached" else "reference"
        Box(Modifier.requiredSize(240.dp, 280.dp).background(Color.Black)
            .clipToBounds().testTag(prefix)) {
            Box(Modifier.fillMaxWidth().height(220.dp).offset(y = 60.dp)
                .kinnoArtworkInset(60.dp)
                .then(if (cached) Modifier.cacheHomeArtwork(active.value) { trailer.value } else Modifier)
                .drawWithCache {
                    val fill = color.value
                    onDrawBehind {
                        drawRect(fill)
                        drawRect(Color.Cyan, size = Size(size.width, 60.dp.toPx()))
                    }
                })
            Box(Modifier.align(Alignment.BottomEnd).size(48.dp)
                .background(Color(0xFF216C31)).testTag(prefix + "_action")
                .then(if (cached) Modifier.focusRequester(focus) else Modifier)
                .clickable { clicks++ })
        }
    }

    private fun render() = compose.setContent {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            panel(false); panel(true)
        }
    }

    private fun comparePixels() {
        val a = compose.onNodeWithTag("reference").captureToImage().toPixelMap()
        val b = compose.onNodeWithTag("cached").captureToImage().toPixelMap()
        assertEquals(a.width, b.width); assertEquals(a.height, b.height)
        for (y in 0 until a.height step 4) for (x in 0 until a.width step 4) {
            val p = a[x, y]; val q = b[x, y]
            assertTrue("Raster differs at ($x,$y): $p / $q",
                abs(p.red-q.red)<0.012f && abs(p.green-q.green)<0.012f &&
                    abs(p.blue-q.blue)<0.012f && abs(p.alpha-q.alpha)<0.012f)
        }
        assertTrue("Artwork must continue behind the header", b[8, 8].green > 0.9f && b[8, 8].blue > 0.9f)
    }

    @Test fun extendedHeaderMatchesAndChangedContentRefreshesTheRaster() {
        render(); comparePixels()
        compose.runOnIdle { color.value = Color(0xFF294DC8) }
        comparePixels()
        val pixels = compose.onNodeWithTag("cached").captureToImage().toPixelMap()
        assertTrue("The previous image must not remain cached", pixels[8, pixels.height/2].blue > 0.7f)
    }

    @Test fun pageAndTrailerTransitionsRetainFreshPixelsAndBounds() {
        render()
        val bounds = compose.onNodeWithTag("cached").fetchSemanticsNode().boundsInRoot
        for ((visible, video, fill) in listOf(
            Triple(false, false, Color(0xFF5745C1)),
            Triple(true, true, Color(0xFF26894A)),
            Triple(true, false, Color(0xFFB84889)),
        )) {
            compose.runOnIdle { active.value = visible; trailer.value = video; color.value = fill }
            comparePixels()
            assertEquals(bounds, compose.onNodeWithTag("cached").fetchSemanticsNode().boundsInRoot)
        }
    }

    @Test fun foregroundFocusAndActionsRemainOutsideTheCachedArtwork() {
        render()
        compose.runOnIdle { focus.requestFocus() }
        compose.onNodeWithTag("cached_action").assertIsFocused()
        val bounds = compose.onNodeWithTag("cached_action").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag("cached_action").performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.runOnIdle { assertEquals(1, clicks); color.value = Color.Magenta; trailer.value = true }
        compose.onNodeWithTag("cached_action").assertIsFocused()
        assertEquals(bounds, compose.onNodeWithTag("cached_action").fetchSemanticsNode().boundsInRoot)
    }
}
