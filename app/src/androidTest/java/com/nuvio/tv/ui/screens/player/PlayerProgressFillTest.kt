package com.nuvio.tv.ui.screens.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class PlayerProgressFillTest {
    @get:Rule val compose = createComposeRule()

    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    @Test
    fun actualSeekRailEnlargesItsTrackWithinTheSameTargetAndDistinguishesThreeStates() {
        val focus = FocusRequester()
        var seekLabel = ""
        var density = 1f
        lateinit var inputMode: androidx.compose.ui.input.InputModeManager
        compose.setContent {
            density = LocalDensity.current.density
            inputMode = LocalInputModeManager.current
            seekLabel = stringResource(R.string.cd_seek_bar)
            NuvioTheme {
                Box(Modifier.size(320.dp, 60.dp).background(Color.Black)) {
                    ProgressBar(currentPosition = 25_000L, duration = 100_000L, bufferedPosition = 60_000L,
                        onSeekPreview = {}, onSeekCommit = {}, focusRequester = focus)
                }
            }
        }
        val seek = compose.onNodeWithContentDescription(seekLabel)
        seek.assertHeightIsEqualTo(48.dp)
        val bounds = seek.fetchSemanticsNode().boundsInRoot
        fun assertTrack(heightDp: Int) {
            val pixels = seek.captureToImage().toPixelMap()
            val y = pixels.height - (10f * density).roundToInt()
            val played = pixels[(pixels.width * 0.13f).toInt(), y]
            val buffered = pixels[(pixels.width * 0.45f).toInt(), y]
            val remaining = pixels[(pixels.width * 0.82f).toInt(), y]
            assertTrue("The light played segment, gray buffer and darker rail remain distinguishable",
                played.luminance() > buffered.luminance() + 0.15f && buffered.luminance() > remaining.luminance() + 0.06f)
            assertTrue("The rail stays neutral", listOf(played, buffered, remaining).all { color ->
                maxOf(color.red, color.green, color.blue) - minOf(color.red, color.green, color.blue) < 0.05f
            })
            assertTrue("The playhead stands out from all three segments", (pixels.width / 5..pixels.width / 3).any { x ->
                val color = pixels[x, y]
                color.red > 0.98f && color.green > 0.98f && color.blue > 0.98f
            })
            // Sample halfway between the local backing color and buffered fill to include antialiased edges.
            val margin = (6 * density).toInt()
            val sampleX = (pixels.width * 0.45f).toInt()
            val threshold = (pixels[sampleX, margin].green + buffered.green) / 2f
            // Count the contiguous rail through its center, excluding the separate focus outline.
            val upperRows = (y - 1 downTo margin).takeWhile { pixels[sampleX, it].green > threshold }
            val lowerRows = (y until pixels.height - margin).takeWhile { pixels[sampleX, it].green > threshold }
            val trackRows = upperRows.size + lowerRows.size
            assertTrue("Visible rail height is ${heightDp}dp; found $trackRows px", kotlin.math.abs(trackRows - heightDp * density) <= 1f)
        }
        assertTrack(6)
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard); focus.requestFocus() }
        seek.assertIsFocused().assertHeightIsEqualTo(48.dp)
        assertEquals(bounds, seek.fetchSemanticsNode().boundsInRoot)
        assertTrack(8)
    }

    @Test fun elapsedAndRemainingFollowOppositeEndsOfTheRailAsPlaybackAdvances() {
        val position = mutableLongStateOf(6_700L)
        val duration = mutableLongStateOf(3_486_000L)
        lateinit var seekLabel: String
        compose.setContent {
            seekLabel = stringResource(R.string.cd_seek_bar)
            NuvioTheme {
                Column(Modifier.width(320.dp)) {
                    ProgressBar(position.longValue, duration.longValue, {}, {})
                    PlayerTransportTime(position.longValue, duration.longValue)
                }
            }
        }
        val rail = compose.onNodeWithContentDescription(seekLabel).fetchSemanticsNode().boundsInRoot
        val elapsed = compose.onNodeWithText(formatTime(6_000)).fetchSemanticsNode().boundsInRoot
        val remaining = compose.onNodeWithText("−${formatTime(3_480_000)}").fetchSemanticsNode().boundsInRoot
        assertEquals(rail.left, elapsed.left, 1f)
        assertEquals(rail.right, remaining.right, 1f)
        assertTrue(elapsed.top >= rail.bottom && remaining.top >= rail.bottom)
        compose.runOnIdle { position.longValue = duration.longValue + 1_000 }
        compose.onNodeWithText("−${formatTime(0)}").assertExists()
        compose.runOnIdle { duration.longValue = 0L }
        compose.onNodeWithText("—").assertExists()
        assertEquals(androidx.compose.ui.semantics.ProgressBarRangeInfo.Indeterminate,
            compose.onNodeWithContentDescription(seekLabel).fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo])
    }

    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    @Test fun remotePreviewsOnPressAndCommitsOnReleaseWhileAccessibilityCanSeekDirectly() {
        val focus = FocusRequester()
        val position = mutableLongStateOf(25_000L)
        val duration = 100_000L
        val deltas = mutableListOf<Long>()
        val targets = mutableListOf<Long>()
        var commits = 0
        lateinit var label: String
        lateinit var input: androidx.compose.ui.input.InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            label = stringResource(R.string.cd_seek_bar)
            NuvioTheme {
                ProgressBar(position.longValue, duration, onSeekPreview = { delta ->
                    deltas += delta
                    position.longValue = (position.longValue + delta).coerceIn(0L, duration)
                }, onSeekCommit = { commits++ }, onSeekTo = { targets += it }, focusRequester = focus)
            }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); focus.requestFocus() }
        val seek = compose.onNodeWithContentDescription(label).assertIsFocused()
        assertEquals(0.25f, seek.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, 0.001f)
        seek.performKeyInput { keyDown(Key.DirectionRight) }
        compose.runOnIdle { assertEquals(listOf(10_000L), deltas); assertEquals(0, commits) }
        compose.onNodeWithText(formatTime(35_000L), useUnmergedTree = true).assertExists()
        seek.performKeyInput { keyUp(Key.DirectionRight) }
        compose.onNodeWithText(formatTime(35_000L), useUnmergedTree = true).assertDoesNotExist()
        seek.performKeyInput { pressKey(Key.DirectionLeft) }
        compose.runOnIdle { assertEquals(listOf(10_000L, -10_000L), deltas); assertEquals(2, commits) }
        listOf(0.75f, -0.25f, 1.25f).forEach { fraction ->
            seek.performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(fraction)) }
        }
        compose.runOnIdle { assertEquals(listOf(75_000L, 0L, duration), targets); assertEquals(2, commits) }
    }

    @Test fun passiveSeekOverlayCannotTakeFocusOrAcceptAnAccessibilitySeek() {
        compose.setContent {
            NuvioTheme {
                Box(Modifier.testTag("passive_overlay")) {
                    ProgressBar(25_000L, 100_000L, onSeekPreview = {}, onSeekCommit = {}, interactive = false)
                }
            }
        }
        val inOverlay = hasAnyAncestor(hasTestTag("passive_overlay"))
        compose.onAllNodes(inOverlay and SemanticsMatcher.keyIsDefined(SemanticsActions.RequestFocus), useUnmergedTree = true)
            .assertCountEquals(0)
        compose.onAllNodes(inOverlay and SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress), useUnmergedTree = true)
            .assertCountEquals(0)
    }

    @Test
    fun changingProgressRedrawsWithoutRecompositionOrRemeasure() {
        val played = mutableFloatStateOf(0.2f)
        val buffered = mutableFloatStateOf(0.4f)
        var compositions = 0
        var measures = 0
        compose.setContent {
            SideEffect { compositions++ }
            Box(
                Modifier.size(200.dp, 12.dp).testTag("track")
                    .layout { measurable, constraints ->
                        measures++
                        val child = measurable.measure(constraints)
                        layout(child.width, child.height) { child.place(0, 0) }
                    }
                    .background(Color.Black)
                    .playerProgressFill({ played.floatValue }, { buffered.floatValue }, Color.Red.copy(alpha = 0.55f), SolidColor(Color.Red))
            )
        }
        compose.waitForIdle()
        val initialCompositions = compositions
        val initialMeasures = measures
        assertPixel(0.1f, 1f)
        assertPixel(0.3f, 0.55f)
        assertPixel(0.5f, 0f)
        compose.runOnIdle { played.floatValue = 0.6f; buffered.floatValue = 0.8f }
        compose.waitForIdle()
        assertPixel(0.5f, 1f)
        assertPixel(0.7f, 0.55f)
        assertPixel(0.9f, 0f)
        compose.runOnIdle {
            assertEquals(initialCompositions, compositions)
            assertEquals(initialMeasures, measures)
            played.floatValue = 0f
            buffered.floatValue = 0f
        }
        compose.waitForIdle()
        assertPixel(0.1f, 0f)
    }

    @Test
    fun gradientUsesPlayedWidthRatherThanEntireTrackWidth() {
        compose.setContent {
            Box(Modifier.size(200.dp, 12.dp).testTag("track").background(Color.Black)
                .playerProgressFill({ 0.5f }, { 0.75f }, Color.Red,
                    Brush.horizontalGradient(listOf(Color.Red, Color.Blue))))
        }
        compose.waitForIdle()
        // Quarter-track lies at midpoint of half-track played fill.
        assertPixel(0.25f, 0.5f, 0.5f)
        assertPixel(0.6f, 1f)
        assertPixel(0.9f, 0f)
    }

    private fun assertPixel(fraction: Float, red: Float, blue: Float = 0f) {
        val pixels = compose.onNodeWithTag("track").captureToImage().toPixelMap()
        val pixel = pixels[(pixels.width * fraction).toInt(), pixels.height / 2]
        assertEquals(red, pixel.red, 0.03f)
        assertEquals(0f, pixel.green, 0.03f)
        assertEquals(blue, pixel.blue, 0.03f)
    }
}
