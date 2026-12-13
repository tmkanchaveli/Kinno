package com.nuvio.tv.ui.theme

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Color as AndroidColor
import android.graphics.RuntimeShader
import android.graphics.Shader
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asAndroidBitmap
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Pixel-for-pixel GPU comparison with the frozen pre-optimization program, not a CPU mock. */
@RunWith(AndroidJUnit4::class)
class KinnoLiquidGlassEquivalenceTest {
    @get:Rule val compose = createComposeRule()

    private data class LensCase(
        val widthPx: Int, val heightPx: Int, val density: Float,
        val radiusDp: Float, val tint: Int,
    )

    @SdkSuppress(minSdkVersion = 33)
    @Test fun flatInteriorOptimizationPreservesEveryRenderedPixel() {
        val original = InstrumentationRegistry.getInstrumentation().context.assets
            .open("kinno-liquid-59991.agsl").bufferedReader().use { it.readText() }
        val originalShader = RuntimeShader(original)
        val optimizedShader = RuntimeShader(KINNO_LIQUID_GLASS_SHADER)
        // Actual native sizes span buttons/rails, fractional density/radius, tiny
        // lenses without a flat region, circles and a broad panel. All edges,
        // corners and transition pixels are compared, not just the flat center.
        val cases = listOf(
            LensCase(600, 120, 2f, 18f, 0x00101923),
            LensCase(720, 160, 2f, 28f, 0x33B94B08),
            LensCase(320, 64, 1.25f, 13.6f, 0x33101923),
            LensCase(92, 92, 1f, 34f, 0x42101923),
            LensCase(108, 56, 1f, 15.75f, 0x33D9E2EA),
            LensCase(180, 36, 1f, 6f, 0x00D9E2EA),
            LensCase(180, 44, 1f, 10f, 0x33B94B08),
            LensCase(400, 144, 0.75f, 21.5f, 0x42101923),
            LensCase(640, 240, 2f, 16f, 0x33D9E2EA),
        )
        val selectedCase = mutableIntStateOf(0)
        val optimized = mutableIntStateOf(0)
        compose.setContent {
            val case = cases[selectedCase.intValue]
            val shader = if (optimized.intValue == 0) originalShader else optimizedShader
            val bitmap = remember(case.widthPx, case.heightPx) {
                syntheticBackdrop(case.widthPx, case.heightPx)
            }
            val input = remember(bitmap) { BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
            val brush = remember(shader) { ShaderBrush(shader) }
            CompositionLocalProvider(LocalDensity provides Density(case.density, 1f)) {
                Box(Modifier.requiredSize((case.widthPx / case.density).dp, (case.heightPx / case.density).dp)
                    .testTag("equivalence_fixture").drawWithCache {
                        shader.setInputShader("backdrop", input)
                        shader.setFloatUniform("resolution", size.width, size.height)
                        shader.setFloatUniform("density", case.density)
                        shader.setFloatUniform("outset", 12f * case.density)
                        shader.setFloatUniform("cornerRadius", case.radiusDp * case.density)
                        shader.setColorUniform("glassTint", case.tint)
                        onDrawBehind { drawRect(brush) }
                    })
            }
        }
        val fixture = compose.onNodeWithTag("equivalence_fixture")
        cases.forEachIndexed { index, case ->
            compose.runOnIdle { selectedCase.intValue = index; optimized.intValue = 0 }
            val before = fixture.captureToImage().asAndroidBitmap()
            compose.runOnIdle { optimized.intValue = 1 }
            val after = fixture.captureToImage().asAndroidBitmap()
            assertEquals(case.widthPx, before.width)
            assertEquals(case.heightPx, before.height)
            assertEquals(before.width, after.width)
            assertEquals(before.height, after.height)
            val beforePixels = IntArray(before.width * before.height)
            val afterPixels = IntArray(after.width * after.height)
            before.getPixels(beforePixels, 0, before.width, 0, 0, before.width, before.height)
            after.getPixels(afterPixels, 0, after.width, 0, 0, after.width, after.height)
            assertTrue("A rendered material must have varied synthetic detail", beforePixels.toSet().size > 32)
            val changed = beforePixels.indices.count { beforePixels[it] != afterPixels[it] }
            assertEquals("No pixel may change for $case", 0, changed)
        }
    }

    private fun syntheticBackdrop(width: Int, height: Int) =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            val pixels = IntArray(width * height) { index ->
                val x = index % width
                val y = index / width
                // Sharp RGB/alpha detail makes displacement, compression and
                // premultiplication errors visible on the actual device GPU.
                AndroidColor.argb(if ((x / 13 + y / 11) % 3 == 0) 160 else 255,
                    (x * 7 + y * 3) % 256, (x * 3 + y * 11) % 256, (x * 13 + y * 5) % 256)
            }
            setPixels(pixels, 0, width, 0, 0, width, height)
        }
}
