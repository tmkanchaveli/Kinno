package com.nuvio.tv.ui.screens.addon

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EssentialSourceChoicesTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun phoneFirstManualBackAndSkipRemainReachableWithLargeText() {
        var paired = 0
        var installed = 0
        var skipped = 0
        var show by mutableStateOf(false)
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            if (!show) return@setContent
            var state by remember { mutableStateOf(AddonManagerUiState()) }
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                NuvioTheme {
                    EssentialSourceChoices(
                        state = state, onPhone = { paired++ },
                        onEdit = { state = state.copy(installUrl = it) },
                        onInstall = { installed++ }, onSkip = { skipped++ }
                    )
                }
            }
        }
        // A bare ComponentActivity can start in touch mode. Enter TV remote mode before mounting
        // the page so the first focus request still comes from the production composable.
        compose.runOnIdle {
            input.requestInputMode(InputMode.Keyboard)
            show = true
        }
        fun row(id: Int) = compose.onNodeWithText(compose.activity.getString(id))
        val phone = row(R.string.kinno_setup_phone)
        val remote = row(R.string.kinno_setup_remote)
        phone.assertIsDisplayed().assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        phone.performKeyInput { pressKey(Key.DirectionDown) }
        remote.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        row(R.string.addon_install_btn).assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).assertIsFocused().performTextInput("https://example.org/manifest.json")
        compose.onNode(hasSetTextAction()).performKeyInput { pressKey(Key.DirectionDown) }
        row(R.string.addon_install_btn).assertIsEnabled().assertIsFocused()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        remote.assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        row(R.string.essential_addon_continue_for_now).assertIsFocused().assertIsDisplayed()
            .performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(1, paired)
            assertEquals(0, installed)
            assertEquals(1, skipped)
        }
    }
}
