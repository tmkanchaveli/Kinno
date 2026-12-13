@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.nuvio.tv.ui.screens.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.R
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.data.local.SubtitleStyleSettings
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlayerOverlayFocusTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun alternatePlayerFitsAtLargeTextAndIsReachableBelowTheSourceAction() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val retries = mutableListOf<String>()
        compose.setContent {
            val input = LocalInputModeManager.current
            LaunchedEffect(input) { input.requestInputMode(InputMode.Keyboard) }
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                NuvioTheme {
                    Box(Modifier.width(350.dp)) {
                        ErrorOverlay(
                            message = "Unsupported format", onTryAnotherSource = { retries += "source" },
                            showSwitchToMpvAction = true, onSwitchToMpv = { retries += "MPV" },
                            showReportAction = true, reportStatus = PlaybackIssueReportStatus.Idle,
                            reportId = null, reportError = null, onReport = {}, onBack = {}
                        )
                    }
                }
            }
        }
        val mpv = context.getString(R.string.player_switch_to_mpv)
        compose.onNodeWithText(context.getString(R.string.player_try_another_source))
            .assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        val layout = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(mpv, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
        assertFalse(layout.single().hasVisualOverflow)
        compose.onNodeWithText(mpv).assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(listOf("MPV"), retries) }
    }

    @Test
    fun combinedTracksButtonChoosesAvailableSectionAndKeepsItsOpener() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val title = context.getString(R.string.player_audio_and_subtitles,
            context.getString(R.string.audio_dialog_title), context.getString(R.string.subtitle_dialog_title))
        val track = TrackInfo(0, "English", "en")
        val state = mutableStateOf(PlayerUiState(serverSubtitleTracks = listOf(track)))
        val openers = PlayerPanelOpeners()
        val rail = FocusRequester()
        val opened = mutableListOf<String>()
        compose.setContent {
            val input = LocalInputModeManager.current
            NuvioTheme {
                PlayerTracksControl(state.value, openers, rail, {}, {}, { opened += "audio" }, { opened += "subtitles" })
            }
            LaunchedEffect(Unit) {
                input.requestInputMode(InputMode.Keyboard)
                openers.tracks.requestFocusAfterFrames()
            }
        }
        val control = compose.onNodeWithContentDescription(title)
        control.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(openers.tracks, openers.opener)
            state.value = PlayerUiState(serverAudioTracks = listOf(track))
        }
        control.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { state.value = PlayerUiState(isLoadingAddonSubtitles = true) }
        control.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(listOf("subtitles", "audio", "subtitles"), opened) }
    }

    @Test
    fun captionsShowTracksFirstAndRestoreTheStyleActionAtLargeText() {
        val open = mutableStateOf(false)
        val editing = mutableStateOf(false)
        val events = mutableListOf<PlayerEvent>()
        val tracks = mutableStateOf(listOf(TrackInfo(index = 0, name = "English SDH", language = "en")))
        var openedAudio = false
        compose.setContent {
            val inputMode = LocalInputModeManager.current
            LaunchedEffect(Unit) {
                inputMode.requestInputMode(InputMode.Keyboard)
                open.value = true
            }
            NuvioTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                    SubtitleSelectionOverlay(
                        visible = open.value,
                        internalTracks = tracks.value,
                        selectedInternalIndex = 0,
                        addonSubtitles = emptyList(),
                        selectedAddonSubtitle = null,
                        subtitleStyle = SubtitleStyleSettings(size = 150),
                        subtitleDelayMs = 250,
                        installedSubtitleAddonOrder = emptyList(),
                        isLoadingAddons = false,
                        onInternalTrackSelected = {},
                        onAddonSubtitleSelected = {},
                        onDisableSubtitles = {},
                        editingStyle = editing.value,
                        onEditingStyleChange = { editing.value = it },
                        onEvent = { events += it },
                        onDismiss = {},
                        onOpenAudio = { openedAudio = true }
                    )
                }
            }
        }
        compose.onNodeWithText("Off").assertIsDisplayed()
        compose.onNodeWithText("Sources").assertIsDisplayed()
        compose.onNodeWithText("Font Size").assertDoesNotExist()
        compose.onNodeWithText("English SDH").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        val settings = compose.onNodeWithText("Style · Delay")
        settings.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        val delay = compose.onNodeWithText("Delay")
        delay.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(listOf(PlayerEvent.OnShowSubtitleDelayOverlay), events) }
        compose.onNodeWithText("150%").assertExists()
        delay.performKeyInput { pressKey(Key.DirectionLeft) }
        settings.assertIsFocused()
        compose.onNodeWithText("Font Size").assertDoesNotExist()
        compose.onNodeWithText("English SDH").assertIsDisplayed()
        compose.runOnIdle { tracks.value += TrackInfo(index = 1, name = "French", language = "fr") }
        compose.onNodeWithText("French").assertIsDisplayed()
        settings.performKeyInput { pressKey(Key.DirectionLeft) }
        compose.onNodeWithText("Audio").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(true, openedAudio) }
    }

    @Test
    fun speedDialogFocusesCurrentSpeedAndRemoteCanSelectTheNextOne() {
        val open = mutableStateOf(false)
        val selected = mutableListOf<Float>()
        compose.setContent {
            val inputMode = LocalInputModeManager.current
            LaunchedEffect(Unit) {
                inputMode.requestInputMode(InputMode.Keyboard)
                open.value = true
            }
            if (open.value) NuvioTheme {
                SpeedSelectionDialog(currentSpeed = 1.75f, onSpeedSelected = { selected += it }, onDismiss = {})
            }
        }
        compose.onNodeWithText("1.75x").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("2.0x").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(listOf(2f), selected) }
    }

    @Test
    fun seekRailLetsParentHandleDirectionWhenItsTargetIsUnavailable() {
        val rail = FocusRequester()
        val missing = FocusRequester()
        var fallbackCount = 0
        compose.setContent {
            val inputMode = LocalInputModeManager.current
            LaunchedEffect(Unit) {
                inputMode.requestInputMode(InputMode.Keyboard)
                rail.requestFocusAfterFrames()
            }
            NuvioTheme {
                Box(Modifier.testTag("rail-container").onKeyEvent { event ->
                    if (event.key == Key.DirectionUp && event.type == KeyEventType.KeyDown) {
                        fallbackCount++
                        true
                    } else false
                }) {
                    ProgressBar(
                        currentPosition = 0L, duration = 30_000L,
                        onSeekPreview = {}, onSeekCommit = {},
                        focusRequester = rail, upFocusRequester = missing
                    )
                }
            }
        }
        compose.onNodeWithTag("rail-container").performKeyInput { pressKey(Key.DirectionUp) }
        compose.runOnIdle { assertEquals(1, fallbackCount) }
    }
}
