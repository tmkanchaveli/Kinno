@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.nuvio.tv.ui.screens.player

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real control focus callbacks, with attachment frames advanced explicitly. No player engine. */
@RunWith(AndroidJUnit4::class)
class PlayerControlsFocusRestorerTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun initialPlayRestoresOnceAndEarlyNextThenSeekCannotBeStolen() {
        val fixture = launch()
        val started = compose.mainClock.currentTime
        advanceUntil("Initial Play request must finish within bounded attachment frames") { fixture.initialResult != null }
        compose.onNodeWithTag(PLAY).assertIsFocused()
        assertEquals(true, fixture.initialResult)
        assertEquals(1, fixture.playAttempts)

        compose.onNodeWithTag(PLAY).performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithTag(NEXT).assertIsFocused()
        compose.onNodeWithTag(NEXT).performKeyInput { pressKey(Key.DirectionUp) }
        seek().assertIsFocused()
        assertTrue("Both real key selections precede the former 250 ms retry", compose.mainClock.currentTime - started < 250L)
        compose.mainClock.advanceTimeBy(400L)
        seek().assertIsFocused()
        assertEquals(1, fixture.playAttempts)
        assertEquals(listOf(PLAY, NEXT, SEEK), fixture.claims)
    }

    @Test fun explicitMoreReturnRunsOnceAndAYoungerControlClaimCancelsAnotherReturn() {
        val fixture = launch()
        advanceUntil("Initial controls must attach") { fixture.initialResult != null }
        compose.onNodeWithTag(PLAY).performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithTag(NEXT).performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithTag(MORE).assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        advanceUntil("More panel must receive real focus") { fixture.lastClaim == CLOSE }
        compose.onNodeWithTag(CLOSE).assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        advanceUntil("Explicit close must restore Play once") { fixture.returnResults.size == 1 }
        compose.onNodeWithTag(PLAY).assertIsFocused()
        assertEquals(listOf(true), fixture.returnResults)
        assertEquals(1, fixture.returnAttempts)

        compose.onNodeWithTag(PLAY).performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithTag(NEXT).assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        compose.mainClock.advanceTimeBy(400L)
        seek().assertIsFocused()
        assertEquals(1, fixture.returnAttempts)

        compose.runOnUiThread { assertTrue(fixture.more.requestFocus()) }
        compose.onNodeWithTag(MORE).performKeyInput { pressKey(Key.DirectionCenter) }
        advanceUntil("Reopened More panel must receive focus") { fixture.lastClaim == CLOSE }
        compose.onNodeWithTag(CLOSE).performKeyInput { pressKey(Key.DirectionCenter) }
        // Same paused-clock interval: the explicit close armed the helper, then a real child won.
        compose.runOnUiThread { assertTrue(fixture.next.requestFocus()) }
        compose.onNodeWithTag(NEXT).assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        compose.mainClock.advanceTimeBy(400L)
        seek().assertIsFocused()
        assertEquals(listOf(true, false), fixture.returnResults)
        assertEquals(1, fixture.returnAttempts)
    }

    @Test fun attachmentRetriesStopAtARealChildClaimAndExhaustTheirFrameBudget() {
        val fixture = launch(initialRestore = false, playAttached = false)
        compose.runOnUiThread {
            assertTrue(fixture.anchor.requestFocus())
            fixture.restorer.arm()
            fixture.scope.launch { fixture.retryResult = fixture.restorer.restoreWhenAttached { fixture.requestPlay() } }
        }
        advanceUntil("First unattached request must be attempted") { fixture.playAttempts == 1 }
        assertEquals(null, fixture.retryResult)
        compose.runOnUiThread { assertTrue(fixture.next.requestFocus()) }
        compose.mainClock.advanceTimeBy(400L)
        compose.onNodeWithTag(NEXT).assertIsFocused()
        assertEquals(false, fixture.retryResult)
        assertEquals("The younger child claim cancels every remaining retry", 1, fixture.playAttempts)

        compose.runOnUiThread {
            fixture.playAttempts = 0
            fixture.retryResult = null
            fixture.restorer.arm()
            fixture.scope.launch { fixture.retryResult = fixture.restorer.restoreWhenAttached { fixture.requestPlay() } }
        }
        advanceUntil("An unattached target must stop after four frames") { fixture.retryResult != null }
        assertEquals(false, fixture.retryResult)
        assertEquals(4, fixture.playAttempts)
        compose.mainClock.advanceTimeBy(400L)
        assertEquals(4, fixture.playAttempts)
        compose.onNodeWithTag(NEXT).assertIsFocused()

        compose.runOnUiThread { fixture.playAttached.value = true }
        compose.mainClock.advanceTimeByFrame()
        compose.runOnUiThread {
            fixture.playAttempts = 0
            fixture.retryResult = null
            fixture.restorer.arm()
            fixture.scope.launch { fixture.retryResult = fixture.restorer.restoreWhenAttached { fixture.requestPlay() } }
        }
        advanceUntil("A newly attached real Play target must succeed") { fixture.retryResult != null }
        compose.onNodeWithTag(PLAY).assertIsFocused()
        assertEquals(true, fixture.retryResult)
        assertEquals(1, fixture.playAttempts)
        compose.mainClock.advanceTimeBy(400L)
        compose.onNodeWithTag(PLAY).assertIsFocused()
        assertEquals(1, fixture.playAttempts)
    }

    @Test fun returningToDockFocusesTheOpeningUtilityOrPlayIfItDisappeared() {
        val openers = PlayerPanelOpeners()
        val play = FocusRequester()
        val close = FocusRequester()
        val sourceAvailable = mutableStateOf(true)
        val open = mutableStateOf(false)
        compose.setContent {
            val input = LocalInputModeManager.current
            NuvioTheme {
                Row {
                    ControlButton(Icons.Default.PlayArrow, contentDescription = "Play", onClick = {}, focusRequester = play,
                        modifier = Modifier.testTag(PLAY))
                    if (sourceAvailable.value) {
                        ControlButton(Icons.Default.MoreHoriz, contentDescription = "Sources", focusRequester = openers.sources,
                            onClick = { openers.opener = openers.sources; open.value = true }, modifier = Modifier.testTag("sources-opener"))
                    }
                    if (open.value) ControlButton(Icons.Default.Close, contentDescription = "Close panel", focusRequester = close,
                        onClick = { open.value = false; openers.returnToDock(play) }, modifier = Modifier.testTag(CLOSE))
                }
            }
            LaunchedEffect(Unit) { input.requestInputMode(InputMode.Keyboard); openers.sources.requestFocus() }
            LaunchedEffect(open.value) { if (open.value) close.requestFocus() }
        }
        val sources = compose.onNodeWithTag("sources-opener")
        val dismiss = compose.onNodeWithTag(CLOSE)
        sources.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        dismiss.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        sources.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { sourceAvailable.value = false }
        dismiss.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithTag(PLAY).assertIsFocused()
    }

    private fun launch(initialRestore: Boolean = true, playAttached: Boolean = true): Fixture {
        compose.mainClock.autoAdvance = false
        val fixture = Fixture(playAttached)
        compose.setContent {
            val restorer = remember { PlayerControlsFocusRestorer() }
            val scope = rememberCoroutineScope()
            val input = LocalInputModeManager.current
            SideEffect { fixture.restorer = restorer; fixture.scope = scope }
            NuvioTheme {
                Column(Modifier.requiredSize(700.dp, 260.dp)) {
                    Box(Modifier.focusRequester(fixture.anchor).clickable {}.testTag("external-anchor")) { BasicText("External focus") }
                    ProgressBar(60L, 180L, {}, {}, focusRequester = fixture.seek,
                        downFocusRequester = fixture.play, onFocused = { fixture.claim(SEEK) })
                    Row {
                        if (fixture.playAttached.value) ControlButton(Icons.Default.PlayArrow, contentDescription = "Play", onClick = {},
                            focusRequester = fixture.play, upFocusRequester = fixture.seek, onFocused = { fixture.claim(PLAY) },
                            modifier = Modifier.testTag(PLAY))
                        ControlButton(Icons.Default.SkipNext, contentDescription = "Next", onClick = {},
                            focusRequester = fixture.next, upFocusRequester = fixture.seek, onFocused = { fixture.claim(NEXT) },
                            modifier = Modifier.testTag(NEXT))
                        ControlButton(Icons.Default.MoreHoriz, contentDescription = "More", onClick = { fixture.moreOpen.value = true },
                            focusRequester = fixture.more, upFocusRequester = fixture.seek, onFocused = { fixture.claim(MORE) },
                            modifier = Modifier.testTag(MORE))
                    }
                    if (fixture.moreOpen.value) ControlButton(Icons.Default.Close, contentDescription = "Close More", onClick = {
                        restorer.arm()
                        fixture.moreOpen.value = false
                        fixture.returnSerial.intValue++
                    }, focusRequester = fixture.close, onFocused = { fixture.claim(CLOSE) }, modifier = Modifier.testTag(CLOSE))
                }
            }
            LaunchedEffect(restorer) {
                assertTrue(input.requestInputMode(InputMode.Keyboard))
                if (initialRestore) fixture.initialResult = restorer.restoreWhenAttached { fixture.requestPlay() }
            }
            LaunchedEffect(fixture.moreOpen.value) {
                if (fixture.moreOpen.value) assertTrue(fixture.close.requestFocus())
            }
            LaunchedEffect(fixture.returnSerial.intValue) {
                if (fixture.returnSerial.intValue > 0) fixture.returnResults += restorer.restoreWhenAttached {
                    fixture.returnAttempts++
                    fixture.play.requestFocus()
                }
            }
        }
        compose.waitForIdle()
        return fixture
    }

    private fun seek() = compose.onNodeWithContentDescription(compose.activity.getString(R.string.cd_seek_bar))

    private fun advanceUntil(message: String, condition: () -> Boolean) {
        repeat(8) {
            if (compose.runOnUiThread(condition)) return
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        assertTrue(message, compose.runOnUiThread(condition))
    }

    private class Fixture(attached: Boolean) {
        val play = FocusRequester()
        val next = FocusRequester()
        val more = FocusRequester()
        val seek = FocusRequester()
        val close = FocusRequester()
        val anchor = FocusRequester()
        val playAttached = mutableStateOf(attached)
        val moreOpen = mutableStateOf(false)
        val returnSerial = mutableIntStateOf(0)
        lateinit var restorer: PlayerControlsFocusRestorer
        lateinit var scope: CoroutineScope
        var playAttempts = 0
        var returnAttempts = 0
        var initialResult: Boolean? = null
        var retryResult: Boolean? = null
        val returnResults = mutableListOf<Boolean>()
        val claims = mutableListOf<String>()
        val lastClaim get() = claims.lastOrNull()
        fun requestPlay(): Boolean { playAttempts++; return play.requestFocus() }
        fun claim(target: String) { claims += target; restorer.onControlFocused() }
    }

    private companion object {
        const val PLAY = "restore-play"
        const val NEXT = "restore-next"
        const val MORE = "restore-more"
        const val CLOSE = "restore-close"
        const val SEEK = "restore-seek"
    }
}
