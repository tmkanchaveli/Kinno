@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real settings helpers in a bounded two-pane workspace; synthetic actions only, no ViewModel or IO. */
@RunWith(AndroidJUnit4::class)
class SettingsGlassLayoutTest {
    @get:Rule val compose = createComposeRule()
    private val actionFocus = FocusRequester()
    private val otherRailFocus = FocusRequester()
    private lateinit var input: InputModeManager
    private var actionClicks = 0
    private var disabledClicks = 0
    private var railClicks = 0
    private var selectedRail by mutableStateOf("Watch party")

    @Test fun pillsPreserveSelectionAndActionsHaveOnePointerOrRemoteActivation() {
        show(fontScale = 1f)
        val watch = compose.onNodeWithTag("watch_rail")
        watch.assertIsSelected().assertHasClickAction()
        assertEquals(Role.Tab, watch.fetchSemanticsNode().config[SemanticsProperties.Role])
        compose.onAllNodes(hasContentDescription("Watch party")).assertCountEquals(1)
        compose.runOnIdle {
            assertTrue(input.requestInputMode(InputMode.Keyboard))
            assertTrue(otherRailFocus.requestFocus())
        }
        compose.onNodeWithTag("other_rail").assertIsFocused().assertIsNotSelected()
        watch.assertIsSelected() // The parent controls selection; focus alone cannot erase it.
        assertRailLabelComplete("other_rail")
        watch.performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, railClicks) }

        val action = compose.onNodeWithTag("join_action")
        action.assertHeightIsAtLeast(48.dp).performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(1, actionClicks)
            assertTrue(input.requestInputMode(InputMode.Keyboard))
            assertTrue(actionFocus.requestFocus())
        }
        action.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(2, actionClicks) }
        assertEquals(Role.Button, action.fetchSemanticsNode().config[SemanticsProperties.Role])
        compose.onAllNodes(hasClickAction() and (hasTestTag("join_action") or hasAnyAncestor(hasTestTag("join_action"))),
            useUnmergedTree = true).assertCountEquals(1)
        compose.onNodeWithTag("disabled_action").assertIsNotEnabled()
            .assertHeightIsAtLeast(48.dp).performTouchInput { click() }
        compose.runOnIdle { assertEquals(0, disabledClicks); assertEquals(2, actionClicks) }
    }

    @Test fun increasedTextFitsTheBoundedWorkspaceWithoutIconOrChevronCollisions() {
        show(fontScale = 1.3f)
        val workspace = bounds("workspace")
        val rail = bounds("rail")
        val detail = bounds("detail")
        assertEquals(220f, rail.width, 0.5f)
        assertTrue("Rail and detail stay separate", rail.right <= detail.left)
        assertContained("Detail pane", detail, workspace)

        for (tag in listOf("watch_rail", "other_rail")) {
            val pill = compose.onNodeWithTag(tag).assertHeightIsAtLeast(48.dp).fetchSemanticsNode().boundsInRoot
            val icon = descendant("settings_rail_icon", tag).fetchSemanticsNode().boundsInRoot
            val label = descendant("settings_rail_label", tag).fetchSemanticsNode().boundsInRoot
            val arrow = descendant("settings_rail_chevron", tag).fetchSemanticsNode().boundsInRoot
            listOf("icon" to icon, "label" to label, "chevron" to arrow).forEach { (part, area) ->
                assertContained("$tag $part", area, pill)
            }
            assertTrue("$tag icon does not overlap label", icon.right <= label.left + 0.5f)
            assertTrue("$tag label does not overlap chevron", label.right <= arrow.left + 0.5f)
        }
        // Larger text wraps statically, keeping the full accessible name and complete visible lines.
        assertRailLabelComplete("other_rail")
        compose.onNodeWithTag("other_rail").assertContentDescriptionEquals("Content & Discovery")

        val header = bounds("detail_header")
        val action = compose.onNodeWithTag("join_action").assertHeightIsAtLeast(48.dp).fetchSemanticsNode().boundsInRoot
        val disabled = compose.onNodeWithTag("disabled_action").assertHeightIsAtLeast(48.dp).fetchSemanticsNode().boundsInRoot
        assertTrue("Header never overlaps the action", header.bottom <= action.top + 0.5f)
        assertTrue("Actions never overlap", action.bottom <= disabled.top + 0.5f)
        assertContained("Action", action, detail)
        assertContained("Disabled action", disabled, detail)
        val leading = descendant(SettingsTestTags.ROW_ICON, "join_action").fetchSemanticsNode().boundsInRoot
        val title = compose.onNodeWithText(ACTION_TITLE, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val subtitle = compose.onNodeWithText(ACTION_SUBTITLE, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val chevron = descendant("settings_action_chevron", "join_action").fetchSemanticsNode().boundsInRoot
        listOf(leading, title, subtitle, chevron).forEach { assertContained("Action content", it, action) }
        assertTrue("Leading icon stays before action text", leading.right <= minOf(title.left, subtitle.left) + 0.5f)
        assertTrue("Action text stays before trailing chevron", maxOf(title.right, subtitle.right) <= chevron.left + 0.5f)
        assertTrue("Action title and description do not overlap", title.bottom <= subtitle.top + 0.5f)
        listOf("Watch party", HEADER_SUBTITLE).forEach { assertCompleteText(it, "detail_header") }
        listOf(ACTION_TITLE, ACTION_SUBTITLE).forEach { assertCompleteText(it, "join_action") }
    }

    private fun show(fontScale: Float) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                input = LocalInputModeManager.current
                NuvioTheme() {
                    SettingsWorkspaceSurface(Modifier.requiredSize(960.dp, 410.dp).testTag("workspace")) {
                        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                            Column(Modifier.width(220.dp).fillMaxHeight().testTag("rail"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                SettingsRailButton("Watch party", selectedRail == "Watch party",
                                    onClick = { railClicks++; selectedRail = "Watch party" },
                                    modifier = Modifier.testTag("watch_rail"), icon = Icons.Rounded.Groups)
                                SettingsRailButton("Content & Discovery", selectedRail == "Content & Discovery",
                                    onClick = { railClicks++; selectedRail = "Content & Discovery" },
                                    modifier = Modifier.testTag("other_rail"), focusRequester = otherRailFocus,
                                    icon = Icons.Rounded.Palette)
                            }
                            Column(Modifier.weight(1f).fillMaxHeight().testTag("detail"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                SettingsDetailHeader("Watch party", HEADER_SUBTITLE, Modifier.testTag("detail_header"))
                                SettingsActionRow(ACTION_TITLE, ACTION_SUBTITLE, onClick = { actionClicks++ },
                                    modifier = Modifier.testTag("join_action").focusRequester(actionFocus), leadingIcon = Icons.Rounded.Groups)
                                SettingsActionRow("Unavailable action", "Requires a configured connection", onClick = { disabledClicks++ },
                                    modifier = Modifier.testTag("disabled_action"), enabled = false, leadingIcon = Icons.Rounded.Groups)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun bounds(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    private fun descendant(tag: String, parent: String) = compose.onNode(
        hasTestTag(tag) and hasAnyAncestor(hasTestTag(parent)), useUnmergedTree = true)
    private fun assertContained(name: String, child: Rect, parent: Rect) {
        assertTrue("$name lies within its parent", child.left >= parent.left - 0.5f && child.top >= parent.top - 0.5f &&
            child.right <= parent.right + 0.5f && child.bottom <= parent.bottom + 0.5f)
    }
    private fun assertRailLabelComplete(parent: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        descendant("settings_rail_label", parent).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertTrue("Full category label is visible without ellipsis", layouts.isNotEmpty() && layouts.all { result ->
            !result.hasVisualOverflow && (0 until result.lineCount).all { !result.isLineEllipsized(it) }
        })
    }
    private fun assertCompleteText(value: String, parent: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNode(hasText(value) and hasAnyAncestor(hasTestTag(parent)), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertTrue("$value has complete, unclipped lines", layouts.isNotEmpty() && layouts.all { layout ->
            !layout.hasVisualOverflow && (0 until layout.lineCount).all { line ->
                !layout.isLineEllipsized(line) && layout.getLineTop(line) >= 0f && layout.getLineBottom(line) <= layout.size.height
            }
        })
    }

    private companion object {
        const val HEADER_SUBTITLE = "Join friends with a party code"
        const val ACTION_TITLE = "Join a private watch party"
        const val ACTION_SUBTITLE = "Enter the 6-character code your friend shared to join the same stream."
    }
}
