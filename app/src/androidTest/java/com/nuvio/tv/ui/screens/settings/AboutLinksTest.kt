@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.nuvio.tv.ui.screens.settings

import android.view.KeyEvent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AboutLinksTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun releaseAndPrivacyShowPublicLinksAndReturnRemoteFocusAtLargeType() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val first = FocusRequester()
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                NuvioTheme { AboutSettingsContent(initialFocusRequester = first) }
            }
        }
        compose.runOnIdle {
            input.requestInputMode(InputMode.Keyboard)
            first.requestFocus()
        }

        fun checkLink(title: Int, url: String, dismissWithBack: Boolean) {
            val row = compose.onNodeWithText(context.getString(title))
            row.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.onNodeWithContentDescription(context.getString(R.string.cd_qr_code)).assertIsDisplayed()
            compose.onNodeWithText(url).assertIsDisplayed()
            val close = compose.onNodeWithText(context.getString(R.string.action_close))
                .assertIsDisplayed().assertIsFocused()
            if (dismissWithBack) {
                InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                compose.waitForIdle()
            } else {
                close.performKeyInput { pressKey(Key.DirectionCenter) }
            }
            compose.onNodeWithText(url).assertDoesNotExist()
            row.assertIsFocused()
        }

        checkLink(R.string.about_check_updates_subtitle, "https://github.com/tmkanchaveli/Kinno/releases/latest", false)
        compose.onNodeWithText(context.getString(R.string.about_check_updates_subtitle))
            .performKeyInput { pressKey(Key.DirectionDown) }
        checkLink(R.string.about_privacy_policy, "https://github.com/tmkanchaveli/Kinno/blob/main/PRIVACY.md", true)
    }
}
