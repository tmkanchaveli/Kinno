package com.nuvio.tv.ui.screens.home

import android.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ModernHeroButtonSurfaceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun libraryShortcutIsReadableAndReachableAt150Percent() = checkLibraryShortcut(1.5f)

    @Test fun libraryShortcutIsReadableAndReachableAt200Percent() = checkLibraryShortcut(2f)

    private fun checkLibraryShortcut(fontScale: Float) {
        val details = FocusRequester()
        var opened = 0
        lateinit var input: InputModeManager
        compose.setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, fontScale)
            ) {
                input = LocalInputModeManager.current
                NuvioTheme {
                    Box(Modifier.size(330.dp, 80.dp).testTag("actions_bounds")) {
                        ModernHeroActions(
                            onResume = {}, onDetails = {}, onEnterContent = {},
                            detailsFocusRequester = details, onLibrary = { opened++ }
                        )
                    }
                }
            }
        }
        compose.onNodeWithTag("hero_details_action").assertIsDisplayed().assertTextEquals(
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.getString(com.nuvio.tv.R.string.tmdb_details_title)
        )
        val library = compose.onNodeWithTag("hero_library_action")
        library.assertContentDescriptionEquals(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
            .targetContext.getString(com.nuvio.tv.R.string.nav_library))
        library.assertIsDisplayed().assertTextEquals(
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.getString(com.nuvio.tv.R.string.nav_library)
        )
        val bounds = compose.onNodeWithTag("actions_bounds").getUnclippedBoundsInRoot()
        val label = compose.onNodeWithText(
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.getString(com.nuvio.tv.R.string.nav_library),
            useUnmergedTree = true
        )
        val layout = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        label.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
        org.junit.Assert.assertFalse(layout.single().hasVisualOverflow)
        org.junit.Assert.assertTrue(library.getUnclippedBoundsInRoot().right <= bounds.right)
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); details.requestFocus() }
        compose.onNodeWithTag("hero_details_action").performKeyInput { pressKey(Key.DirectionRight) }
        library.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(1, opened) }
    }

    @Test fun retainedHeroControlsOnlyReceiveFocusAndActivationWhileAvailable() {
        val available = mutableStateOf(false)
        val title = mutableStateOf("First film")
        val activated = mutableListOf<String>()
        val detailsFocus = FocusRequester()
        val shelfFocus = FocusRequester()
        lateinit var input: InputModeManager
        compose.setContent { NuvioTheme {
            input = LocalInputModeManager.current
            val displayed = title.value
            Column(Modifier.fillMaxSize()) {
                ModernHeroActions(
                    onResume = { activated += "Resume $displayed" },
                    onDetails = { activated += "Details $displayed" },
                    onEnterContent = { shelfFocus.requestFocus() },
                    detailsFocusRequester = detailsFocus,
                    available = available,
                )
                Box(Modifier.size(64.dp).focusRequester(shelfFocus)
                    .focusProperties { up = detailsFocus }.testTag("shelf").focusable())
            }
        } }
        val shelf = compose.onNodeWithTag("shelf")
        val details = compose.onNodeWithTag("hero_details_action")
        val resume = compose.onNodeWithTag("hero_primary_action")
        val screen = compose.onRoot()
        compose.runOnIdle {
            input.requestInputMode(InputMode.Keyboard)
            org.junit.Assert.assertTrue(shelfFocus.requestFocus())
        }
        shelf.assertIsFocused()
        screen.performKeyInput { pressKey(Key.DirectionUp) }
        shelf.assertIsFocused()
        details.assertIsNotDisplayed()
        resume.assertIsNotDisplayed()

        compose.runOnIdle { available.value = true }
        screen.performKeyInput { pressKey(Key.DirectionUp) }
        details.assertIsFocused()
        val detailsNode = details.fetchSemanticsNode()
        val detailsCenter = detailsNode.boundsInRoot.center
        val cachedAccessibilityClick = requireNotNull(detailsNode.config[SemanticsActions.OnClick].action)
        screen.performKeyInput { pressKey(Key.DirectionDown) }
        shelf.assertIsFocused()
        compose.runOnIdle {
            available.value = false
            title.value = "Second film"
        }
        details.assertIsNotDisplayed()
        screen.performTouchInput { click(detailsCenter) }
        compose.runOnIdle {
            cachedAccessibilityClick()
            assertEquals(emptyList<String>(), activated)
            available.value = true
        }
        details.performSemanticsAction(SemanticsActions.OnClick) { it() }
        resume.performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(listOf("Details Second film", "Resume Second film"), activated)
        }
    }

    @Test fun resumeUsesAQuietBlueGreySurfaceAndRetainsItsPlaybackAction() {
        var resumed = false
        compose.setContent { NuvioTheme {
            ModernHeroActions(onResume = { resumed = true }, onDetails = {}, onEnterContent = {})
        } }
        val button = compose.onNodeWithTag("hero_primary_action")
        val label = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
            .getString(com.nuvio.tv.R.string.cw_resume)
        button.assertTextEquals(label)
        val bitmap = button.captureToImage().asAndroidBitmap()
        val background = bitmap.getPixel(bitmap.width / 2, bitmap.height / 4)
        org.junit.Assert.assertTrue("Petrol Resume stays blue-grey", Color.blue(background) > Color.red(background))
        button.performClick()
        compose.runOnIdle { org.junit.Assert.assertTrue(resumed) }
    }

    @Test fun focusedAndPressedInfoButtonDoesNotPaintBlackRectangularCorners() {
        val focus = FocusRequester()
        lateinit var input: InputModeManager
        compose.setContent { NuvioTheme {
            input = LocalInputModeManager.current
            Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFF195C36))) {
                ModernHeroActions(onResume = {}, onDetails = {}, onEnterContent = {}, detailsFocusRequester = focus)
            }
        } }
        val button = compose.onNodeWithTag("hero_details_action")
        fun assertCorners() {
            val bitmap = button.captureToImage().asAndroidBitmap()
            listOf(1 to 1, bitmap.width - 2 to 1, 1 to bitmap.height - 2,
                bitmap.width - 2 to bitmap.height - 2).forEach { (x, y) ->
                assertEquals("Rounded control leaves background visible at corner ($x,$y)",
                    Color.rgb(25, 92, 54), bitmap.getPixel(x, y))
            }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); focus.requestFocus() }
        button.assertIsFocused(); assertCorners()
        button.performTouchInput { down(center) }; assertCorners()
        button.performTouchInput { up() }
    }
}
