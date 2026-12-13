package com.nuvio.tv.ui.theme

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import android.os.Bundle
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** GPU proof using only synthetic pixels: no account, artwork, network or player is involved. */
@RunWith(AndroidJUnit4::class)
class KinnoLiquidGlassTest {
    @get:Rule val compose = createComposeRule()

    @SdkSuppress(minSdkVersion = 33)
    @Test fun bothNativeShadersCompileAndReflectionSurfaceRenders() {
        RuntimeShader(KINNO_LIQUID_GLASS_SHADER)
        RuntimeShader(KINNO_LIQUID_REFLECTION_SHADER)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, 1f)) {
                Box(Modifier.requiredSize(200.dp, 48.dp).background(Color.Black).testTag("reflection_fixture")) {
                    KinnoLiquidReflectionBackground(
                        Modifier.matchParentSize().padding(vertical = 4.dp), cornerRadius = 20.dp,
                    )
                }
            }
        }
        val target = compose.onNodeWithTag("reflection_fixture").assertHeightIsEqualTo(48.dp)
        val rendered = target.captureToImage()
        saveProof("native-reflection", rendered)
        val pixels = rendered.toPixelMap()
        assertTrue("Native reflection must draw its translucent body", pixels[pixels.width / 2, pixels.height / 2].green > 0.01f)
        assertEquals("Padding stays outside the surface", 0f, pixels[0, 0].red, 0.001f)
    }

    @SdkSuppress(minSdkVersion = 33)
    @Test fun nativeLensDisplacesBackdropWithoutWarpingForegroundOrChangingHitArea() {
        // 0 = unobscured source; 1 = native lens; 2 = explicitly disabled fallback.
        val mode = mutableIntStateOf(0)
        var clicks = 0
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, 1f)) {
                NuvioTheme {
                    val backdrop = remember { HazeState() }
                    Box(Modifier.requiredSize(240.dp, 96.dp).testTag("glass_fixture")) {
                        Canvas(Modifier.fillMaxSize().hazeSource(backdrop)) {
                            drawRect(Color.Black)
                            // The first white boundary crosses the lens 6dp below its top.
                            for (top in listOf(34f, 50f, 66f, 82f)) {
                                drawRect(Color.White, Offset(0f, top.dp.toPx()), Size(size.width, 8.dp.toPx()))
                            }
                        }
                        Box(Modifier.align(Alignment.Center).size(200.dp, 48.dp)
                            .testTag("glass_control")
                            .clickable(role = Role.Button) { clicks++ }, contentAlignment = Alignment.Center) {
                            if (mode.intValue != 0) KinnoLiquidGlassBackground(
                                modifier = Modifier.matchParentSize().padding(vertical = 4.dp),
                                hazeState = backdrop, enabled = mode.intValue == 1,
                                cornerRadius = 20.dp, tint = Color.Transparent,
                            )
                            Text("Continue", color = Color.White, fontSize = 16.sp,
                                modifier = Modifier.testTag("glass_label"))
                        }
                    }
                }
            }
        }
        val fixture = compose.onNodeWithTag("glass_fixture")
        val control = compose.onNodeWithTag("glass_control")
        val label = compose.onNodeWithTag("glass_label", useUnmergedTree = true)
        control.assertHeightIsEqualTo(48.dp).assertHasClickAction()
        val originalBounds = control.fetchSemanticsNode().boundsInRoot
        val source = fixture.captureToImage()
        saveProof("source", source)

        compose.runOnIdle { mode.intValue = 1 }
        val lens = fixture.captureToImage()
        val sharpLabel = label.captureToImage().toPixelMap()
        saveProof("native-lens", lens)
        // At Density2 the 12dp capture margin ends at x16..464/y32..160.
        // The effect must not replace or clip source pixels beyond that rectangle.
        val sourcePixels = source.toPixelMap()
        val lensPixels = lens.toPixelMap()
        val exteriorSamples = listOf(8, 24, 168, 184).flatMap { y ->
            listOf(8, 120, 240, 360, 472).map { x -> x to y }
        } + listOf(56, 100, 144).flatMap { y -> listOf(8 to y, 472 to y) }
        exteriorSamples.forEach { (x, y) ->
            assertEquals("Backdrop outside capture bounds must remain unchanged at($x,$y)",
                sourcePixels[x, y].toArgb(), lensPixels[x, y].toArgb())
        }
        control.assertHeightIsEqualTo(48.dp)
        assertEquals(originalBounds, control.fetchSemanticsNode().boundsInRoot)
        label.assertTextEquals("Continue")
        control.performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, clicks); mode.intValue = 2 }
        val fallback = fixture.captureToImage()
        saveProof("disabled-fallback", fallback)
        val fallbackLabel = label.captureToImage().toPixelMap()
        control.assertHeightIsEqualTo(48.dp)
        assertEquals(originalBounds, control.fetchSemanticsNode().boundsInRoot)
        control.performTouchInput { click() }
        compose.runOnIdle { assertEquals(2, clicks) }

        // Sample well away from the capsule corners, foreground glyphs and 1.25dp rim.
        // Normalize each scanline's own range: the shader intentionally compresses
        // luminance, so a darker tint alone must not count as displaced source pixels.
        val sourceBoundary = firstRisingBoundary(source.toPixelMap(), x = 100, from = 60, to = 78)
        val lensBoundary = firstRisingBoundary(lens.toPixelMap(), x = 100, from = 60, to = 78)
        assertTrue("Actual stripe boundary must bend toward the lens edge: source=$sourceBoundary lens=$lensBoundary",
            sourceBoundary - lensBoundary >= 1.0f)
        // The static fallback is 88% opaque: the remaining 12% transmits the
        // original stripes without refraction. Allow 8-bit rounding in that
        // lower-contrast signal, while preserving the stricter lens check above.
        val fallbackBoundary = firstRisingBoundary(
            fallback.toPixelMap(), x = 100, from = 60, to = 78, minimumContrast = 0.10f,
        )
        assertEquals("Static fallback must preserve the source stripe position",
            sourceBoundary, fallbackBoundary, 0.5f)
        assertSharpGlyphs(sharpLabel, fallbackLabel)
    }

    private fun firstRisingBoundary(
        pixels: PixelMap, x: Int, from: Int, to: Int, minimumContrast: Float = 0.12f,
    ): Float {
        val values = (from..to).map { pixels[x, it].red }
        val low = values.min()
        val high = values.max()
        assertTrue("Synthetic backdrop stripe must remain visible", high - low > minimumContrast)
        val half = (low + high) / 2f
        for (index in 1 until values.size) {
            val before = values[index - 1]
            val after = values[index]
            if (before < half && after >= half) {
                return from + index - 1 + (half - before) / (after - before)
            }
        }
        throw AssertionError("No rising backdrop boundary was rendered")
    }

    private fun assertSharpGlyphs(lens: PixelMap, fallback: PixelMap) {
        assertEquals(fallback.width, lens.width)
        assertEquals(fallback.height, lens.height)
        var foreground = 0
        var mismatched = 0
        for (y in 0 until lens.height) for (x in 0 until lens.width) {
            val inLens = lens[x, y].red > 0.95f
            val inFallback = fallback[x, y].red > 0.95f
            if (inLens || inFallback) foreground++
            if (inLens != inFallback) mismatched++
        }
        assertTrue("Foreground glyphs must be present", foreground > 50)
        assertTrue("Glass must not move or warp sharp foreground glyphs", mismatched <= foreground * 0.03f + 2)
    }

    private fun saveProof(name: String, image: ImageBitmap) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val directory = File(instrumentation.targetContext.cacheDir, "kinno-glass-proof").apply { mkdirs() }
        val file = File(directory, "$name.png")
        file.outputStream().use { assertTrue(image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)) }
        instrumentation.sendStatus(0, Bundle().apply { putString("kinno_glass_image", file.absolutePath) })
    }
}
