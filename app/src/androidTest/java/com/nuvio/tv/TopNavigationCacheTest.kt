@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
package com.nuvio.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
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
import androidx.test.platform.app.InstrumentationRegistry
import android.graphics.Bitmap
import java.io.File
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** Actual complete production dock; no account, player, provider or device-setting changes. */
@RunWith(AndroidJUnit4::class)
class TopNavigationCacheTest {
    @get:Rule val compose = createComposeRule()

    private class Fixture {
        var cached by mutableStateOf(false)
        var route by mutableStateOf(Screen.Home.route)
        var background by mutableStateOf(Color(0xFF153C51))
        val requests = listOf(Screen.Home.route, Screen.LiveTv.route, Screen.Sports.route,
            Screen.Search.route, Screen.Settings.route).associateWith { FocusRequester() }
        val content = FocusRequester()
        lateinit var input: InputModeManager
        val clicks = mutableListOf<String>()
    }

    @Test fun completeDockKeepsOriginalPixelsAndFocusWhenCached() {
        val f = fixture()
        focusHome(f)
        val bounds = compose.onNodeWithTag("top_nav_home").getUnclippedBoundsInRoot()
        val reference = capture()
        compose.runOnIdle { f.cached = true }
        settle()
        samePixels(reference, capture())
        compose.onNodeWithTag("top_nav_home").assertIsFocused().assertIsSelected()
        assertEquals(bounds, compose.onNodeWithTag("top_nav_home").getUnclippedBoundsInRoot())
    }

    @Test fun narrowRtlDockKeepsOriginalPixelsAndAllTargets() {
        val f = fixture(narrow = true, rtl = true, scale = 1.3f)
        focusHome(f)
        val reference = capture()
        compose.runOnIdle { f.cached = true }
        settle()
        samePixels(reference, capture())
        listOf("home", "live_tv", "sports", "profile", "search", "settings").forEach {
            compose.onNodeWithTag("top_nav_$it").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        }
    }

    @Test fun cachedDockDoesNotFreezeThePageBehindTransparentRegions() {
        val f = fixture()
        compose.runOnIdle { f.cached = true }
        settle()
        val before = capture().toPixelMap()
        compose.runOnIdle { f.background = Color(0xFF5B193C) }
        settle()
        val after = capture().toPixelMap()
        assertTrue("The underlying page remains live", before[1,1] != after[1,1])
        assertEquals(Color(0xFF5B193C), after[1,1])
        assertEquals(Color(0xFF5B193C), after[after.width - 2, after.height - 2])
    }

    @Test fun cachedSelectionFocusAndCallbacksStayLive() {
        val f = fixture()
        focusHome(f)
        compose.runOnIdle { f.cached = true }
        val before = capture()
        compose.runOnIdle { f.route = Screen.LiveTv.route }
        settle()
        compose.onNodeWithTag("top_nav_live_tv").assertIsSelected()
        compose.onNodeWithTag("top_nav_home").assertIsNotSelected()
        val after = capture()
        val firstPixels = before.toPixelMap(); val nextPixels = after.toPixelMap()
        var changed = 0
        for (y in 0 until before.height) for (x in 0 until before.width) {
            if (abs(firstPixels[x,y].red - nextPixels[x,y].red) > 0.03f ||
                abs(firstPixels[x,y].green - nextPixels[x,y].green) > 0.03f) changed++
        }
        assertTrue("Selection repaints the cached dock", changed > 40)
        compose.onNodeWithTag("top_nav_settings").performTouchInput { click() }
        settle()
        compose.runOnIdle { assertEquals(listOf(Screen.Settings.route), f.clicks) }
        compose.onNodeWithTag("top_nav_settings").assertIsSelected()
    }

    private fun fixture(narrow: Boolean = false, rtl: Boolean = false, scale: Float = 1f): Fixture {
        val f = Fixture()
        compose.setContent {
            val density = LocalDensity.current.density
            f.input = LocalInputModeManager.current
            CompositionLocalProvider(LocalDensity provides Density(density, scale),
                LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                NuvioTheme {
                    Box(Modifier.requiredSize(if (narrow) 640.dp else 960.dp, 96.dp)
                        .background(f.background).testTag("cache_fixture")) {
                        Box(Modifier.padding(top = 80.dp).size(8.dp).focusRequester(f.content).focusable())
                        TopNavigationDock(f.route, "Temo", f.requests, f.content, {},
                            onSwitchProfile = { f.clicks += "profile" },
                            onNavigate = { f.clicks += it; f.route = it }, cacheHeader = f.cached)
                    }
                }
            }
        }
        settle()
        return f
    }

    private fun focusHome(f: Fixture) {
        compose.runOnIdle { f.input.requestInputMode(InputMode.Keyboard); f.requests.getValue(Screen.Home.route).requestFocus() }
        settle()
    }
    private fun settle() { compose.mainClock.advanceTimeBy(350); compose.waitForIdle() }
    private fun capture() = compose.onNodeWithTag("cache_fixture", useUnmergedTree = true).captureToImage()
    private fun samePixels(a: ImageBitmap, b: ImageBitmap) {
        assertEquals(a.width, b.width); assertEquals(a.height, b.height)
        val p=a.toPixelMap(); val q=b.toPixelMap()
        // Flat colours keep the original two-step allowance. GPU antialiasing of the same
        // high-contrast edge can differ on an opaque target and a transparent cached layer.
        val limit=2.01f/255f
        var changed = 0
        var invalid = 0
        var peak = 0f
        var worst = ""
        fun rgbDifference(first: Color, next: Color): Float =
            maxOf(abs(first.red-next.red), abs(first.green-next.green), abs(first.blue-next.blue))
        for(y in 0 until a.height) for(x in 0 until a.width) {
            val first=p[x,y]; val next=q[x,y]
            val alphaDifference = abs(first.alpha - next.alpha)
            val difference = maxOf(rgbDifference(first, next), alphaDifference)
            if (difference > limit) {
                changed++
                if (difference > peak) { peak = difference; worst = "($x,$y) $first / $next" }
                val strongEdge = ((y - 1).coerceAtLeast(0)..(y + 1).coerceAtMost(a.height - 1)).any { sy ->
                    ((x - 1).coerceAtLeast(0)..(x + 1).coerceAtMost(a.width - 1)).any { sx ->
                        rgbDifference(first, p[sx, sy]) >= 48f / 255f
                    }
                }
                if (!strongEdge || difference > 8.01f / 255f || alphaDifference > limit) invalid++
            }
        }
        if (invalid > 0 || changed > a.width * a.height * 0.003) {
            val directory = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "kinno-glass-proof")
            directory.mkdirs()
            for ((name, image) in listOf("direct" to a, "cached" to b)) {
                File(directory, "header-${a.width}-$name.png").outputStream().use { output ->
                    image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, output)
                }
            }
            fail("$invalid invalid and $changed total edge exceptions across ${a.width * a.height} pixels; max ${peak * 255} at $worst")
        }
    }
}
