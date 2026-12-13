package com.nuvio.tv.ui.screens.settings

import android.view.KeyEvent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AutoPlayProviderPickerTest {
    @get:Rule val compose = createComposeRule()

    @Test fun backAndChangingProviderListsPreserveUnavailableSelections() {
        val open = mutableStateOf(true)
        val names = mutableStateOf(emptyList<String>())
        val writes = mutableListOf<Set<String>>()
        compose.setContent {
            NuvioTheme {
                if (open.value) StreamAutoPlayProviderSelectionDialog(
                    title = "Allowed sources", allLabel = "All", items = names.value,
                    selectedItems = setOf("Offline"), onSelectionSaved = { writes += it },
                    onDismiss = { open.value = false }
                )
            }
        }
        compose.onNodeWithText("All").assertIsFocused()
        key(KeyEvent.KEYCODE_BACK)
        compose.waitUntil(5_000) { !open.value }
        compose.onNodeWithText("Allowed sources").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(emptyList<Set<String>>(), writes)
            names.value = listOf("Available")
            open.value = true
        }
        compose.onNodeWithText("All").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Available").assertIsFocused().assertIsOff()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Available").assertIsOn()
        compose.runOnIdle { names.value = listOf("Available", "Newly listed") }
        compose.onNodeWithText("Newly listed").assertExists()
        compose.onNodeWithText("Available").assertIsOn()
        key(KeyEvent.KEYCODE_BACK)
        compose.waitUntil(5_000) { !open.value }
        compose.runOnIdle { assertEquals(listOf(setOf("Offline", "Available")), writes) }
    }

    @Test fun savedProviderFarDownTheListReceivesInitialFocus() {
        val names = (1..60).map { "Provider $it" }
        compose.setContent {
            NuvioTheme {
                StreamAutoPlayProviderSelectionDialog(
                    title = "Allowed sources", allLabel = "All", items = names,
                    selectedItems = setOf(names.last()), onSelectionSaved = {}, onDismiss = {}
                )
            }
        }
        compose.onNodeWithText(names.last()).assertIsFocused()
    }

    private fun key(keyCode: Int) {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(keyCode)
        compose.waitForIdle()
    }
}
