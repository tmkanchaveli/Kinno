package com.nuvio.tv.ui.util

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TvPointerActivationTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun firstTouchActivatesAnUnfocusedTvButtonExactlyOnce() {
        var clicks = 0
        val initialFocus = FocusRequester()
        compose.setContent {
            MaterialTheme {
                Column {
                    Button(onClick = {}, modifier = Modifier.focusRequester(initialFocus)) { Text("Initially focused") }
                    Button(
                        onClick = { clicks++ },
                        modifier = Modifier.testTag("target").tvPointerActivation { clicks++ },
                    ) { Text("Touch target") }
                }
                LaunchedEffect(Unit) { initialFocus.requestFocus() }
            }
        }
        compose.onNodeWithTag("target").assertIsNotFocused().performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, clicks) }
    }

    @Test
    fun dpadStillActivatesTheTvButtonExactlyOnce() {
        var clicks = 0
        val focus = FocusRequester()
        compose.setContent {
            MaterialTheme {
                Button(
                    onClick = { clicks++ },
                    modifier = Modifier.focusRequester(focus).testTag("target").tvPointerActivation { clicks++ },
                ) { Text("Remote target") }
                LaunchedEffect(Unit) { focus.requestFocus() }
            }
        }
        compose.onNodeWithTag("target").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(1, clicks) }
    }

    @Test
    fun disablingTheControlStopsPointerCallbacksAfterRecomposition() {
        var clicks = 0
        val enabled = mutableStateOf(true)
        compose.setContent {
            MaterialTheme {
                Button(
                    onClick = { clicks++ },
                    enabled = enabled.value,
                    modifier = Modifier.testTag("target").tvPointerActivation(enabled = enabled.value) { clicks++ },
                ) { Text("Disable target") }
            }
        }
        compose.runOnIdle { enabled.value = false }
        compose.onNodeWithTag("target").performTouchInput { click() }
        compose.runOnIdle { assertEquals(0, clicks) }
        compose.runOnIdle { enabled.value = true }
        compose.onNodeWithTag("target").performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, clicks) }
    }

    @Test
    fun scrollingAcrossAnActivatableItemDoesNotClickIt() {
        var clicks = 0
        var scrollPosition: () -> Int = { 0 }
        compose.setContent {
            MaterialTheme {
                val state = rememberScrollState()
                scrollPosition = { state.value }
                Column(Modifier.height(180.dp).verticalScroll(state)) {
                    Box(Modifier.size(180.dp).testTag("target").tvPointerActivation { clicks++ })
                    Box(Modifier.size(180.dp))
                    Box(Modifier.size(180.dp))
                }
            }
        }
        compose.onNodeWithTag("target").performTouchInput { swipeUp() }
        compose.runOnIdle {
            assertEquals(0, clicks)
            assertTrue("The parent must still scroll", scrollPosition() > 0)
        }
    }

    @Test
    fun recompositionUsesTheLatestCallbackWithoutRecreatingThePointerModifier() {
        var oldCalls = 0
        var newCalls = 0
        val callback = mutableStateOf<() -> Unit>({ oldCalls++ })
        compose.setContent {
            MaterialTheme {
                Button(
                    onClick = callback.value,
                    modifier = Modifier.testTag("target").tvPointerActivation(onClick = callback.value),
                ) { Text("Updated target") }
            }
        }
        compose.runOnIdle { callback.value = { newCalls++ } }
        compose.onNodeWithTag("target").performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(0, oldCalls)
            assertEquals(1, newCalls)
        }
    }

    @Test
    fun pointerLongPressInvokesOnlyTheLongClickCallback() {
        var clicks = 0
        var longClicks = 0
        compose.setContent {
            MaterialTheme {
                Button(
                    onClick = { clicks++ },
                    onLongClick = { longClicks++ },
                    modifier = Modifier.testTag("target").tvPointerActivation(onLongClick = { longClicks++ }) { clicks++ },
                ) { Text("Long press target") }
            }
        }
        compose.onNodeWithTag("target").performTouchInput { longClick() }
        compose.runOnIdle {
            assertEquals(0, clicks)
            assertEquals(1, longClicks)
        }
    }
}
