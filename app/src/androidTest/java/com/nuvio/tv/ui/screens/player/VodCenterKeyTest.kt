@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.nuvio.tv.ui.screens.player

import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VodCenterKeyTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun hiddenVideoOwnsBothHalvesWhenTheDockTakesFocusAndNextPressActivatesTheFocusedAction() {
        val video = FocusRequester()
        val more = FocusRequester()
        val dock = mutableStateOf(false)
        var playing = true
        var toggles = 0
        var actions = 0
        compose.setContent {
            val inputMode = LocalInputModeManager.current
            NuvioTheme {
                Box(Modifier.fillMaxSize().testTag("video").focusRequester(video)
                    .vodCenterKey(playbackAvailable = true, unobscuredVideo = !dock.value) {
                        playing = !playing
                        toggles++
                        dock.value = true
                    }.focusable()) {
                    if (dock.value) {
                        ControlButton(Icons.Default.MoreHoriz, contentDescription = "More",
                            focusRequester = more, onClick = { actions++ }, modifier = Modifier.testTag("more"))
                    }
                }
            }
            LaunchedEffect(dock.value) {
                inputMode.requestInputMode(InputMode.Keyboard)
                (if (dock.value) more else video).requestFocus()
            }
        }
        for (expectedPlaying in listOf(false, true)) {
            compose.onNodeWithTag("video").assertIsFocused()
            val down = SystemClock.uptimeMillis()
            key(down, KeyEvent.ACTION_DOWN)
            compose.onNodeWithTag("more").assertIsFocused()
            key(down, KeyEvent.ACTION_DOWN, 1)
            key(down, KeyEvent.ACTION_DOWN, 2)
            key(down, KeyEvent.ACTION_UP)
            compose.runOnIdle {
                assertEquals(expectedPlaying, playing)
                assertEquals(0, actions)
                if (!expectedPlaying) dock.value = false
            }
        }
        val visible = SystemClock.uptimeMillis()
        key(visible, KeyEvent.ACTION_DOWN)
        key(visible, KeyEvent.ACTION_UP)
        compose.runOnIdle {
            assertEquals(2, toggles)
            assertEquals(1, actions)
        }
    }

    private fun key(down: Long, action: Int, repeat: Int = 0) {
        compose.runOnUiThread {
            compose.activity.dispatchKeyEvent(KeyEvent(down, SystemClock.uptimeMillis(), action,
                KeyEvent.KEYCODE_DPAD_CENTER, repeat, 0, -1, 0, 0, InputDevice.SOURCE_DPAD))
        }
        compose.waitForIdle()
    }
}
