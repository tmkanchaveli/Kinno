package com.nuvio.tv.ui.theme

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import android.os.Bundle
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.tv.material3.Text
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic GPU proof; never reads real artwork, accounts, playback or saved preferences. */
@RunWith(AndroidJUnit4::class)
class KinnoWaterlineIndicatorTest {
    @get:Rule val compose = createComposeRule()

    @SdkSuppress(minSdkVersion = 33)
    @Test fun landingPulseTravelsAcrossUnselectedRailAndRestoresExactIdlePixels() {
        val selected = WaterlineBounds(8f, 6f, 92f, 36f)
        val blob = WaterlineBlob(selected.centerX, selected.centerY, 28f, 18f)
        val settled = WaterlineFrame(selected, listOf(blob, blob), emptyList(), 0f)
        val current = mutableStateOf(settled)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, 1f)) {
                NuvioTheme {
                    val backdrop = remember { HazeState() }
                    Box(Modifier.requiredSize(320.dp, 120.dp).testTag("pulse_fixture")) {
                        Canvas(Modifier.fillMaxSize().hazeSource(backdrop)) {
                            drawRect(Color(0xFF141414))
                            for (top in 14..110 step 16) {
                                drawRect(Color(0xFFD0D0D0), Offset(0f, top.dp.toPx()),
                                    Size(size.width, 8.dp.toPx()))
                            }
                        }
                        Box(Modifier.offset(20.dp, 36.dp).size(280.dp, 48.dp)) {
                            KinnoLiquidGlassBackground(
                                modifier = Modifier.fillMaxSize(), hazeState = backdrop, cornerRadius = 24.dp)
                            NativeWaterlineIndicator(Modifier.fillMaxSize(), backdrop,
                                { current.value }, Color(0xFFB94B08).copy(alpha = 0.22f))
                            for ((tag, offset, text) in listOf(
                                Triple("pulse_left", 8, "Left"), Triple("pulse_right", 180, "Right"))) {
                                Box(Modifier.offset(offset.dp).size(92.dp, 48.dp).testTag(tag)
                                    .clickable(role = Role.Tab) {}, contentAlignment = Alignment.Center) {
                                    Text(text, color = Color.White, fontSize = 14.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
        val fixture = compose.onNodeWithTag("pulse_fixture")
        val controls = listOf("pulse_left", "pulse_right").map { compose.onNodeWithTag(it) }
        val bounds = controls.map { it.fetchSemanticsNode().boundsInRoot }
        val idle = fixture.captureToImage()
        val idlePixels = idle.toPixelMap()
        saveProof("waterline-rail-pulse-idle", idle)

        fun captureAt(age: Float): ImageBitmap {
            compose.runOnIdle {
                current.value = settled.copy(ripples = listOf(
                    WaterlineRipple(selected.centerX, selected.centerY, age, 0.7f)))
            }
            return fixture.captureToImage()
        }
        val crossing = captureAt(0.4f)
        val farther = captureAt(0.8f)
        saveProof("waterline-rail-pulse-crossing", crossing)
        saveProof("waterline-rail-pulse-farther", farther)
        // Both measured regions are outside the settled drop (ending at x=240).
        // A changing selected capsule alone cannot satisfy either observation.
        fun pulseCenter(image: ImageBitmap): Float {
            val pixels = image.toPixelMap()
            var sumX = 0L
            var count = 0
            for (y in 74..94) for (x in 244..594) {
                if (difference(idlePixels[x, y], pixels[x, y]) > 0.02f) {
                    sumX += x; count++
                }
            }
            assertTrue("A landing wave must visibly reach the unselected rail", count > 40)
            return sumX.toFloat() / count
        }
        assertTrue("The light must propagate along the bar, not flash everywhere",
            pulseCenter(farther) > pulseCenter(crossing) + 80f)
        for (image in listOf(crossing, farther)) {
            val pixels = image.toPixelMap()
            val rail = Rect(40f, 72f, 600f, 168f)
            assertContained(idlePixels, pixels, rail)
            assertCapsuleExterior(idlePixels, pixels, rail)
            assertSharpGlyphs(idlePixels, pixels)
            for (y in 100..140) for (x in 244..594) {
                assertEquals("The unselected label band must not be relit", idlePixels[x, y], pixels[x, y])
            }
        }
        controls.forEachIndexed { index, control ->
            control.assertHeightIsEqualTo(48.dp).assertHasClickAction()
            assertEquals("The pulse must not change control geometry", bounds[index], control.fetchSemanticsNode().boundsInRoot)
        }
        compose.runOnIdle { current.value = settled.copy(timeSeconds = 4f) }
        val restored = fixture.captureToImage()
        assertTrue("The ended pulse must restore exact settled pixels",
            idle.asAndroidBitmap().sameAs(restored.asAndroidBitmap()))
        compose.mainClock.advanceTimeBy(2_000)
        assertTrue("An idle rail must remain pixel-stable",
            restored.asAndroidBitmap().sameAs(fixture.captureToImage().asAndroidBitmap()))
    }

    @SdkSuppress(minSdkVersion = 33)
    @Test fun nativeWaterlineTravelsWithinFixedControlsAndStopsAfterSettling() {
        RuntimeShader(KINNO_WATERLINE_SHADER)
        val target = mutableStateOf<WaterlineBounds?>(null)
        val left = WaterlineBounds(8f, 6f, 92f, 36f)
        val right = WaterlineBounds(180f, 6f, 92f, 36f)
        var leftClicks = 0
        var rightClicks = 0
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, 1f)) {
                NuvioTheme {
                    val backdrop = remember { HazeState() }
                    Box(Modifier.requiredSize(320.dp, 120.dp).testTag("waterline_fixture")) {
                        Canvas(Modifier.fillMaxSize().hazeSource(backdrop)) {
                            drawRect(Color(0xFF141414))
                            // Below glyph-white, so a source stripe cannot masquerade as text.
                            for (top in 14..110 step 16) {
                                drawRect(Color(0xFFD0D0D0), Offset(0f, top.dp.toPx()),
                                    Size(size.width, 8.dp.toPx()))
                            }
                        }
                        Box(Modifier.offset(20.dp, 36.dp).size(280.dp, 48.dp).testTag("waterline_rail")) {
                            KinnoWaterlineIndicator(target.value, 280f, Modifier.fillMaxSize(), backdrop)
                            Box(Modifier.offset(8.dp).size(92.dp, 48.dp).testTag("waterline_left")
                                .clickable(role = Role.Button) { leftClicks++ }, contentAlignment = Alignment.Center) {
                                Text("Left", color = Color.White, fontSize = 14.sp,
                                    modifier = Modifier.testTag("waterline_left_label"))
                            }
                            Box(Modifier.offset(180.dp).size(92.dp, 48.dp).testTag("waterline_right")
                                .clickable(role = Role.Button) { rightClicks++ }, contentAlignment = Alignment.Center) {
                                Text("Right", color = Color.White, fontSize = 14.sp,
                                    modifier = Modifier.testTag("waterline_right_label"))
                            }
                        }
                    }
                }
            }
        }
        val fixture = compose.onNodeWithTag("waterline_fixture")
        val controls = listOf("waterline_left", "waterline_right").map { compose.onNodeWithTag(it) }
        controls.forEach { it.assertHeightIsEqualTo(48.dp).assertHasClickAction() }
        val bounds = controls.map { it.fetchSemanticsNode().boundsInRoot }
        val source = fixture.captureToImage()
        saveProof("waterline-source", source)

        compose.runOnIdle { target.value = left }
        val initial = fixture.captureToImage()
        saveProof("waterline-left", initial)
        val leftPixels = initial.toPixelMap()
        val sourcePixels = source.toPixelMap()
        assertContained(sourcePixels, leftPixels, Rect(56f, 84f, 240f, 156f))
        assertCapsuleExterior(sourcePixels, leftPixels, Rect(56f, 84f, 240f, 156f))
        assertTrue("Selected glass must visibly render over the captured source",
            changedCentroid(sourcePixels, leftPixels).second > 500)
        // The stronger drop lens moves a whole bright band through the former
        // narrow edge scan. Span both internal bands, clear of glyphs and rim.
        val stripe = (94..146).map { leftPixels[100, it].green }
        assertTrue("The selected body must retain visible synthetic backdrop detail", stripe.max() - stripe.min() > 0.08f)
        // Corresponding light/dark/light samples rule out a flat tinted body
        // or a single monotonic lighting ramp masquerading as captured detail.
        for (pixels in listOf(sourcePixels, leftPixels)) {
            val dark = pixels[100, 112].green
            assertTrue("The upper source stripe must remain brighter than the internal dark band", pixels[100, 100].green - dark > 0.08f)
            assertTrue("The lower source stripe must remain brighter than the internal dark band", pixels[100, 132].green - dark > 0.08f)
        }

        // Freeze the Compose clock: capture an actual spring frame, not a delay-based guess.
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { target.value = right }
            compose.mainClock.advanceTimeByFrame()
            compose.mainClock.advanceTimeBy(80)
            val travelling = fixture.captureToImage()
            saveProof("waterline-travelling", travelling)
            assertContained(sourcePixels, travelling.toPixelMap(), Rect(40f, 72f, 600f, 168f))

            // This is virtual time; 10s includes the finite landing ripple lifetime.
            compose.mainClock.advanceTimeBy(10_000)
            val settled = fixture.captureToImage()
            saveProof("waterline-right-settled", settled)
            assertContained(sourcePixels, settled.toPixelMap(), Rect(400f, 84f, 584f, 156f))
            assertCapsuleExterior(sourcePixels, settled.toPixelMap(), Rect(400f, 84f, 584f, 156f))
            val startX = changedCentroid(sourcePixels, leftPixels).first
            val movingX = changedCentroid(sourcePixels, travelling.toPixelMap()).first
            val endX = changedCentroid(sourcePixels, settled.toPixelMap()).first
            assertTrue("The native indicator must travel, not teleport: $startX -> $movingX -> $endX",
                movingX > startX + 2f && movingX < endX - 2f)
            assertTrue("The selected material must reach the right target", endX > 450f)

            compose.mainClock.advanceTimeBy(2_000)
            val idle = fixture.captureToImage()
            saveProof("waterline-right-idle", idle)
            assertPixelsEqual("A settled indicator must stop changing", settled.toPixelMap(), idle.toPixelMap())
            listOf(initial, travelling, settled).forEach { assertSharpGlyphs(sourcePixels, it.toPixelMap()) }
            controls.forEachIndexed { index, control ->
                control.assertHeightIsEqualTo(48.dp)
                assertEquals("Decorative motion must not move the controls", bounds[index], control.fetchSemanticsNode().boundsInRoot)
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        controls[0].performTouchInput { click() }
        controls[1].performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, leftClicks); assertEquals(1, rightClicks) }
    }

    private fun difference(a: Color, b: Color): Float = max(abs(a.red - b.red), max(abs(a.green - b.green), abs(a.blue - b.blue)))

    private fun assertContained(source: PixelMap, actual: PixelMap, allowed: Rect) {
        // Two pixels cover analytic edge antialiasing, not an inflated settled capsule.
        val outer = allowed.inflate(2f)
        for (y in 0 until source.height) for (x in 0 until source.width) {
            if (!outer.contains(Offset(x.toFloat(), y.toFloat()))) {
                assertTrue("Decorative pixels escaped their bounds at ($x,$y)", difference(source[x, y], actual[x, y]) <= 2f / 255f)
            }
        }
    }

    private fun changedCentroid(source: PixelMap, actual: PixelMap): Pair<Float, Int> {
        var totalX = 0L
        var count = 0
        for (y in 0 until source.height) for (x in 0 until source.width) {
            if (difference(source[x, y], actual[x, y]) > 0.04f) { totalX += x; count++ }
        }
        assertTrue("Material must have a visible footprint", count > 0)
        return totalX.toFloat() / count to count
    }

    private fun assertCapsuleExterior(source: PixelMap, actual: PixelMap, bounds: Rect) {
        val radius = bounds.height / 2f
        val centerY = bounds.center.y
        for (y in bounds.top.toInt() until bounds.bottom.toInt()) {
            for (x in bounds.left.toInt() until bounds.right.toInt()) {
                val nearestX = (x + 0.5f).coerceIn(bounds.left + radius, bounds.right - radius)
                val dx = x + 0.5f - nearestX
                val dy = y + 0.5f - centerY
                if (dx * dx + dy * dy > (radius + 2f) * (radius + 2f)) {
                    assertTrue("Rounded-corner exterior must preserve source pixels at ($x,$y)",
                        difference(source[x, y], actual[x, y]) <= 2f / 255f)
                }
            }
        }
    }

    private fun assertSharpGlyphs(source: PixelMap, actual: PixelMap) {
        var foreground = 0
        // The label band excludes reflected highlights at the decorative top/bottom rim.
        // Antialiased edge RGB is coverage*white + (1-coverage)*backdrop, so changing
        // the material must change those edge pixels. Compare opaque cores at their
        // exact coordinates instead; allow only two 8-bit levels of blend rounding.
        for (y in 106..134) for (x in 56..584) {
            val before = source[x, y]
            val after = actual[x, y]
            val sourceCore = before.red > 254.5f / 255f && before.green > 254.5f / 255f && before.blue > 254.5f / 255f
            val actualCore = after.red > 254.5f / 255f && after.green > 254.5f / 255f && after.blue > 254.5f / 255f
            if (sourceCore || actualCore) {
                foreground++
                assertTrue("Opaque glyph cores must keep their exact position and colour at ($x,$y)",
                    difference(before, after) <= 2f / 255f + 0.000001f)
            }
        }
        assertTrue("Sharp foreground labels must remain present", foreground > 50)
    }

    private fun assertPixelsEqual(message: String, expected: PixelMap, actual: PixelMap) {
        assertEquals(expected.width, actual.width)
        assertEquals(expected.height, actual.height)
        for (y in 0 until expected.height) for (x in 0 until expected.width) {
            assertTrue("$message at ($x,$y)", difference(expected[x, y], actual[x, y]) <= 1f / 255f)
        }
    }

    private fun saveProof(name: String, image: ImageBitmap) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val directory = File(instrumentation.targetContext.cacheDir, "kinno-glass-proof").apply { mkdirs() }
        val file = File(directory, "$name.png")
        file.outputStream().use { assertTrue(image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)) }
        instrumentation.sendStatus(0, Bundle().apply { putString("kinno_glass_image", file.absolutePath) })
    }
}
