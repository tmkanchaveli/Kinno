@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.nuvio.tv.ui.components

import android.content.Context
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.ContinueWatchingCardStyle
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.ui.screens.home.ContinueWatchingItem
import com.nuvio.tv.ui.screens.home.petrolContinueWatchingWidth
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ModernContinueWatchingCardTest {
    @get:Rule val compose = createComposeRule()
    private val item = ContinueWatchingItem.InProgress(WatchProgress(
        contentId = "fixture", contentType = "series", name = "Fixture series",
        poster = null, backdrop = null, logo = null, videoId = "fixture:1:1",
        season = 1, episode = 1, episodeTitle = "The full episode title",
        position = 60_000L, duration = 600_000L, lastWatched = 1L,
    ))

    @Test @SdkSuppress(minSdkVersion = 26)
    fun petrolCardFitsFiveAcrossAndDrawsTheActualWatchedFraction() {
        val width = petrolContinueWatchingWidth(960.dp)
        val height = width * (9f / 16f)
        assertEquals(164.8f, width.value, 0.001f)
        compose.setContent {
            NuvioTheme {
                ContinueWatchingCard(item, {}, {}, modifier = Modifier.testTag("petrol-card"),
                    cardWidth = width, imageHeight = height, compactMetadata = true, petrolShelf = true)
            }
        }
        val card = compose.onNodeWithTag("petrol-card").assertWidthIsEqualTo(width).assertHeightIsEqualTo(height)
        val pixels = card.captureToImage().toPixelMap()
        fun hasAmberTrackAt(xDp: Float): Boolean {
            val x = (xDp / width.value * pixels.width).toInt()
            val rows = (pixels.height * 0.89f).toInt() until pixels.height
            return rows.any { y ->
                val color = pixels[x, y]
                kotlin.math.abs(color.red - 230f / 255f) < 0.03f &&
                    kotlin.math.abs(color.green - 164f / 255f) < 0.03f &&
                    kotlin.math.abs(color.blue - 87f / 255f) < 0.03f
            }
        }
        // The fixture watched 10%: the inset track's amber portion is x=7.5..22.5dp.
        assertFalse(hasAmberTrackAt(3f))
        assertTrue(hasAmberTrackAt(14f))
        assertFalse(hasAmberTrackAt(30f))
    }

    @Test fun compactCardKeepsFullSpokenContextAndOriginalArtworkBounds() {
        val compact = mutableStateOf(false)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val episode = context.getString(R.string.season_episode_format, 1, 1)
        val status = context.getString(R.string.cw_min_left, 9)
        compose.setContent {
            NuvioTheme {
                ContinueWatchingCard(item, {}, {}, modifier = Modifier.testTag("card"),
                    cardWidth = 288.dp, imageHeight = 162.dp, compactMetadata = compact.value)
            }
        }
        compose.onNodeWithTag("card").assertWidthIsEqualTo(288.dp).assertHeightIsEqualTo(162.dp)
        compose.onNodeWithText("The full episode title", useUnmergedTree = true).assertExists()
        compose.onNodeWithText(status, useUnmergedTree = true).assertExists()
        val bounds = compose.onNodeWithTag("card").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { compact.value = true }
        compose.onNodeWithContentDescription("Fixture series, $episode, The full episode title, $status")
            .assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithText(status, useUnmergedTree = true).assertDoesNotExist()
        assertEquals(bounds, compose.onNodeWithTag("card").fetchSemanticsNode().boundsInRoot)
    }

    @Test fun compactCardRetainsRemotePlayLongPressAndMenuWithoutDuplicateActions() {
        var plays = 0
        var options = 0
        val focus = FocusRequester()
        compose.setContent {
            val input = LocalInputModeManager.current
            NuvioTheme {
                ContinueWatchingCard(item, { plays++ }, { options++ },
                    modifier = Modifier.testTag("card").focusRequester(focus), compactMetadata = true)
            }
            LaunchedEffect(Unit) { input.requestInputMode(InputMode.Keyboard); focus.requestFocus() }
        }
        val card = compose.onNodeWithTag("card").assertIsFocused()
        val bounds = card.fetchSemanticsNode().boundsInRoot
        card.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(1, plays); assertEquals(0, options) }
        card.performKeyInput {
            keyDown(Key.DirectionCenter)
            advanceEventTime(1_000)
            keyUp(Key.DirectionCenter)
        }
        compose.runOnIdle { assertEquals(1, plays); assertEquals(1, options) }
        card.performKeyInput { pressKey(Key.Menu) }
        compose.runOnIdle { assertEquals(1, plays); assertEquals(2, options) }
        card.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(2, plays); assertEquals(2, options) }
        card.assertIsFocused()
        assertEquals(bounds, card.fetchSemanticsNode().boundsInRoot)
    }

    @Test fun compactOptionDoesNotAlterPosterOrWideLayoutSemanticsOrBounds() {
        val style = mutableStateOf(ContinueWatchingCardStyle.POSTER)
        val compact = mutableStateOf(false)
        compose.setContent {
            NuvioTheme {
                ContinueWatchingCard(item, {}, {}, modifier = Modifier.testTag("card"),
                    cardStyle = style.value, compactMetadata = compact.value)
            }
        }
        listOf(ContinueWatchingCardStyle.POSTER, ContinueWatchingCardStyle.WIDE).forEach { nextStyle ->
            compose.runOnIdle { style.value = nextStyle; compact.value = false }
            val before = compose.onNodeWithTag("card").fetchSemanticsNode()
            val beforeText = before.config[SemanticsProperties.Text]
            compose.runOnIdle { compact.value = true }
            val after = compose.onNodeWithTag("card").fetchSemanticsNode()
            assertEquals(before.boundsInRoot, after.boundsInRoot)
            assertEquals(beforeText, after.config[SemanticsProperties.Text])
        }
    }
}
