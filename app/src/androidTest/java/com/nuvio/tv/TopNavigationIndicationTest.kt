package com.nuvio.tv

import android.graphics.Bitmap
import android.os.Bundle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.ui.theme.NuvioTheme
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Pixel regression for the real tab's default rectangular focus indication. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@RunWith(AndroidJUnit4::class)
class TopNavigationIndicationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun petrolUtilityPaintsASmallCircleInsideTheFullTouchTarget() {
        val backdrop = Color(0xFF07151C)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, 1f)) {
                NuvioTheme {
                    Box(Modifier.requiredSize(48.dp, 48.dp).background(backdrop).testTag("utility_backdrop")) {
                        NavigationTab("Search", false, {}, tag = "utility", iconOnly = true, circular = true)
                    }
                }
            }
        }
        val bounds = compose.onNodeWithTag("utility").assertHasClickAction().fetchSemanticsNode().boundsInRoot
        assertEquals(96f, bounds.width, 1f)
        assertEquals(96f, bounds.height, 1f)
        val image = compose.onNodeWithTag("utility_backdrop").captureToImage().toPixelMap()
        val line = (0 until image.width).filter { abs(image[it, image.height / 2].green - backdrop.green) > 0.035f }
        assertTrue("The utility surface should be 60px wide inside its 96px target", line.size in 58..64)
    }

    @Test fun actualTabFocusKeepsHitRectangleOutsideRoundedPillClear() {
        lateinit var input: InputModeManager
        lateinit var focus: FocusManager
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, 1f)) {
                input = LocalInputModeManager.current
                focus = LocalFocusManager.current
                NuvioTheme {
                    Box(Modifier.requiredSize(200.dp, 96.dp).background(Color(0xFF0B1721))
                        .testTag("navigation_focus_fixture"), contentAlignment = Alignment.Center) {
                        NavigationTab("Live TV", isSelected = true, onClick = {},
                            modifier = Modifier.width(120.dp), tag = "actual_navigation_tab",
                            sharedSelection = true)
                    }
                }
            }
        }
        compose.runOnIdle {
            assertTrue(input.requestInputMode(InputMode.Keyboard))
            focus.clearFocus(force = true)
        }
        val fixture = compose.onNodeWithTag("navigation_focus_fixture")
        val tab = compose.onNodeWithTag("actual_navigation_tab")
        tab.assertIsNotFocused().assertHeightIsEqualTo(48.dp).assertHasClickAction()
        val originalBounds = tab.fetchSemanticsNode().boundsInRoot
        val before = fixture.captureToImage()
        saveProof("navigation-focus-before", before)
        tab.performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        tab.assertIsFocused().assertHeightIsEqualTo(48.dp).assertHasClickAction()
        assertEquals("Focus decoration must not change the semantic target", originalBounds,
            tab.fetchSemanticsNode().boundsInRoot)
        val after = fixture.captureToImage()
        saveProof("navigation-focus-after", after)

        val baseline = before.toPixelMap()
        val focused = after.toPixelMap()
        // At density 2 the 240×96px hit area starts at (80,48). The selected petrol
        // tab is a 54px capsule centered inside it; the focus stroke extends 1.25px.
        val radius = 27f
        var exteriorSamples = 0
        var visibleFocusPixels = 0
        for (y in 0 until 96) for (x in 0 until 240) {
            val nearestX = (x + 0.5f).coerceIn(radius, 240f - radius)
            val dx = x + 0.5f - nearestX
            val dy = y + 0.5f - 48f
            val outside = dx * dx + dy * dy > (radius + 2f) * (radius + 2f)
            val a = baseline[x + 80, y + 48]
            val b = focused[x + 80, y + 48]
            val difference = max(abs(a.red - b.red), max(abs(a.green - b.green), abs(a.blue - b.blue)))
            if (outside) {
                exteriorSamples++
                assertTrue("Focus must not shade the rectangular hit-area exterior at ($x,$y)", difference <= 1f / 255f)
            } else if (difference > 0.1f) visibleFocusPixels++
        }
        assertTrue("The check must include substantial top/bottom and rounded-corner exterior", exteriorSamples > 5_000)
        assertTrue("Actual focus must still draw the custom rounded ring", visibleFocusPixels > 100)
    }

    private fun saveProof(name: String, image: ImageBitmap) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val directory = File(instrumentation.targetContext.cacheDir, "kinno-glass-proof").apply { mkdirs() }
        val file = File(directory, "$name.png")
        file.outputStream().use { assertTrue(image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)) }
        instrumentation.sendStatus(0, Bundle().apply { putString("kinno_glass_image", file.absolutePath) })
    }
}
