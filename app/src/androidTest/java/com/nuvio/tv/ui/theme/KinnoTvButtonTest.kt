package com.nuvio.tv.ui.theme

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import com.nuvio.tv.domain.model.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

internal fun SemanticsNodeInteraction.saveControlFixture(name: String) {
    if (InstrumentationRegistry.getArguments().getString("kinnoCaptureFixtures") != "true") return
    val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
    val directory = File(cache, "control-fixtures").apply { mkdirs() }
    File(directory, "$name.png").outputStream().use { out ->
        assertTrue(captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, out))
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@RunWith(AndroidJUnit4::class)
class KinnoTvButtonTest {
    @get:Rule val compose = createComposeRule()

    @Test fun insetIconKeepsItsCenterAndClearanceWhenFocused() {
        val first = FocusRequester()
        lateinit var input: InputModeManager
        var clicks = 0
        compose.setContent {
            NuvioTheme {
                input = LocalInputModeManager.current
                Row(Modifier.background(Color.Black)) {
                    KinnoTvIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", { clicks++ },
                        modifier = Modifier.testTag("back-target").focusRequester(first))
                }
            }
        }
        val target = compose.onNodeWithTag("back-target").assertHasClickAction()
        val glyph = compose.onNodeWithContentDescription("Back", useUnmergedTree = true)
        fun checkGeometry() {
            target.assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
            glyph.assertWidthIsEqualTo(20.dp).assertHeightIsEqualTo(20.dp)
            val center = target.fetchSemanticsNode().boundsInRoot.center
            val glyphCenter = glyph.fetchSemanticsNode().boundsInRoot.center
            assertEquals(center.x, glyphCenter.x, 0.5f)
            assertEquals(center.y, glyphCenter.y, 0.5f)
            val image = target.captureToImage().asAndroidBitmap()
            val x = image.width / 2
            // At 3dp the divider-facing edge stays clear; at 9dp the disc has begun.
            assertEquals(Color.Black.toArgb(), image.getPixel(x, image.height * 45 / 48))
            assertTrue(image.getPixel(x, image.height * 39 / 48) != Color.Black.toArgb())
        }
        checkGeometry()
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); first.requestFocus() }
        target.assertIsFocused()
        checkGeometry()
        target.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(1, clicks) }
    }

    @Test fun fixedSizeActionCentersItsLabelOnBothAxes() {
        compose.setContent {
            NuvioTheme {
                KinnoTvButton({}, Modifier.size(160.dp, 48.dp).testTag("action")) {
                    Text("Edit", Modifier.testTag("label"))
                }
            }
        }
        val target = compose.onNodeWithTag("action").assertHasClickAction().fetchSemanticsNode().boundsInRoot
        val label = compose.onNodeWithTag("label", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals(target.center.x, label.center.x, 1f)
        assertEquals(target.center.y, label.center.y, 1f)
    }

    @Test fun remoteFocusMovesTheOutlineWithoutResizingAndOnlyEnabledActionsFire() {
        val first = FocusRequester()
        lateinit var input: InputModeManager
        val enabled = mutableStateOf(true)
        val actions = mutableListOf<String>()
        compose.setContent {
            NuvioTheme {
                input = LocalInputModeManager.current
                Row(Modifier.testTag("actions").background(KinnoPetrol.Ground).padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    KinnoTvButton({ actions += "Edit" }, Modifier.size(128.dp, 48.dp).focusRequester(first)) { Text("Edit") }
                    KinnoTvButton({ actions += "Save" }, Modifier.size(128.dp, 48.dp), primary = true,
                        enabled = enabled.value) { Text("Save") }
                }
            }
        }
        compose.runOnIdle {
            input.requestInputMode(InputMode.Keyboard)
            first.requestFocus()
        }
        val edit = compose.onNodeWithText("Edit")
        val save = compose.onNodeWithText("Save")
        val group = compose.onNodeWithTag("actions")
        edit.assertIsFocused().assertHasClickAction()
        val initialBounds = save.getUnclippedBoundsInRoot()
        val before = group.captureToImage().asAndroidBitmap()
        group.saveControlFixture("edit-focused")
        edit.performKeyInput { pressKey(Key.DirectionRight) }
        save.assertIsFocused().assertHasClickAction()
        val after = group.captureToImage().asAndroidBitmap()
        group.saveControlFixture("save-focused")
        assertEquals(initialBounds, save.getUnclippedBoundsInRoot())
        // The empty margin in the parent capture includes the border drawn outside the target.
        val ivory = KinnoPetrol.Ivory.toArgb()
        fun countIvory(image: Bitmap, columns: IntRange): Int =
            columns.sumOf { x -> (0 until image.height).count { y -> image.getPixel(x, y) == ivory } }
        val left = 0 until before.width / 2
        val right = before.width / 2 until before.width
        assertTrue("Focus leaves Edit", countIvory(before, left) > countIvory(after, left) + 20)
        assertTrue("Focus reaches Save", countIvory(after, right) > countIvory(before, right) + 20)
        save.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(listOf("Save"), actions)
            enabled.value = false
        }
        save.assertIsNotEnabled().performTouchInput { click() }
        compose.runOnIdle { assertEquals(listOf("Save"), actions) }
    }

    @Test fun nonPetrolThemeKeepsTheCallersContainerColor() {
        compose.setContent {
            NuvioTheme(appTheme = AppTheme.OCEAN) {
                KinnoTvButton({}, Modifier.size(128.dp, 48.dp), colors = ButtonDefaults.colors(
                    containerColor = Color.Magenta, focusedContainerColor = Color.Magenta,
                )) { Text("Edit") }
            }
        }
        val image = compose.onNodeWithText("Edit").captureToImage().asAndroidBitmap()
        assertEquals(Color.Magenta.toArgb(), image.getPixel(image.width / 4, image.height / 2))
    }
}
