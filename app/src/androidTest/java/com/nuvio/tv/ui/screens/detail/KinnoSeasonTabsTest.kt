@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
package com.nuvio.tv.ui.screens.detail

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KinnoSeasonTabsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun normalTargetsKeepCompleteLabels() = geometry(1f, LayoutDirection.Ltr)
    @Test fun largerTargetsKeepCompleteLabels() = geometry(1.3f, LayoutDirection.Ltr)
    @Test fun maximumRtlTargetsKeepCompleteLabels() = geometry(2f, LayoutDirection.Rtl)

    private fun geometry(scale: Float, direction: LayoutDirection) {
        compose.setContent { NuvioTheme {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, scale), LocalLayoutDirection provides direction) {
                SeasonTabs(listOf(1,2,0), 1, {}, selectedTabFocusRequester = FocusRequester(), compact = true)
            }
        } }
        val tabs = compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        tabs.assertCountEquals(3)
        repeat(3) { index ->
            val bounds=tabs[index].getUnclippedBoundsInRoot()
            assertTrue("Slim season target is at least 40dp", bounds.bottom - bounds.top >= 40.dp)
        }
        for (label in listOf("Season 1", "Season 2", "Specials")) {
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
            assertTrue("Complete season label at $scale", layouts.isNotEmpty() && layouts.none { it.hasVisualOverflow })
            val tab = compose.onNodeWithText(label).getUnclippedBoundsInRoot()
            val text = compose.onNodeWithText(label, useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertEquals("Season label centred horizontally", (tab.left.value + tab.right.value) / 2f,
                (text.left.value + text.right.value) / 2f, .6f)
            assertEquals("Season label centred vertically", (tab.top.value + tab.bottom.value) / 2f,
                (text.top.value + text.bottom.value) / 2f, .6f)
        }
    }

    @Test fun directionalSeasonSelectionStillEntersEpisodesAndKeepsMenuAction() {
        var selected by mutableIntStateOf(1)
        var menuSeason: Int? = null
        val selectedFocus = FocusRequester()
        val episodeFocus = FocusRequester()
        compose.setContent { NuvioTheme {
            LocalInputModeManager.current.requestInputMode(InputMode.Keyboard)
            Column {
                SeasonTabs(listOf(1,2), selected, { selected = it }, onSeasonLongPress = { menuSeason = it },
                    selectedTabFocusRequester = selectedFocus, downFocusRequester = episodeFocus, compact = true)
                Button(onClick = {}, modifier = Modifier.focusRequester(episodeFocus).testTag("episodes")) { Text("Episodes") }
            }
        } }
        compose.runOnIdle { selectedFocus.requestFocus() }
        compose.onNodeWithText("Season 1").performKeyInput { pressKey(Key.DirectionRight) }
        compose.waitUntil(2000) { selected == 2 }
        compose.onNodeWithText("Season 2").assertIsFocused().assertIsSelected()
        compose.onNodeWithText("Season 2").performKeyInput { pressKey(Key.Menu) }
        compose.runOnIdle { assertEquals(2, menuSeason) }
        compose.onNodeWithText("Season 2").performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithTag("episodes").assertIsFocused()
    }
}
