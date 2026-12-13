package com.nuvio.tv.ui.theme

import android.graphics.Bitmap
import android.os.Bundle
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic GPU proof of the production source's header coverage and foreground isolation. */
@RunWith(AndroidJUnit4::class)
class KinnoGlassBackdropTopologyTest {
    @get:Rule val compose = createComposeRule()

    @SdkSuppress(minSdkVersion = 33)
    @Test fun insetArtworkMatchesFullCanvasAndForegroundNeverEntersHeaderCapture() {
        // Reference = full canvas. The remaining phases use the actual 72dp body/header topology.
        val phase = mutableIntStateOf(0)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, 1f)) {
                val backdrop = remember { HazeState() }
                val inset = if (phase.intValue == 0) 0.dp else 72.dp
                CompositionLocalProvider(LocalKinnoGlassBackdrop provides backdrop) {
                    Box(Modifier.requiredSize(240.dp, 200.dp).testTag("topology_fixture")) {
                        // Same neutral base and background-only page source ordering as the scaffold.
                        Box(Modifier.matchParentSize().hazeSource(backdrop, zIndex = -1f)
                            .background(Color(0xFF10161D)))
                        Box(Modifier.offset(y = inset).size(240.dp, 200.dp - inset)) {
                            Box(Modifier.fillMaxSize().kinnoBackdropSource(backdrop, inset)) {
                                Box(Modifier.fillMaxSize().padding(top = inset)) {
                                    // Home's media already extends upward. Padding restores its
                                    // original origin after the capture bounds themselves expand.
                                    Canvas(Modifier.fillMaxWidth()
                                        .wrapContentHeight(Alignment.Top, unbounded = true)
                                        .height(200.dp).offset(y = -inset)) {
                                        drawRect(Color.Black)
                                        for (top in 26..186 step 16) {
                                            drawRect(Color.White, Offset(0f, top.dp.toPx()),
                                                Size(size.width, 8.dp.toPx()))
                                        }
                                    }
                                }
                            }
                        }
                        // This is real visible UI overlapping the lens, but outside every source.
                        // Recoloring/moving it would corrupt the lens if the foreground were captured.
                        if (phase.intValue >= 2) Box(Modifier
                            .offset(x = if (phase.intValue == 2) 40.dp else 60.dp, y = 28.dp)
                            .size(140.dp, 72.dp)
                            .background(if (phase.intValue == 2) Color.Red else Color.Green))
                        KinnoLiquidGlassBackground(
                            Modifier.offset(x = 20.dp, y = 16.dp).size(200.dp, 40.dp),
                            cornerRadius = 20.dp, tint = Color.Transparent,
                        )
                    }
                }
            }
        }
        val fixture = compose.onNodeWithTag("topology_fixture")
        val reference = fixture.captureToImage().also { saveProof("topology-full-canvas", it) }
        compose.runOnIdle { phase.intValue = 1 }
        val inset = fixture.captureToImage().also { saveProof("topology-inset", it) }

        // Header and lower-page pixels retain the same art coordinates, without a black header gap.
        for (image in listOf(reference, inset)) {
            val pixels = image.toPixelMap()
            assertEquals(Color.White.toArgb(), pixels[16, 56].toArgb())
            assertEquals(Color.Black.toArgb(), pixels[16, 40].toArgb())
            assertEquals(Color.White.toArgb(), pixels[16, 184].toArgb())
            val headerValues = (40..106).map { pixels[200, it].red }
            assertTrue("Header lens must contain the source stripe signal, not flat fallback",
                headerValues.max() - headerValues.min() > 0.12f)
        }
        assertSameHeaderPixels("Extending the page source must retain full-canvas header artwork", reference, inset)

        compose.runOnIdle { phase.intValue = 2 }
        val red = fixture.captureToImage().also { saveProof("topology-red-foreground", it) }
        compose.runOnIdle { phase.intValue = 3 }
        val green = fixture.captureToImage().also { saveProof("topology-green-foreground", it) }
        assertEquals("Foreground is visibly rendered below the lens", Color.Red.toArgb(), red.toPixelMap()[180, 168].toArgb())
        assertEquals("Foreground really changes color", Color.Green.toArgb(), green.toPixelMap()[180, 168].toArgb())
        assertEquals("Foreground really moves", Color.Black.toArgb(), green.toPixelMap()[100, 168].toArgb())
        assertSameHeaderPixels("Red foreground must remain outside the captured artwork", inset, red)
        assertSameHeaderPixels("Moved green foreground must remain outside the captured artwork", inset, green)
    }

    private fun assertSameHeaderPixels(message: String, expected: ImageBitmap, actual: ImageBitmap) {
        val before = expected.toPixelMap()
        val after = actual.toPixelMap()
        // Interior overlaps the foreground, but excludes the antialiased capsule boundary.
        // Two 8-bit levels accommodate GPU color rounding, not spatial or tint differences.
        for (y in 64..96) for (x in 140..340) {
            val a = before[x, y]
            val b = after[x, y]
            assertTrue("$message at ($x,$y)",
                abs(a.red - b.red) <= 2f / 255f &&
                    abs(a.green - b.green) <= 2f / 255f &&
                    abs(a.blue - b.blue) <= 2f / 255f)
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
