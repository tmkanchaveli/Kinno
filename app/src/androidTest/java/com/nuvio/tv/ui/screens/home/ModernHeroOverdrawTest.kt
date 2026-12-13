package com.nuvio.tv.ui.screens.home

import android.os.Build
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.math.roundToInt
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** GPU-rendered comparison with the unchanged reference; no network or real media playback. */
@RunWith(AndroidJUnit4::class)
class ModernHeroOverdrawTest {
    @get:Rule val compose = createComposeRule()

    @Test fun opaqueFractionalAndClampedBoundariesMatchLegacyLtr() =
        compareScenario(Color(0xFF0C1117), LayoutDirection.Ltr, fullWidth = false)

    @Test fun opaqueFractionalAndClampedBoundariesMatchLegacyRtlFullWidth() =
        compareScenario(Color(0xFF0C1117), LayoutDirection.Rtl, fullWidth = true)

    @Test fun translucentGroundKeepsLegacyDoubleCompositingAndUnclippedMedia() =
        compareScenario(Color(0xFF0C1117).copy(alpha = 0.55f), LayoutDirection.Rtl, fullWidth = true)

    @Test fun fullscreenTrailerBypassesMediaClipAndGradientTogether() =
        compareScenario(Color(0xFF0C1117), LayoutDirection.Ltr, fullWidth = true, trailer = true)

    private fun compareScenario(ground: Color, direction: LayoutDirection, fullWidth: Boolean, trailer: Boolean = false) {
        val boundary = mutableStateOf(207.28.dp)
        val candidateVisible = mutableStateOf(false)
        val focus = FocusRequester()
        lateinit var view: View
        compose.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(2f, 1f), LocalLayoutDirection provides direction) {
                NuvioTheme {
                    panel(candidateVisible.value, ground, { boundary.value }, fullWidth, trailer, focus)
                }
            }
        }
        val referenceBounds = compose.onNodeWithTag("reference_media").fetchSemanticsNode().boundsInRoot
        fun capture(candidate: Boolean, rowsTop: Dp): PixelMap {
            val prefix = if (candidate) "candidate" else "reference"
            compose.runOnIdle {
                boundary.value = rowsTop
                candidateVisible.value = candidate
            }
            val media = compose.onNodeWithTag(prefix + "_media")
            compose.runOnIdle { focus.requestFocus() }
            media.assertIsFocused()
            assertEquals("Both variants must occupy identical physical pixels", referenceBounds, media.fetchSemanticsNode().boundsInRoot)
            compose.waitForIdle()
            if (Build.VERSION.SDK_INT >= 29 && view.isHardwareAccelerated) {
                // PixelCopy reads the presented surface, which can lag Compose's idle/layout state.
                val committed = CountDownLatch(1)
                compose.runOnUiThread {
                    view.viewTreeObserver.registerFrameCommitCallback { committed.countDown() }
                    view.invalidate()
                }
                assertTrue("No committed frame for $prefix at $rowsTop", committed.await(5, TimeUnit.SECONDS))
            }
            return compose.onNodeWithTag(prefix + "_surface").captureToImage().toPixelMap()
        }
        for (rowsTop in listOf(207.28.dp, 133.13.dp, 0.7.dp, 1000.2.dp)) {
            // Reference, candidate, then independent reference at the same framebuffer origin.
            val reference = capture(false, rowsTop)
            val candidate = capture(true, rowsTop)
            val repeat = capture(false, rowsTop)
            // Cover the entire plane plus every pixel around the fractional seam.
            val seam = ((rowsTop.value.coerceIn(0f, 404f) * 2f - 2f).coerceAtLeast(0f) - 208f).roundToInt()
            fun checkPixels(other: PixelMap, failure: String) {
                assertEquals(reference.width, other.width)
                assertEquals(reference.height, other.height)
                for (y in 0 until reference.height) {
                    if (y % 2 != 0 && y !in seam - 3..seam + 3) continue
                    for (x in 0 until reference.width) {
                        val a = reference[x, y]; val b = other[x, y]
                        if (abs(a.red-b.red) > 0.012f || abs(a.green-b.green) > 0.012f ||
                            abs(a.blue-b.blue) > 0.012f || abs(a.alpha-b.alpha) > 0.012f) {
                            fail("$failure at ($x,$y), rowsTop=$rowsTop, rtl=$direction, trailer=$trailer: $a / $b")
                        }
                    }
                }
            }
            checkPixels(repeat, "Reference capture is unstable")
            checkPixels(candidate, "Legacy pixels changed")
            if (trailer) {
                val bottom = candidate[candidate.width - 6, candidate.height - 6]
                assertTrue("Fullscreen media must remain visible below the ground boundary",
                    abs(bottom.red-ground.red) + abs(bottom.green-ground.green) + abs(bottom.blue-ground.blue) > 0.2f)
            }
        }
    }

    @Composable
    private fun panel(candidate: Boolean, ground: Color, rowsTop: () -> Dp, fullWidth: Boolean,
                      trailer: Boolean, focus: FocusRequester) {
        val prefix = if (candidate) "candidate" else "reference"
        Box(Modifier.requiredSize(240.dp, 300.dp).background(Color(0xFF07101A))
            .clipToBounds().testTag(prefix + "_surface")) {
            val plane = Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)
                .height(404.dp).offset(y = (-104).dp)
            val media = if (candidate) plane.clipHeroMediaToGround(rowsTop, { trailer }, ground) else plane
            Box(media.background(Brush.linearGradient(listOf(Color(0xFFF6D173), Color(0xFFE03AA4), Color(0xFF19D7CF))))
                .testTag(prefix + "_media").focusRequester(focus).focusable())
            if (candidate) ModernHeroGradientLayer(ground, { fullWidth }, rowsTop, { trailer }, plane)
            else LegacyHeroGradientLayer(ground, { fullWidth }, rowsTop, { trailer }, plane)
        }
    }
}

// Frozen pre-optimization production gradient; source SHA-256: 59117f431d5748e63dad537872f42e48ac717c9da19f708a0f3ffa02bc84c811
@Composable
private fun LegacyHeroGradientLayer(
    bgColor: Color,
    isFullScreen: () -> Boolean,
    rowsTop: () -> Dp,
    isTrailerPlayingFullScreen: () -> Boolean = { false },
    modifier: Modifier
) {
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(
        modifier = modifier
            .graphicsLayer {
                // This mask has only fully visible/hidden states; an offscreen
                // texture can leave a fractional-boundary seam over the media.
                compositingStrategy = CompositingStrategy.Auto
                alpha = if (isTrailerPlayingFullScreen()) 0f else 1f
            }
            .drawWithCache {
                val fullScreen = isFullScreen()
                val horizontalFadeEndX = size.width * if (fullScreen) 0.65f else 0.45f
                val colorStops = if (fullScreen) {
                    arrayOf(
                        0.0f to bgColor,
                        0.22f to bgColor.copy(alpha = 0.90f),
                        0.46f to bgColor.copy(alpha = 0.80f),
                        0.76f to bgColor.copy(alpha = 0.42f),
                        1.0f to Color.Transparent
                    )
                } else {
                    arrayOf(
                        0.0f to bgColor,
                        0.22f to bgColor.copy(alpha = 0.86f),
                        0.46f to bgColor.copy(alpha = 0.56f),
                        0.76f to bgColor.copy(alpha = 0.16f),
                        1.0f to Color.Transparent
                    )
                }
                val horizontalGradient = if (isRtl) {
                    Brush.horizontalGradient(
                        colorStops = colorStops,
                        startX = size.width,
                        endX = size.width - horizontalFadeEndX
                    )
                } else {
                    Brush.horizontalGradient(
                        colorStops = colorStops,
                        startX = 0f,
                        endX = horizontalFadeEndX
                    )
                }

                // The poster viewport starts before this media layer ends, and moves upward
                // when the hero compacts. Finish the fade at that boundary so the row's clip
                // never cuts directly into bright artwork. Apply this to both backdrop
                // widths; the full-screen trailer still hides this whole gradient layer.
                val bottomFadeEndY = rowsTop().toPx().coerceIn(0f, size.height)
                val opaqueGroundStartY = (bottomFadeEndY - 2f).coerceAtLeast(0f)
                val bottomStripStartY =
                    (bottomFadeEndY - (bottomFadeEndY * 0.5f).coerceIn(72.dp.toPx(), 120.dp.toPx())).coerceAtLeast(0f)
                val verticalGradient = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to Color.Transparent,
                        0.25f to bgColor.copy(alpha = 0.12f),
                        0.55f to bgColor.copy(alpha = 0.48f),
                        0.82f to bgColor.copy(alpha = 0.84f),
                        1.0f to bgColor
                    ),
                    startY = bottomStripStartY,
                    endY = opaqueGroundStartY.coerceAtLeast(bottomStripStartY + 1f)
                )

                onDrawBehind {
                    // 1. Horizontal fade (reversed in RTL)
                    val rectLeft = if (isRtl) size.width - horizontalFadeEndX else 0f
                    drawRect(
                        brush = horizontalGradient,
                        topLeft = Offset(rectLeft, 0f),
                        size = Size(horizontalFadeEndX, size.height)
                    )
                    
                    // 2. Gradient clamps to transparent before its start and to the page
                    // background after its end, covering the remaining media below the rows.
                    drawRect(
                        brush = verticalGradient,
                        size = size
                    )
                    // Overlap the shader's last pixels with an opaque ground.
                    // Fractional dp endpoints must never expose one bright media
                    // scanline before the content viewport starts.
                    drawRect(
                        color = bgColor,
                        topLeft = Offset(0f, opaqueGroundStartY),
                        size = Size(size.width, size.height - opaqueGroundStartY)
                    )
                }
            }
    )
}

