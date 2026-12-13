@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
package com.nuvio.tv.ui.screens.livetv

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.tv.material3.Text
import com.nuvio.tv.core.livetv.LiveTvChannel
import com.nuvio.tv.core.livetv.LiveTvNowNext
import com.nuvio.tv.core.livetv.LiveTvProgram
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** Actual button/row pixels and callbacks. No account, provider, settings or network writes. */
@RunWith(AndroidJUnit4::class)
class LiveTvDecorationCacheTest {
    @get:Rule val compose = createComposeRule()
    private class Fixture {
        var cached by mutableStateOf(false)
        var primary by mutableStateOf(false)
        var enabled by mutableStateOf(true)
        var background by mutableStateOf(Color(0xFF17384B))
        var now by mutableLongStateOf(20000L)
        var title by mutableStateOf("First programme")
        var width by mutableStateOf(680.dp)
        val rowFocus = FocusRequester()
        val sinkFocus = FocusRequester()
        lateinit var input: InputModeManager
        var plays = 0
        var observedRowFocused = false
        val rowFocusEvents = mutableListOf<Boolean>()
    }
    @Test fun rowFocusPixelsBoundsAndRemoteCallbackSurviveDecorationCaching() {
        val f = fixture()
        compose.runOnIdle { f.input.requestInputMode(InputMode.Keyboard); f.rowFocus.requestFocus() }
        settle()
        val row = compose.onNodeWithText("Test channel")
        row.assertIsFocused()
        compose.runOnIdle {
            assertTrue("The caller receives real row focus", f.observedRowFocused)
            assertTrue(f.rowFocusEvents.contains(true))
        }
        val bounds = row.getUnclippedBoundsInRoot()
        val before = capture()
        compose.runOnIdle { f.cached = true }
        settle(); samePixels(before, capture())
        row.assertIsFocused()
        assertEquals(bounds, row.getUnclippedBoundsInRoot())
        row.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(1, f.plays) }
        row.performTouchInput { click() }
        compose.runOnIdle {
            assertEquals("A pointer click invokes the row exactly once", 2, f.plays)
            f.input.requestInputMode(InputMode.Keyboard)
            f.sinkFocus.requestFocus()
        }
        settle()
        row.assertIsNotFocused()
        compose.runOnIdle {
            assertFalse("The caller receives loss of row focus", f.observedRowFocused)
            assertEquals(false, f.rowFocusEvents.last())
            assertEquals(2, f.plays)
        }
    }
    @Test fun rtlAndMaximumTextKeepOriginalPixelsWhenDecorationCached() {
        val f = fixture(scale = 2f, rtl = true)
        val before = capture()
        compose.runOnIdle { f.cached = true }
        settle(); samePixels(before, capture())
        compose.onNodeWithText("Action").assertHasClickAction().assertHeightIsAtLeast(48.dp)
    }
    @Test fun cachedDecorationRefreshesStateSizeAndTransparentCorners() {
        val f = fixture()
        compose.runOnIdle { f.cached = true }
        settle()
        val before = compose.onNodeWithText("Action").captureToImage().toPixelMap()
        compose.runOnIdle { f.background = Color(0xFF5B193C); f.primary = true; f.width = 620.dp }
        settle()
        val after = compose.onNodeWithText("Action").captureToImage().toPixelMap()
        assertTrue("The transparent cached corner still shows the changing parent", before[1,1] != after[1,1])
        assertEquals(Color(0xFF5B193C), after[1,1])
        val cached = capture()
        compose.runOnIdle { f.cached = false }
        settle(); samePixels(cached, capture())
        compose.runOnIdle { f.cached = true; f.enabled = false }
        settle()
        compose.onNodeWithText("Action").assertIsNotEnabled().performTouchInput { click() }
        compose.runOnIdle { assertEquals(0, f.plays) }
        val disabled = capture()
        compose.runOnIdle { f.cached = false }
        settle(); samePixels(disabled, capture())
    }
    @Test fun titleAndProgressRemainLiveOutsideTheDecorationLayer() {
        val f = fixture()
        compose.runOnIdle { f.cached = true }
        settle()
        val before = capture().toPixelMap()
        compose.runOnIdle { f.title = "Second programme"; f.now = 80000L }
        settle()
        compose.onNodeWithText("Second programme").assertExists()
        compose.onNodeWithText("First programme").assertDoesNotExist()
        val cached = capture(); val after = cached.toPixelMap()
        var changed = 0
        for (y in 0 until after.height) for (x in 0 until after.width) {
            if (abs(before[x,y].red - after[x,y].red) > 0.03f) changed++
        }
        assertTrue("New title and progress repaint while decoration stays cached", changed > 10)
        compose.runOnIdle { f.cached = false }
        settle(); samePixels(cached, capture())
    }
    private fun fixture(scale: Float = 1f, rtl: Boolean = false): Fixture {
        val f = Fixture()
        compose.setContent {
            val d = LocalDensity.current.density
            f.input = LocalInputModeManager.current
            CompositionLocalProvider(LocalDensity provides Density(d, scale),
                LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                NuvioTheme {
                    Column(Modifier.width(f.width).background(f.background).padding(8.dp).testTag("cache_scene"),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiveTvButton({ f.plays++ }, Modifier.width(200.dp), enabled = f.enabled,
                            pill = true, primary = f.primary, decorationCached = f.cached) { Text("Action") }
                        ChannelRow(LiveTvChannel("test", "Test channel", "https://example.invalid/test"),
                            LiveTvNowNext(LiveTvProgram(f.title, 0L, 100000L), null), false, f.now,
                            Modifier.focusRequester(f.rowFocus).onFocusChanged {
                                f.observedRowFocused = it.isFocused
                                f.rowFocusEvents += it.isFocused
                            }, { f.plays++ }, inlineLabels = scale > 1.2f)
                        Box(Modifier.size(48.dp).focusRequester(f.sinkFocus).focusable())
                    }
                }
            }
        }
        settle(); return f
    }
    private fun capture(): ImageBitmap = compose.onNodeWithTag("cache_scene").captureToImage()
    private fun settle() { compose.mainClock.advanceTimeBy(400); compose.waitForIdle() }
    private fun samePixels(a: ImageBitmap, b: ImageBitmap) {
        assertEquals(a.width, b.width); assertEquals(a.height, b.height)
        val x = a.toPixelMap(); val y = b.toPixelMap()
        for (row in 0 until a.height) for (column in 0 until a.width) {
            val p=x[column,row]; val q=y[column,row]
            assertTrue("pixel[$column,$row] changes beyond the existing2/255 allowance",
                abs(p.red-q.red) <= 2.01f/255 && abs(p.green-q.green) <= 2.01f/255 &&
                    abs(p.blue-q.blue) <= 2.01f/255 && abs(p.alpha-q.alpha) <= 2.01f/255)
        }
    }
}
