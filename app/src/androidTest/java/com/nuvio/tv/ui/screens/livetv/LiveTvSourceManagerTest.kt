@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.nuvio.tv.ui.screens.livetv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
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

/** Production source controls with two synthetic records; no preferences or provider access. */
@RunWith(AndroidJUnit4::class)
class LiveTvSourceManagerTest {
    @get:Rule val compose = createComposeRule()

    @Test fun focusOnlyNavigatesAndExplicitRemoteToggleKeepsItsFocus() {
        val state = fixture()
        focus("source_entry_first")
        focus("source_toggle_first")
        compose.runOnIdle { assertEquals(0, state.actions) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithTag("source_toggle_first").assertIsFocused().assertTextEquals("Enable")
        compose.runOnIdle { assertEquals(1, state.actions) }
        compose.onNodeWithTag("source_entry_first").assertTextContains("Disabled", substring = true)
        listOf("toggle", "down", "remove").forEach {
            compose.onNodeWithTag("source_${it}_first").assertHeightIsAtLeast(48.dp)
        }
    }

    @Test fun explicitReorderKeepsRecordIdentityAndReturnsFocusAtBoundary() {
        val state = fixture()
        focus("source_up_second")
        compose.runOnIdle { assertEquals(0, state.actions) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitUntil(5_000) {
            runCatching { compose.onNodeWithTag("source_entry_second").assertIsFocused(); true }.getOrDefault(false)
        }
        compose.onNodeWithTag("source_up_second").assertIsNotEnabled()
        compose.runOnIdle {
            assertEquals(listOf("second", "first"), state.order)
            assertEquals(1, state.actions)
        }
        val second = compose.onNodeWithTag("source_entry_second").getUnclippedBoundsInRoot()
        val first = compose.onNodeWithTag("source_entry_first").getUnclippedBoundsInRoot()
        assertTrue(second.top < first.top)
    }

    @Test fun pointerHoverDoesNotToggleAndTapActivatesExactlyOnce() {
        val state = fixture()
        compose.onNodeWithTag("source_toggle_first").performMouseInput { moveTo(center) }
        compose.runOnIdle { assertEquals(0, state.actions) }
        compose.onNodeWithTag("source_toggle_first").performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, state.actions) }
        compose.onNodeWithTag("source_toggle_first").assertTextEquals("Enable")
    }

    private fun focus(tag: String) {
        compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.onNodeWithTag(tag).assertIsFocused()
    }

    private class Fixture {
        var order by mutableStateOf(listOf("first", "second"))
        var enabled by mutableStateOf(setOf("first", "second"))
        var actions = 0
    }

    private fun fixture(): Fixture {
        val fixture = Fixture()
        lateinit var inputMode: InputModeManager
        compose.setContent {
            inputMode = LocalInputModeManager.current
            NuvioTheme {
                LazyColumn(Modifier.width(360.dp).height(400.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(fixture.order, key = { _, id -> id }) { index, id ->
                        LiveTvSourceManagerRow(id, "Synthetic $id", "M3U URL", id in fixture.enabled,
                            index, fixture.order.size, true,
                            onEdit = { fixture.actions++ },
                            onToggle = {
                                fixture.actions++
                                fixture.enabled = if (id in fixture.enabled) fixture.enabled - id else fixture.enabled + id
                            },
                            onMove = { direction, restored ->
                                fixture.actions++
                                fixture.order = fixture.order.toMutableList().apply { add(index + direction, removeAt(index)) }
                                restored()
                            },
                            onRemove = { fixture.actions++ })
                    }
                }
            }
        }
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        return fixture
    }
}
