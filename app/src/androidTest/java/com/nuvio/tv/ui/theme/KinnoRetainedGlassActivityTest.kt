package com.nuvio.tv.ui.theme

import android.graphics.Bitmap
import android.os.Bundle
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.ui.navigation.LocalPrimaryPageActive
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeState
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Native retention/isolation proof using only synthetic artwork and the production materials. */
@OptIn(ExperimentalHazeApi::class)
@RunWith(AndroidJUnit4::class)
class KinnoRetainedGlassActivityTest {
    @get:Rule val compose = createComposeRule()

    @SdkSuppress(minSdkVersion = 33)
    @Test fun hiddenPageKeepsItsCaptureIsolatedAndReturnsWithFreshLensPixels() {
        val selectedPage = mutableIntStateOf(0)
        val artworkVersion = mutableIntStateOf(0)
        val otherVersion = mutableIntStateOf(0)
        val shared = HazeState()
        // Plain counters deliberately do not invalidate composition or drawing themselves.
        val measures = IntArray(2)
        val sourceDraws = IntArray(2)
        val lensDraws = IntArray(2)
        lateinit var owner: RetainedGlassOwner
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, 1f)) {
                val active = selectedPage.intValue == 0
                owner = remember { RetainedGlassOwner() }
                SideEffect {
                    owner.registry.currentState = if (active) Lifecycle.State.RESUMED else Lifecycle.State.CREATED
                }
                // As in the retained host, both children stay composed; only the selected
                // child is measured/placed. Hidden effects must not observe the active scene.
                Layout(modifier = Modifier.requiredSize(240.dp, 160.dp).testTag("retained_glass_fixture"), content = {
                    CompositionLocalProvider(
                        LocalPrimaryPageActive provides active,
                        LocalLifecycleOwner provides owner,
                        LocalKinnoGlassBackdrop provides shared,
                    ) {
                        Box(Modifier.layoutId(0).fillMaxSize().layout { measurable, constraints ->
                            measures[0]++
                            val child = measurable.measure(constraints)
                            layout(child.width, child.height) { child.place(0, 0) }
                        }) {
                            Canvas(Modifier.fillMaxSize().kinnoBackdropSource(shared, enabled = active)) {
                                sourceDraws[0]++
                                val stripe = if (artworkVersion.intValue == 0) Color.White else Color.Cyan
                                drawRect(Color.Black)
                                for (top in 6..158 step 16) {
                                    drawRect(stripe, Offset(0f, top.dp.toPx()), Size(size.width, 8.dp.toPx()))
                                }
                            }
                            KinnoLiquidGlassBackground(
                                Modifier.offset(20.dp, 20.dp).size(200.dp, 40.dp).drawWithContent {
                                    lensDraws[0]++; drawContent()
                                }, cornerRadius = 20.dp, tint = Color.Transparent,
                            )
                            KinnoWaterlineIndicator(
                                targetBounds = WaterlineBounds(20f, 4f, 120f, 40f),
                                containerWidth = 200f,
                                modifier = Modifier.offset(20.dp, 84.dp).size(200.dp, 48.dp).drawWithContent {
                                    lensDraws[1]++; drawContent()
                                }, animate = false, tint = Color.Transparent,
                            )
                        }
                    }
                    Box(Modifier.layoutId(1).fillMaxSize().layout { measurable, constraints ->
                        measures[1]++
                        val child = measurable.measure(constraints)
                        layout(child.width, child.height) { child.place(0, 0) }
                    }) {
                        Canvas(Modifier.fillMaxSize().kinnoBackdropSource(shared, enabled = !active)) {
                            sourceDraws[1]++
                            drawRect(if (otherVersion.intValue % 2 == 0) Color.Red else Color.Blue)
                        }
                    }
                }) { measurables, constraints ->
                    val visible = measurables.single { it.layoutId == selectedPage.intValue }.measure(constraints)
                    layout(constraints.maxWidth, constraints.maxHeight) { visible.place(0, 0) }
                }
            }
        }
        val fixture = compose.onNodeWithTag("retained_glass_fixture")
        val initial = fixture.captureToImage().also { saveProof("retained-initial", it) }
        assertFreshMaterial(initial, cyan = false)
        val area = compose.runOnIdle {
            assertEquals(1, shared.areas.size)
            shared.areas.single()
        }
        val layer = compose.runOnIdle { area.contentLayer }
        assertNotNull("The initial source must have a real GPU content layer", layer)
        compose.runOnIdle {
            assertTrue(measures[0] > 0 && sourceDraws[0] > 0)
            assertTrue(lensDraws.all { it > 0 })
            selectedPage.intValue = 1
        }
        fixture.captureToImage()
        val hiddenMeasures = measures[0]
        val hiddenSourceDraws = sourceDraws[0]
        val hiddenLensDraws = lensDraws.copyOf()
        val beforeOtherDraws = sourceDraws[1]
        compose.runOnIdle {
            assertEquals(Lifecycle.State.CREATED, owner.lifecycle.currentState)
            assertEquals(1, shared.areas.size)
            assertFalse("Hidden page must leave the shared active capture", shared.areas.any { it === area })
            assertSame("Parking must retain the existing GPU layer", layer, area.contentLayer)
            assertFalse("Hidden layer must remain usable", checkNotNull(layer).isReleased)
            artworkVersion.intValue = 1
        }
        repeat(3) { index ->
            compose.runOnIdle { otherVersion.intValue++ }
            val image = fixture.captureToImage()
            val expected = if ((index + 1) % 2 == 0) Color.Red else Color.Blue
            assertEquals("The active shared scene must really change", expected.toArgb(), image.toPixelMap()[240, 160].toArgb())
        }
        compose.runOnIdle {
            assertTrue(sourceDraws[1] > beforeOtherDraws)
            assertEquals("Hidden page must not be measured", hiddenMeasures, measures[0])
            assertEquals("Hidden source must not be recorded", hiddenSourceDraws, sourceDraws[0])
            assertTrue("Neither hidden lens may redraw for the other page", hiddenLensDraws.contentEquals(lensDraws))
            assertSame(layer, area.contentLayer)
            assertFalse(checkNotNull(layer).isReleased)
            selectedPage.intValue = 0
        }
        val returned = fixture.captureToImage().also { saveProof("retained-returned", it) }
        compose.runOnIdle {
            assertEquals(Lifecycle.State.RESUMED, owner.lifecycle.currentState)
            assertEquals(1, shared.areas.size)
            assertSame("The original area must rejoin the active scene", area, shared.areas.single())
            assertSame("Reactivation must reuse its capture layer", layer, area.contentLayer)
            assertFalse(checkNotNull(layer).isReleased)
        }
        assertEquals(Color.Cyan.toArgb(), returned.toPixelMap()[16, 16].toArgb())
        assertFreshMaterial(returned, cyan = true)
    }

    @SdkSuppress(minSdkVersion = 33)
    @Test fun inactiveMaterialsDoNotSampleChangesToAnotherPagesSharedCapture() {
        val active = mutableStateOf(true)
        val version = mutableIntStateOf(0)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, 1f)) {
                val shared = remember { HazeState() }
                Box(Modifier.requiredSize(240.dp, 160.dp).testTag("parked_glass_fixture")) {
                    Canvas(Modifier.fillMaxSize().kinnoBackdropSource(shared)) {
                        drawRect(if (version.intValue == 0) Color.Black else Color.Blue)
                        for (top in 6..158 step 16) {
                            drawRect(if (version.intValue == 0) Color.White else Color.Cyan,
                                Offset(0f, (top + version.intValue * 2).dp.toPx()), Size(size.width, 8.dp.toPx()))
                        }
                    }
                    // Fixed foreground plates are not captured. They make the comparison
                    // valid even if an inactive effect has transparent output.
                    Box(Modifier.offset(20.dp, 20.dp).size(200.dp, 40.dp).background(Color.Black))
                    Box(Modifier.offset(20.dp, 84.dp).size(200.dp, 48.dp).background(Color.Black))
                    CompositionLocalProvider(LocalPrimaryPageActive provides active.value,
                        LocalKinnoGlassBackdrop provides shared) {
                        KinnoLiquidGlassBackground(Modifier.offset(20.dp, 20.dp).size(200.dp, 40.dp),
                            cornerRadius = 20.dp, tint = Color.Transparent)
                        KinnoWaterlineIndicator(WaterlineBounds(20f, 4f, 120f, 40f), 200f,
                            Modifier.offset(20.dp, 84.dp).size(200.dp, 48.dp),
                            animate = false, tint = Color.Transparent)
                    }
                }
            }
        }
        val fixture = compose.onNodeWithTag("parked_glass_fixture")
        // Deliberately placed inactive components isolate the effect contract from the
        // host's no-placement protection; both materials first prove they sample real art.
        assertFreshMaterial(fixture.captureToImage(), cyan = false)
        compose.runOnIdle { active.value = false }
        val before = fixture.captureToImage().also { saveProof("parked-before-other-page", it) }
        compose.runOnIdle { version.intValue = 1 }
        val after = fixture.captureToImage().also { saveProof("parked-after-other-page", it) }
        assertEquals(Color.Black.toArgb(), before.toPixelMap()[16, 40].toArgb())
        assertEquals(Color.Blue.toArgb(), after.toPixelMap()[16, 40].toArgb())
        val a = before.toPixelMap()
        val b = after.toPixelMap()
        for ((name, xs, ys) in listOf(Triple("static lens", 120..360, 60..100), Triple("Waterline", 140..260, 188..228))) {
            for (y in ys) for (x in xs) {
                assertTrue("Inactive $name must not sample another page at ($x,$y)",
                    abs(a[x, y].red - b[x, y].red) <= 2f / 255f &&
                        abs(a[x, y].green - b[x, y].green) <= 2f / 255f &&
                        abs(a[x, y].blue - b[x, y].blue) <= 2f / 255f)
            }
        }
    }

    private fun assertFreshMaterial(image: ImageBitmap, cyan: Boolean) {
        val pixels = image.toPixelMap()
        // Interior vertical spans cross multiple real stripes, away from text and the rim.
        for ((name, x, ys) in listOf(Triple("static lens", 240, 60..100), Triple("Waterline", 180, 188..228))) {
            val colors = ys.map { pixels[x, it] }
            assertTrue("$name must preserve real captured stripe detail", colors.maxOf { it.green } - colors.minOf { it.green } > .12f)
            if (cyan) {
                assertTrue("$name must use the changed source, not its retained old pixels",
                    colors.maxOf { minOf(it.green, it.blue) - it.red } > .10f)
            } else {
                assertTrue("Initial source must include a neutral light stripe",
                    colors.any { it.green > .15f && abs(it.red - it.green) < .04f })
            }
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

private class RetainedGlassOwner : LifecycleOwner {
    val registry = LifecycleRegistry(this).apply { currentState = Lifecycle.State.CREATED }
    override val lifecycle: Lifecycle get() = registry
}
