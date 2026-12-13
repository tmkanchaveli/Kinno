@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.livetv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Production action wrappers: smaller material must not shrink the actual input target. */
@RunWith(AndroidJUnit4::class)
class LiveTvActionLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun visibleIconAndLabelGroupsAreCenteredInsideToolbarAndProgrammeActions() {
        val toolbar = listOf("Search", "Refresh", "Sources")
        val programme = listOf("Watch live", "Add favourite", "Guide")
        var density = 1f
        compose.setContent {
            density = LocalDensity.current.density
            NuvioTheme {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        toolbar.forEach { label ->
                            LiveTvButton({}, Modifier.width(120.dp), pill = true) {
                                LiveTvActionLabel(Icons.Outlined.Search, label)
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        programme.forEachIndexed { index, label ->
                            LiveTvButton({}, Modifier.width(156.dp), pill = index != 0, primary = index == 0) {
                                LiveTvActionLabel(Icons.Outlined.Search, label)
                            }
                        }
                    }
                }
            }
        }
        (toolbar + programme).forEach { label ->
            val button = compose.onNodeWithText(label).assertHeightIsEqualTo(48.dp)
                .fetchSemanticsNode().boundsInRoot
            val group = compose.onNodeWithTag("live_tv_action_content_$label", useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            assertEquals("$label icon/text group horizontal center", button.center.x, group.center.x, density * 0.5f)
            assertEquals("$label icon/text group vertical center", button.center.y, group.center.y, density * 0.5f)
            val text = compose.onNodeWithText(label, useUnmergedTree = true)
            val textBounds = text.fetchSemanticsNode().boundsInRoot
            assertTrue("$label glyph area fits within the optical surface",
                textBounds.top >= button.top + 5 * density && textBounds.bottom <= button.bottom - 5 * density)
            val layouts = mutableListOf<TextLayoutResult>()
            text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertTrue("$label has a complete, unclipped text layout", layouts.isNotEmpty() && layouts.all {
                it.lineCount == 1 && !it.hasVisualOverflow && !it.isLineEllipsized(0) &&
                    it.getLineTop(0) >= 0f && it.getLineBottom(0) <= it.size.height
            })
        }
    }

    @Test fun equalToolbarActionsKeepFullTargetsAndOnePointerOrRemoteActivation() {
        var clicks = 0
        val focus = FocusRequester()
        lateinit var inputMode: InputModeManager
        compose.setContent {
            inputMode = LocalInputModeManager.current
            NuvioTheme {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    listOf("Search", "Refresh", "Sources").forEachIndexed { index, label ->
                        LiveTvButton({ clicks++ }, Modifier.width(120.dp)
                            .then(if (index == 0) Modifier.focusRequester(focus) else Modifier), pill = true) {
                            LiveTvActionLabel(Icons.Outlined.Search, label)
                        }
                    }
                }
            }
        }
        listOf("Search", "Refresh", "Sources").forEach {
            compose.onNodeWithText(it).assertWidthIsEqualTo(120.dp).assertHeightIsEqualTo(48.dp)
        }
        // Top of the hit box lies outside the 38 dp glass fill, but is still actionable.
        compose.onNodeWithText("Search").performTouchInput { click(Offset(center.x, 1f)) }
        compose.runOnIdle {
            assertEquals(1, clicks)
            inputMode.requestInputMode(InputMode.Keyboard)
            focus.requestFocus()
        }
        compose.onNodeWithText("Search").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(2, clicks) }
    }

    @Test fun disabledPrimaryActionCannotFireThroughDecorativeGlass() {
        var clicks = 0
        compose.setContent {
            NuvioTheme {
                LiveTvButton({ clicks++ }, Modifier.width(156.dp), primary = true, enabled = false) {
                    LiveTvActionLabel(Icons.Outlined.Search, "Watch live")
                }
            }
        }
        compose.onNodeWithText("Watch live").assertIsNotEnabled()
            .assertWidthIsEqualTo(156.dp).assertHeightIsEqualTo(48.dp)
            .performTouchInput { click() }
        compose.runOnIdle { assertEquals(0, clicks) }
    }
}
