@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.player

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.ui.screens.detail.PlayButton
import com.nuvio.tv.ui.screens.stream.StreamCard
import com.nuvio.tv.core.streams.StreamBadgePlacement
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The real player/detail callers, so a missing modifier or duplicate callback is observable. */
@RunWith(AndroidJUnit4::class)
class PlayerControlPointerTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun streamChoiceAcceptsOneTapAndRemoteOkWithoutDuplicateActions() {
        var clicks = 0
        val remoteDown = mutableListOf<Long?>()
        val focus = FocusRequester()
        lateinit var inputMode: InputModeManager
        compose.setContent {
            inputMode = LocalInputModeManager.current
            NuvioTheme {
                StreamCard(
                    stream = Stream(
                        name = "Synthetic stream choice", title = null, description = null,
                        url = null, ytId = null, infoHash = null, fileIdx = null,
                        externalUrl = null, behaviorHints = null,
                        addonName = "Local fixture", addonLogo = null,
                    ),
                    showFileSizeBadges = false,
                    badgePlacement = StreamBadgePlacement.BOTTOM,
                    onClick = { down -> clicks++; remoteDown += down }, focusRequester = focus,
                )
            }
        }
        compose.onNodeWithText("Synthetic stream choice").performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(1, clicks)
            assertEquals(null, remoteDown.single())
            inputMode.requestInputMode(InputMode.Keyboard)
            focus.requestFocus()
        }
        compose.onNodeWithText("Synthetic stream choice").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(2, clicks)
            org.junit.Assert.assertNotNull(remoteDown.last())
        }
    }

    @Test
    fun playerControlFirstTapActivatesOnceAndDisabledControlDoesNotActivate() {
        var clicks = 0
        val enabled = mutableStateOf(true)
        compose.setContent {
            NuvioTheme {
                ControlButton(Icons.Default.PlayArrow, contentDescription = "Player action", enabled = enabled.value, onClick = { clicks++ })
            }
        }
        compose.onNodeWithContentDescription("Player action").performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, clicks); enabled.value = false }
        compose.onNodeWithContentDescription("Player action").performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, clicks) }
    }

    @Test
    fun playerControlRemoteOkStillActivatesExactlyOnce() {
        var clicks = 0
        val focus = FocusRequester()
        compose.setContent {
            val inputMode = LocalInputModeManager.current
            NuvioTheme {
                ControlButton(Icons.Default.PlayArrow, contentDescription = "Player action", focusRequester = focus, onClick = { clicks++ })
            }
            LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard); focus.requestFocus() }
        }
        compose.onNodeWithContentDescription("Player action").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(1, clicks) }
    }

    @Test
    fun detailPlayAcceptsOneTapLongPressAndRemoteOkWithoutDuplicateActions() {
        var clicks = 0
        var longClicks = 0
        val focus = FocusRequester()
        lateinit var inputMode: InputModeManager
        compose.setContent {
            inputMode = LocalInputModeManager.current
            NuvioTheme {
                PlayButton(
                    text = "Play fixture",
                    onClick = { clicks++ },
                    onLongPress = { longClicks++ },
                    focusRequester = focus,
                    modifier = Modifier.testTag("detail_play"),
                )
            }
        }
        compose.onNodeWithTag("detail_play").performTouchInput { click() }
        compose.onNodeWithTag("detail_play").performTouchInput { longClick() }
        compose.runOnIdle {
            assertEquals(1, clicks)
            assertEquals(1, longClicks)
            inputMode.requestInputMode(InputMode.Keyboard)
            focus.requestFocus()
        }
        compose.onNodeWithTag("detail_play").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(2, clicks); assertEquals(1, longClicks) }
    }

    @Test
    fun disabledDetailPlayBlocksTapAndLongPress() {
        var clicks = 0
        var longClicks = 0
        compose.setContent {
            NuvioTheme {
                PlayButton(
                    text = "Play fixture", enabled = false,
                    onClick = { clicks++ }, onLongPress = { longClicks++ },
                    modifier = Modifier.testTag("detail_play"),
                )
            }
        }
        compose.onNodeWithTag("detail_play").performTouchInput { click(); longClick() }
        compose.runOnIdle { assertEquals(0, clicks); assertEquals(0, longClicks) }
    }
}
