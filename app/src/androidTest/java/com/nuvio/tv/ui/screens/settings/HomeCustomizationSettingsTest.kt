@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
package com.nuvio.tv.ui.screens.settings

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.math.floor
import kotlin.math.ceil
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.domain.model.HomeCustomizationPreferences
import com.nuvio.tv.ui.screens.home.HOME_NETWORK_ROW_KEY
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeCustomizationSettingsTest {
    @get:Rule val compose = createComposeRule()
    private var prefs by mutableStateOf(HomeCustomizationPreferences())
    private lateinit var input: InputModeManager
    private var proofSequence = 0
    private fun render() = compose.setContent {
        input = LocalInputModeManager.current
        NuvioTheme { HomeCustomizationEditor(prefs, {},
            onChange = { group, id, movement -> prefs = changeHomeCustomization(prefs, group, id, movement) },
            onReset = { prefs = HomeCustomizationPreferences() }) }
    }
    @Test fun remoteReorderKeepsTheMovedControlFocusedAndVisibilityDoesNotReorder() {
        render()
        compose.runOnIdle { assertTrue(input.requestInputMode(InputMode.Keyboard)) }
        val down = compose.onNodeWithTag("home_customize_${HOME_NETWORK_ROW_KEY}_down")
        down.performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        down.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
        down.assertIsFocused()
        assertContentCentered("home_customize_${HOME_NETWORK_ROW_KEY}_down", "home_customize_${HOME_NETWORK_ROW_KEY}_down_glyph")
        compose.runOnIdle { assertEquals(1, prefs.sectionOrder.indexOf(HOME_NETWORK_ROW_KEY)) }
        val toggle = compose.onNodeWithTag("home_customize_${HOME_NETWORK_ROW_KEY}_visibility")
        toggle.performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        assertContentCentered("home_customize_${HOME_NETWORK_ROW_KEY}_visibility", "home_customize_${HOME_NETWORK_ROW_KEY}_visibility_label")
        val visibilityBounds = toggle.fetchSemanticsNode().boundsInRoot
        toggle.performKeyInput { pressKey(Key.DirectionCenter) }
        toggle.assertIsFocused()
        assertEquals(visibilityBounds, toggle.fetchSemanticsNode().boundsInRoot)
        assertContentCentered("home_customize_${HOME_NETWORK_ROW_KEY}_visibility", "home_customize_${HOME_NETWORK_ROW_KEY}_visibility_label")
        compose.runOnIdle {
            assertTrue(HOME_NETWORK_ROW_KEY in prefs.hiddenSections)
            assertEquals(1, prefs.sectionOrder.indexOf(HOME_NETWORK_ROW_KEY))
        }
    }
    @Test fun pointerCanManageIndependentTabsAndRestoreAllDefaults() {
        render()
        compose.onNodeWithTag("home_customize_group_NETWORKS").performTouchInput { click() }
        compose.onNodeWithTag("home_customize_213_visibility").performTouchInput { click() }
        compose.runOnIdle { assertEquals(setOf(213), prefs.hiddenNetworks); assertTrue(prefs.hiddenGenres.isEmpty()) }
        compose.onNodeWithTag("home_customize_group_GENRES").performTouchInput { click() }
        compose.onNodeWithTag("home_customize_28_visibility").performTouchInput { click() }
        compose.runOnIdle { assertEquals(setOf(28), prefs.hiddenGenres); assertEquals(setOf(213), prefs.hiddenNetworks) }
        compose.onNodeWithText("Restore all defaults").performTouchInput { click() }
        compose.runOnIdle { assertEquals(HomeCustomizationPreferences(), prefs) }
    }
    private fun assertContentCentered(control: String, content: String) {
        val button = compose.onNodeWithTag(control)
        val bounds = button.fetchSemanticsNode().boundsInRoot
        val inner = compose.onNodeWithTag(content, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals("Content x center", bounds.center.x, inner.center.x, 1f)
        assertEquals("Content y center", bounds.center.y, inner.center.y, 1f)
        // Verify the visible glyph, not just a correctly positioned but internally padded Text box.
        val capture = button.captureToImage()
        val proofDir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "settings-control-proof").apply { mkdirs() }
        File(proofDir, "${proofSequence++}-$control.png").outputStream().use { stream ->
            assertTrue(capture.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, stream))
        }
        File(proofDir, "geometry.txt").appendText("$control button=$bounds content=$inner\n")
        val pixels = capture.toPixelMap()
        var left = pixels.width; var top = pixels.height; var right = -1; var bottom = -1
        // The saved failing PNG proved the rounded focus rim enters a broad button ROI.
        // Geometry above independently requires the content box to share the button's center;
        // inspect its actual pixels, excluding unrelated focus paint, without relaxing tolerance.
        val scaleX = pixels.width / bounds.width
        val scaleY = pixels.height / bounds.height
        val xStart = floor((inner.left - bounds.left) * scaleX).toInt().coerceIn(0, pixels.width)
        val xEnd = ceil((inner.right - bounds.left) * scaleX).toInt().coerceIn(0, pixels.width)
        val yStart = floor((inner.top - bounds.top) * scaleY).toInt().coerceIn(0, pixels.height)
        val yEnd = ceil((inner.bottom - bounds.top) * scaleY).toInt().coerceIn(0, pixels.height)
        for (y in yStart until yEnd) {
            for (x in xStart until xEnd) {
                val c = pixels[x, y]
                if (c.red > .82f && c.green > .80f && c.blue > .74f) {
                    left = minOf(left, x); right = maxOf(right, x); top = minOf(top, y); bottom = maxOf(bottom, y)
                }
            }
        }
        assertTrue("Readable glyph is present", right > left && bottom > top)
        assertEquals("Visible glyph x center", pixels.width / 2f, (left + right + 1) / 2f, 3f)
        assertEquals("Visible glyph y center", pixels.height / 2f, (top + bottom + 1) / 2f, 4f)
    }

}
