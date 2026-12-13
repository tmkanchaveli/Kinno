package com.nuvio.tv.ui.screens.account

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InputFieldImeNavigationTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun remoteEditingDoneReturnsFocusToTheFieldAndOneDownReachesTheNextControl() {
        val name = mutableStateOf("")
        var doneCalls = 0
        showForm(name) { doneCalls++ }

        compose.onNodeWithTag("name").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        nameEditor().assertIsFocused().performTextInput("Test playlist")
        nameEditor().performImeAction()

        compose.runOnIdle {
            assertEquals("Test playlist", name.value)
            assertEquals(1, doneCalls)
        }
        nameEditor().assertIsNotFocused()
        compose.onNodeWithTag("name").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithTag("url").assertIsFocused()
    }

    @Test
    fun touchEditingDoneFinishesOnceAndDoesNotTrapSubsequentDpadNavigation() {
        val name = mutableStateOf("")
        var doneCalls = 0
        showForm(name) { doneCalls++ }

        compose.onNodeWithTag("name").performTouchInput { click() }
        nameEditor().assertIsFocused().performTextInput("Touch playlist")
        nameEditor().performImeAction()

        compose.runOnIdle {
            assertEquals("Touch playlist", name.value)
            assertEquals(1, doneCalls)
        }
        nameEditor().assertIsNotFocused()
        compose.onNodeWithTag("name").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithTag("url").assertIsFocused()
        compose.runOnIdle { assertEquals(1, doneCalls) }
    }

    private fun nameEditor() = compose.onNode(
        hasSetTextAction() and hasAnyAncestor(hasTestTag("name")),
        useUnmergedTree = true,
    )

    private fun showForm(name: MutableState<String>, onDone: () -> Unit) {
        val initialFocus = FocusRequester()
        val url = mutableStateOf("")
        compose.setContent {
            NuvioTheme {
                Column(Modifier.width(320.dp)) {
                    InputField(
                        value = name.value,
                        onValueChange = { name.value = it },
                        placeholder = "Name",
                        imeAction = ImeAction.Done,
                        onImeAction = onDone,
                        modifier = Modifier.focusRequester(initialFocus).testTag("name"),
                    )
                    InputField(
                        value = url.value,
                        onValueChange = { url.value = it },
                        placeholder = "Playlist URL",
                        keyboardType = KeyboardType.Uri,
                        modifier = Modifier.testTag("url"),
                    )
                }
                LaunchedEffect(Unit) { initialFocus.requestFocus() }
            }
        }
    }
}
