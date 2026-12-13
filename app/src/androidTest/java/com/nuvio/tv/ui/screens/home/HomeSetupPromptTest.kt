package com.nuvio.tv.ui.screens.home

import androidx.activity.ComponentActivity
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.LocalSidebarExpanded
import com.nuvio.tv.topNavigationContentEntry
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeSetupPromptTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun remoteEntersSetupOnceAndReturnsToActionAfterBack() {
        val header = FocusRequester()
        val entry = FocusRequester()
        var opened = 0
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            val nav = rememberNavController()
            NuvioTheme {
                NavHost(nav, Screen.Home.route) {
                    composable(Screen.Home.route) {
                        var headerFocused by remember { mutableStateOf(false) }
                        Column {
                            Row(Modifier.topNavigationContentEntry(entry) { error("Missing Home target") }) {
                                BasicText("Home", Modifier.focusRequester(header)
                                    .onFocusChanged { headerFocused = it.isFocused }.focusable())
                            }
                            CompositionLocalProvider(
                                LocalContentFocusRequester provides entry,
                                LocalSidebarExpanded provides headerFocused
                            ) {
                                HomeSetupPrompt("No content sources", "Manage Addons") {
                                    opened++
                                    nav.navigate(Screen.AddonManager.route)
                                }
                            }
                        }
                    }
                    composable(Screen.AddonManager.route) { BasicText("Addon manager") }
                }
            }
        }
        val action = compose.onNodeWithText("Manage Addons")
        action.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertHasClickAction()
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); header.requestFocus() }
        compose.onNodeWithText("Home").performKeyInput { pressKey(Key.DirectionDown) }
        action.assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithText("Home").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        action.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("Addon manager").assertIsDisplayed()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        action.assertIsFocused()
        compose.runOnIdle { assertEquals(1, opened) }
    }
}
