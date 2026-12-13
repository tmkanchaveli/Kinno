@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.nuvio.tv.ui.screens.player

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.tv.material3.Text
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.R
import com.nuvio.tv.data.repository.SkipInterval
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Real dock/keys over a synthetic background; these are not video-refraction tests. */
@RunWith(AndroidJUnit4::class)
class PlayerGlassDockTest {
    @get:Rule val compose = createComposeRule()

    @Test fun compactTimelineSharesTheButtonRowAndKeepsFocusWhenExpanded() {
        val inline = mutableStateOf(true)
        val seek = FocusRequester()
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            NuvioTheme {
                Box(Modifier.requiredSize(900.dp, 210.dp)) {
                    PlayerGlassDock(
                        inlineTimeline = inline.value,
                        timeline = { ProgressBar(10_000L, 120_000L, {}, {}, focusRequester = seek, inline = inline.value) },
                        trailingContent = { PlayerTransportTime(10_000L, 120_000L) },
                        transportControls = {
                            ControlButton(Icons.Default.PlayArrow, contentDescription = "Play", onClick = {})
                        }
                    ) {
                        ControlButton(Icons.Default.MoreHoriz, contentDescription = "More", onClick = {})
                    }
                }
            }
        }
        val rail = compose.onNodeWithContentDescription(
            InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.cd_seek_bar)
        )
        val actions = compose.onNodeWithTag("player_action_row")
        val railBounds = rail.fetchSemanticsNode().boundsInRoot
        val actionsBounds = actions.fetchSemanticsNode().boundsInRoot
        assertTrue(railBounds.right < actionsBounds.left)
        assertTrue(railBounds.width > actionsBounds.width * 0.85f)
        assertEquals(railBounds.center.y, actionsBounds.center.y, 1f)
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); seek.requestFocus() }
        rail.assertIsFocused()
        compose.runOnIdle { inline.value = false }
        rail.assertIsFocused()
        assertTrue(rail.fetchSemanticsNode().boundsInRoot.bottom <= actions.fetchSemanticsNode().boundsInRoot.top)
    }

    @Test fun utilityCaptionTracksRemoteFocusAndClearsAtTransport() {
        val utilityFocus = PlayerUtilityFocus()
        val play = FocusRequester()
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            NuvioTheme {
                Box(Modifier.fillMaxSize()) {
                    PlayerGlassDock(
                        modifier = Modifier.align(Alignment.BottomCenter),
                        utilityFocus = utilityFocus,
                        trailingContent = {},
                        transportControls = {
                            ControlButton(Icons.Default.PlayArrow, contentDescription = "Play", onClick = {}, focusRequester = play)
                        },
                    ) {
                        ControlButton(Icons.Default.ClosedCaption, contentDescription = "Subtitles & Audio", onClick = {})
                        ControlButton(Icons.Default.MoreHoriz, contentDescription = "More actions", onClick = {})
                    }
                    PlayerUtilityCaption(utilityFocus, 18.dp, Modifier.matchParentSize())
                }
            }
        }
        val transport = compose.onNodeWithContentDescription("Play")
        val clips = compose.onNodeWithContentDescription("Subtitles & Audio")
        val more = compose.onNodeWithContentDescription("More actions")
        val caption = compose.onNodeWithTag("player_utility_caption", useUnmergedTree = true)
        val actions = compose.onNodeWithTag("player_action_row")
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); play.requestFocus() }
        val originalActions = actions.fetchSemanticsNode().boundsInRoot
        caption.assertDoesNotExist()
        transport.performKeyInput { pressKey(Key.DirectionRight) }
        clips.assertIsFocused()
        compose.runOnIdle { assertEquals("Subtitles & Audio", utilityFocus.caption?.label) }
        val clipsCaption = caption.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val clipsBounds = clips.fetchSemanticsNode().boundsInRoot
        assertEquals(clipsBounds.center.x, clipsCaption.center.x, 1f)
        assertTrue(clipsCaption.bottom <= clipsBounds.top)
        clips.performKeyInput { pressKey(Key.DirectionRight) }
        more.assertIsFocused()
        compose.runOnIdle { assertEquals("More actions", utilityFocus.caption?.label) }
        val moreCaption = caption.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(moreCaption.center.x > clipsCaption.center.x)
        assertTrue(moreCaption.bottom <= more.fetchSemanticsNode().boundsInRoot.top)
        assertTrue(moreCaption.right < originalActions.right)
        assertEquals(originalActions, actions.fetchSemanticsNode().boundsInRoot)
        compose.runOnIdle { play.requestFocus() }
        transport.assertIsFocused()
        caption.assertDoesNotExist()
    }

    @Test fun largeLiveUtilityLabelsFitBetweenTheChannelHeadingAndControls() {
        val focus = PlayerUtilityFocus()
        val openers = PlayerPanelOpeners()
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                NuvioTheme {
                    Box(Modifier.fillMaxSize()) {
                        Column(Modifier.align(Alignment.BottomCenter)) {
                            Text("Channel", Modifier.fillMaxWidth().testTag("channel"))
                            PlayerGlassDock(
                                utilityFocus = focus,
                                trailingContent = { Text("LIVE") },
                                transportControls = {
                                    ControlButton(Icons.Default.PlayArrow, contentDescription = "Play", onClick = {}, primary = true)
                                }
                            ) {
                                PlayerTracksControl(openers, null, {}, {}) {}
                                ControlButton(Icons.Default.MoreHoriz, contentDescription = "More", onClick = {})
                            }
                        }
                        PlayerUtilityCaption(focus, 18.dp, Modifier.matchParentSize())
                    }
                }
            }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); openers.tracks.requestFocus() }
        val caption = compose.onNodeWithTag("player_utility_caption", useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val heading = compose.onNodeWithTag("channel").fetchSemanticsNode().boundsInRoot
        val title = compose.runOnIdle { requireNotNull(focus.caption).label }
        val key = compose.onNodeWithContentDescription(title).assertIsFocused().fetchSemanticsNode().boundsInRoot
        assertTrue("Label clears the channel and controls", heading.bottom <= caption.top && caption.bottom <= key.top)
    }

    @Test fun remoteCrossesEpisodeArrowsAndUtilityGroupWithoutMovingTheTimeline() {
        val play = FocusRequester()
        val seek = FocusRequester()
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            NuvioTheme {
                Box(Modifier.requiredSize(900.dp, 210.dp).testTag("fixture").background(Color(0xFF24292B))) {
                    PlayerGlassDock(Modifier.fillMaxWidth().padding(18.dp).testTag("dock"), timeline = {
                        ProgressBar(60L, 180L, {}, {}, focusRequester = seek, downFocusRequester = play)
                    }, trailingContent = { PlayerTransportTime(60_000, 180_000) }, transportControls = {
                        ControlButton(Icons.Default.PlayArrow, contentDescription = "Play", onClick = {},
                            focusRequester = play, upFocusRequester = seek, primary = true, modifier = Modifier.testTag("play"))
                        ControlButton(Icons.Default.SkipPrevious, contentDescription = "Previous episode", onClick = {},
                            upFocusRequester = seek, enabled = false)
                        ControlButton(Icons.Default.SkipNext, contentDescription = "Next episode", onClick = {},
                            upFocusRequester = seek)
                    }) {
                        ControlButton(Icons.Default.ClosedCaption, contentDescription = "Audio & Subtitles", onClick = {},
                            upFocusRequester = seek)
                        ControlButton(Icons.Default.MoreHoriz, contentDescription = "More", onClick = {}, upFocusRequester = seek)
                    }
                }
            }
        }
        val rail = compose.onNodeWithContentDescription(InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.cd_seek_bar))
        val bounds = rail.fetchSemanticsNode().boundsInRoot
        val readout = compose.onNodeWithTag("player_time_readout").fetchSemanticsNode().boundsInRoot
        val actions = compose.onNodeWithTag("player_action_row").fetchSemanticsNode().boundsInRoot
        assertEquals(bounds.left, readout.left, 1f)
        assertEquals(bounds.right, readout.right, 1f)
        assertTrue(bounds.bottom <= readout.top && readout.bottom <= actions.top)
        val original = compose.onNodeWithTag("play").assertWidthIsEqualTo(60.dp).assertHeightIsEqualTo(60.dp)
            .fetchSemanticsNode().boundsInRoot
        val next = compose.onNodeWithContentDescription("Next episode").assertWidthIsEqualTo(48.dp)
        val audio = compose.onNodeWithContentDescription("Audio & Subtitles").assertHeightIsEqualTo(48.dp)
        assertTrue("Utility group sits at the far side", audio.fetchSemanticsNode().boundsInRoot.left -
            next.fetchSemanticsNode().boundsInRoot.right > actions.width * 0.4f)
        compose.onNodeWithContentDescription("Previous episode").assertIsNotEnabled()
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); play.requestFocus() }
        compose.onNodeWithTag("play").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        next.assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        audio.assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        rail.assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithTag("play").assertIsFocused()
        assertEquals(original, compose.onNodeWithTag("play").fetchSemanticsNode().boundsInRoot)
        assertEquals(bounds, rail.fetchSemanticsNode().boundsInRoot)
        save("reference-player-dock", compose.onNodeWithTag("fixture").captureToImage().asAndroidBitmap())
    }

    @Test fun overflowKeepsTransportAndLiveTimeFixedWhileMoreActionsScroll() {
        val expanded = mutableStateOf(true)
        val last = FocusRequester()
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            NuvioTheme {
                Box(Modifier.requiredSize(520.dp, 100.dp).background(Color(0xFF151A20))) {
                    PlayerGlassDock(Modifier.testTag("dock"), trailingContent = { Text("LIVE", Modifier.testTag("time")) },
                        transportControls = {
                            ControlButton(Icons.Default.PlayArrow, contentDescription = "Play", onClick = {}, primary = true)
                        }) {
                        if (expanded.value) repeat(12) { index ->
                            ControlButton(Icons.Default.ClosedCaption, contentDescription = "Action $index", onClick = {},
                                focusRequester = if (index == 11) last else null, modifier = Modifier.testTag("action_$index"))
                        }
                        ControlButton(Icons.Default.MoreHoriz, contentDescription = "More", onClick = { expanded.value = !expanded.value },
                            modifier = Modifier.testTag("more"))
                    }
                }
            }
        }
        val timeBounds = compose.onNodeWithTag("time").fetchSemanticsNode().boundsInRoot
        val playBounds = compose.onNodeWithContentDescription("Play").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); last.requestFocus() }
        compose.waitForIdle()
        val lastBounds = compose.onNodeWithTag("action_11").assertIsFocused().fetchSemanticsNode().boundsInRoot
        assertTrue(lastBounds.left >= playBounds.right && lastBounds.right <= timeBounds.left)
        compose.onNodeWithTag("action_11").performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithTag("more").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithTag("more").assertIsFocused()
        compose.onNodeWithTag("action_11").assertDoesNotExist()
        assertEquals(timeBounds, compose.onNodeWithTag("time").fetchSemanticsNode().boundsInRoot)
        assertEquals(playBounds, compose.onNodeWithContentDescription("Play").fetchSemanticsNode().boundsInRoot)
    }

    @Test fun iconNamesStayAccessibleAtBothTextSizesAndDirections() {
        val scale = mutableStateOf(1f)
        val direction = mutableStateOf(LayoutDirection.Ltr)
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalLayoutDirection provides direction.value, LocalDensity provides Density(density, scale.value)) {
                NuvioTheme {
                    Box(Modifier.requiredSize(820.dp, 160.dp)) {
                        PlayerGlassDock(trailingContent = {}, transportControls = {
                            ControlButton(Icons.Default.PlayArrow, contentDescription = "Play", onClick = {}, primary = true)
                        }) {
                            ControlButton(Icons.Default.ClosedCaption, contentDescription = "الترجمة", onClick = {})
                            ControlButton(Icons.Default.MoreHoriz, contentDescription = "More actions", onClick = {})
                        }
                    }
                }
            }
        }
        for (fontScale in listOf(1f, 2f)) for (layout in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            compose.runOnIdle { scale.value = fontScale; direction.value = layout }
            for (label in listOf("الترجمة", "More actions")) {
                compose.onNodeWithContentDescription(label).assertIsDisplayed().assertHasClickAction()
                    .assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
                compose.onNodeWithText(label).assertDoesNotExist()
            }
        }
    }

    @Test fun focusAndPressSettleWithoutMovingOrRemeasuringTheTarget() {
        val focus = FocusRequester()
        lateinit var input: InputModeManager
        var measures = 0
        var clicks = 0
        compose.setContent {
            input = LocalInputModeManager.current
            NuvioTheme {
                Row(Modifier.background(Color.Black).padding(10.dp)) {
                    ControlButton(Icons.Default.PlayArrow, contentDescription = "Play", onClick = { clicks++ },
                        focusRequester = focus, primary = true, modifier = Modifier.testTag("key").layout { measurable, constraints ->
                            measures++
                            val child = measurable.measure(constraints)
                            layout(child.width, child.height) { child.place(0, 0) }
                        })
                }
            }
        }
        val bounds = compose.onNodeWithTag("key").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); focus.requestFocus() }
        compose.waitForIdle()
        val measuredAtRest = measures
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("key").performKeyInput { keyDown(Key.DirectionCenter) }
        compose.mainClock.advanceTimeBy(150)
        assertEquals(bounds, compose.onNodeWithTag("key").fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithTag("key").performKeyInput { keyUp(Key.DirectionCenter) }
        compose.mainClock.advanceTimeBy(600)
        val settled = compose.onNodeWithTag("key").captureToImage().asAndroidBitmap()
        compose.mainClock.advanceTimeBy(1000)
        val idle = compose.onNodeWithTag("key").captureToImage().asAndroidBitmap()
        assertTrue("No continuing idle shimmer", settled.sameAs(idle))
        compose.runOnIdle { assertEquals(1, clicks); assertEquals(measuredAtRest, measures) }
    }

    @Test fun onlyTheFocusedKeyHasAnAmberRingOnTheExpandedDock() {
        val play = FocusRequester()
        val background = Color(0xFF171A1C)
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            NuvioTheme {
                Column(Modifier.requiredSize(520.dp, 160.dp).background(background)) {
                    Row {
                        ControlButton(Icons.Default.PlayArrow, contentDescription = "Play", onClick = {}, primary = true,
                            focusRequester = play, modifier = Modifier.testTag("primary"))
                        ControlButton(Icons.Default.ClosedCaption, contentDescription = "Captions", onClick = {},
                            modifier = Modifier.testTag("utility"))
                    }
                    ProgressBar(50, 100, {}, {})
                }
            }
        }
        fun hasAmberRing(bitmap: Bitmap) = (0 until bitmap.width / 4).any { x ->
            val pixel = bitmap.getPixel(x, bitmap.height / 2)
            android.graphics.Color.red(pixel) > 230 && android.graphics.Color.green(pixel) in 145..195 &&
                android.graphics.Color.blue(pixel) in 55..110
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); play.requestFocus() }
        val primary = compose.onNodeWithTag("primary").assertIsFocused().captureToImage().asAndroidBitmap()
        assertEquals(0xFF171A1C.toInt(), primary.getPixel(1, 1))
        assertTrue("Play has the amber focus ring", hasAmberRing(primary))
        assertTrue("Play glyph is bright", android.graphics.Color.red(primary.getPixel(primary.width / 2, primary.height / 2)) > 220)
        val idle = compose.onNodeWithTag("utility").captureToImage().asAndroidBitmap()
        assertTrue("Idle utility has no ring", !hasAmberRing(idle))
        compose.onNodeWithTag("primary").performKeyInput { pressKey(Key.DirectionRight) }
        val focused = compose.onNodeWithTag("utility").assertIsFocused().captureToImage().asAndroidBitmap()
        assertTrue("The ring follows focus to captions", hasAmberRing(focused))
        val idlePlay = compose.onNodeWithTag("primary").captureToImage().asAndroidBitmap()
        assertTrue("Play loses its ring", !hasAmberRing(idlePlay))
        assertTrue("Play remains dark", android.graphics.Color.red(idlePlay.getPixel(idlePlay.width / 5, idlePlay.height / 2)) < 65)
        val seek = compose.onNodeWithContentDescription(InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.cd_seek_bar))
            .assertHeightIsEqualTo(48.dp).captureToImage().asAndroidBitmap()
        assertTrue("Seek thumb has a white center", (0 until seek.height).any {
            val pixel = seek.getPixel(seek.width / 2, it)
            android.graphics.Color.red(pixel) > 240 && android.graphics.Color.green(pixel) > 240 &&
                android.graphics.Color.blue(pixel) > 240
        })
    }

    @Test fun vodSeekReachesSkipAndUpHidesControlsWithoutSeeking() {
        val play = FocusRequester()
        val seek = FocusRequester()
        val skip = FocusRequester()
        val controls = mutableStateOf(true)
        val skipVisible = mutableStateOf(false)
        var preview = 0
        var commits = 0
        var skipped = 0
        var hidden = 0
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            NuvioTheme {
                Column(Modifier.requiredSize(900.dp, 320.dp).background(Color(0xFF25211D)).padding(12.dp)) {
                    SkipIntroButton(SkipInterval(0.0, 60.0, "intro", "synthetic"), dismissed = false,
                        controlsVisible = controls.value, onSkip = { skipped++ }, onDismiss = {},
                        onVisibilityChanged = { skipVisible.value = it }, onHideControls = { hidden++ },
                        focusRequester = skip, downFocusRequester = if (controls.value) seek else null,
                        upFocusRequester = null)
                    if (controls.value) {
                        ProgressBar(10, 180, { preview++ }, { commits++ }, focusRequester = seek,
                            upFocusRequester = if (skipVisible.value) skip else null, downFocusRequester = play)
                        ControlButton(Icons.Default.PlayArrow, contentDescription = "Play", onClick = {}, primary = true,
                            focusRequester = play, upFocusRequester = seek, modifier = Modifier.testTag("vod_play"))
                    }
                }
            }
        }
        val seekLabel = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.cd_seek_bar)
        val skipLabel = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.skip_intro)
        compose.waitForIdle()
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); play.requestFocus() }
        compose.onNodeWithTag("vod_play").performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithContentDescription(seekLabel).assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithText(skipLabel).assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        compose.runOnIdle { assertEquals(0, preview); assertEquals(0, commits); assertEquals(0, skipped); assertEquals(1, hidden) }
        // Hidden controls resume the real 10s Skip countdown. Assert the key route now,
        // rather than asking autoAdvance to exhaust that finite timer before interacting.
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { controls.value = false }
        repeat(2) { compose.mainClock.advanceTimeByFrame() }
        compose.runOnIdle { skip.requestFocus() }
        compose.onNodeWithText(skipLabel).performKeyInput { pressKey(Key.DirectionUp) }
        compose.runOnIdle { assertEquals(2, hidden); assertEquals(0, skipped) }
    }

    @Test fun changingProgressDoesNotRemeasureTheActionDock() {
        val position = mutableStateOf(10L)
        var measures = 0
        // Stable instrumentation identity: recreating a LayoutModifier lambda during the
        // parent state read itself invalidates measurement, independently of the real dock.
        val countingModifier = Modifier.testTag("stable_dock").layout { measurable, constraints ->
            measures++
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        }
        compose.setContent {
            NuvioTheme {
                Column(Modifier.requiredSize(900.dp, 160.dp).background(Color(0xFF25211D))) {
                    ProgressBar(position.value, 180, {}, {})
                    PlayerGlassDock(countingModifier, trailingContent = { Text("0:10 / 3:00") }, transportControls = {
                        ControlButton(Icons.Default.PlayArrow, contentDescription = "Play", onClick = {}, primary = true)
                    }) {
                        ControlButton(Icons.Default.ClosedCaption, contentDescription = "Captions", onClick = {})
                    }
                }
            }
        }
        val bounds = compose.onNodeWithTag("stable_dock").fetchSemanticsNode().boundsInRoot
        val before = measures
        compose.runOnIdle { position.value = 90L }
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        assertEquals(bounds, compose.onNodeWithTag("stable_dock").fetchSemanticsNode().boundsInRoot)
        compose.runOnIdle { assertEquals("Seek paint must not resize the action row", before, measures) }
    }

    private fun save(name: String, bitmap: Bitmap) {
        val directory = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "kinno-glass-proof").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

}
