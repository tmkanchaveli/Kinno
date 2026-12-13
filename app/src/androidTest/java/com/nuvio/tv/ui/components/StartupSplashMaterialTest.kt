package com.nuvio.tv.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Build
import android.os.SystemClock
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.navigation.PrimaryStartupCover
import com.nuvio.tv.ui.navigation.guardStartupActivation
import com.nuvio.tv.ui.navigation.skipCoveredHomeDraw
import com.nuvio.tv.R
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

private fun brightFillFraction(frame: Bitmap): Float {
    val y = frame.height / 2
    return (0 until frame.width).count { x ->
        val color = frame.getPixel(x, y)
        Color.red(color) > 190 && Color.green(color) > 155 && Color.red(color) > Color.blue(color) + 6
    }.toFloat() / frame.width
}

/** Synthetic loading presentation only; never opens an account, switches profile or starts playback. */
@RunWith(AndroidJUnit4::class)
class StartupSplashMaterialTest {
    @get:Rule val compose = createComposeRule()

    @Test fun okHeldThroughRevealCannotOpenHomeAndTheFirstRightMovesFocus() {
        val covered = mutableStateOf(true)
        val first = FocusRequester()
        lateinit var input: InputModeManager
        var deliveredOkEvents = 0
        var opened = 0
        compose.setContent {
            input = LocalInputModeManager.current
            Box {
                Row(Modifier.skipCoveredHomeDraw(covered.value).guardStartupActivation(covered.value)) {
                    Box(Modifier.size(64.dp).testTag("first").focusRequester(first)
                        .onPreviewKeyEvent {
                            if (it.key == Key.DirectionCenter) deliveredOkEvents++
                            false
                        }
                        .clickable { opened++ })
                    Box(Modifier.size(64.dp).testTag("second").clickable { opened++ })
                }
                PrimaryStartupCover(visible = covered.value, fadeOnExit = true) {}
            }
        }
        compose.runOnIdle {
            input.requestInputMode(InputMode.Keyboard)
            assertTrue(first.requestFocus())
        }
        val firstCard = compose.onNodeWithTag("first")
        firstCard.assertIsFocused().performKeyInput { keyDown(Key.DirectionCenter) }
        compose.runOnIdle { covered.value = false }
        compose.onNodeWithTag("primary_startup_cover").assertDoesNotExist()
        firstCard.performKeyInput {
            keyUp(Key.DirectionCenter)
            pressKey(Key.DirectionRight)
        }
        compose.onNodeWithTag("second").assertIsFocused()
        compose.runOnIdle {
            assertEquals(0, deliveredOkEvents)
            assertEquals(0, opened)
        }
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(AndroidKeyEvent.KEYCODE_DPAD_CENTER)
        compose.runOnIdle { assertEquals(1, opened) }
    }

    @Test fun okPressedBeforeHomeExistsCannotDeliverItsReleaseToTheNewCard() {
        val loading = mutableStateOf(true)
        val focus = FocusRequester()
        lateinit var input: InputModeManager
        var outerReleases = 0
        var cardReleases = 0
        compose.setContent {
            input = LocalInputModeManager.current
            Box(Modifier.onPreviewKeyEvent {
                if (it.key == Key.DirectionCenter && it.type == KeyEventType.KeyUp) outerReleases++
                false
            }) {
                if (loading.value) {
                    Box(Modifier.size(64.dp).focusRequester(focus).focusable())
                } else {
                    Box(Modifier.guardStartupActivation(covered = false)) {
                        Box(Modifier.size(64.dp).testTag("card").focusRequester(focus)
                            .onPreviewKeyEvent {
                                if (it.key == Key.DirectionCenter && it.type == KeyEventType.KeyUp) cardReleases++
                                false
                            }
                            .focusable())
                    }
                }
                PrimaryStartupCover(visible = loading.value) {}
            }
        }
        compose.runOnIdle {
            input.requestInputMode(InputMode.Keyboard)
            assertTrue(focus.requestFocus())
        }
        val remote = InstrumentationRegistry.getInstrumentation()
        val downAt = SystemClock.uptimeMillis()
        remote.sendKeySync(AndroidKeyEvent(downAt, downAt, AndroidKeyEvent.ACTION_DOWN,
            AndroidKeyEvent.KEYCODE_DPAD_CENTER, 0))
        compose.runOnIdle { loading.value = false }
        compose.onNodeWithTag("primary_startup_cover").assertDoesNotExist()
        compose.runOnIdle { assertTrue(focus.requestFocus()) }
        compose.onNodeWithTag("card").assertIsFocused()
        remote.sendKeySync(AndroidKeyEvent(downAt, SystemClock.uptimeMillis(), AndroidKeyEvent.ACTION_UP,
            AndroidKeyEvent.KEYCODE_DPAD_CENTER, 0))
        compose.runOnIdle {
            assertEquals("The old release reached the newly focused branch", 1, outerReleases)
            assertEquals("Home must consume the inherited release before the card", 0, cardReleases)
        }
    }

    @Test fun readyHomeStartsTheExitFadeAndSignalsWhenTheCoverIsGone() {
        val loading = mutableStateOf(true)
        var dismissals = 0
        var homeDraws = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Box(Modifier.size(64.dp).testTag("handoff").background(ComposeColor.Red)) {
                Box(Modifier.fillMaxSize().skipCoveredHomeDraw(loading.value).drawBehind {
                    homeDraws++
                    drawRect(ComposeColor.Blue)
                })
                PrimaryStartupCover(visible = loading.value, fadeOnExit = true, onHidden = { dismissals++ }) {
                    Box(Modifier.fillMaxSize().background(ComposeColor.White))
                }
            }
        }
        fun pixel(): Int {
            val frame = compose.onNodeWithTag("handoff").captureToImage().asAndroidBitmap()
            return frame.getPixel(frame.width / 2, frame.height / 2)
        }
        compose.mainClock.advanceTimeBy(224)
        compose.onNodeWithTag("primary_startup_cover").assertExists()
        assertEquals(Color.WHITE, pixel())
        compose.runOnIdle { assertEquals("Opaque loading must skip the Home draw", 0, homeDraws) }
        compose.runOnIdle { loading.value = false }
        compose.mainClock.advanceTimeBy(80)
        val transition = pixel()
        assertTrue("The fading cover must reveal the blue Home frame", Color.red(transition) in 1..254 &&
            Color.blue(transition) == 255)
        compose.runOnIdle { assertEquals(0, dismissals) }
        compose.mainClock.advanceTimeBy(160)
        assertEquals(Color.BLUE, pixel())
        compose.onNodeWithTag("primary_startup_cover").assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, dismissals) }
    }

    @Test fun avatarColourLeavesTheGroundUnchangedWhileTheAmberFillMoves() {
        val avatar = mutableStateOf<String?>("#FF00FF")
        compose.mainClock.autoAdvance = false
        compose.setContent { NuvioTheme { StartupSplashScreen(avatar.value, null) } }
        compose.mainClock.advanceTimeBy(500)
        val before = ground()
        compose.runOnIdle { avatar.value = "#00FF00" }
        compose.mainClock.advanceTimeByFrame()
        val after = ground()
        listOf(2 to 2, (before.width - 3) to 2, 2 to (before.height - 3),
            before.width / 2 to before.height / 3).forEach { (x, y) ->
            val pixel = before.getPixel(x, y)
            assertEquals("Avatar colour must not affect loading ground", pixel, after.getPixel(x, y))
            assertEquals("Charcoal ground stays flat behind the wordmark", Color.rgb(12, 17, 23), pixel)
        }
        val indicator = compose.onNodeWithTag("startup_loading_indicator")
        val fillFractions = mutableListOf<Float>()
        // Keep Compose's clock stopped. Native frames must advance even without
        // another Compose draw/layout pass while the launch screen is visible.
        compose.waitUntil(5_000) {
            fillFractions += brightFillFraction(indicator.captureToImage().asAndroidBitmap())
            fillFractions.maxOrNull()!! - fillFractions.minOrNull()!! > .08f
        }
        assertTrue("Warm ink stays inside the progress track: $fillFractions",
            fillFractions.all { it in .25f..0.9f })
        assertTrue("The indeterminate fill visibly changes between sampled frames: $fillFractions",
            fillFractions.maxOrNull()!! - fillFractions.minOrNull()!! > .08f)
    }

    @Test fun invalidCustomArtworkRetainsAnOpaqueNeutralFallback() {
        compose.setContent { NuvioTheme {
            StartupSplashScreen("#FF00FF", "file:///kinno-missing-loading-fixture.png")
        } }
        val pixel = ground().getPixel(2, 2)
        assertEquals("Missing artwork retains the charcoal launch ground", Color.rgb(12, 17, 23), pixel)
    }

    @Test fun launchThemeAndHandoffUseTheCentredKinnoWordmark() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val theme = ContextThemeWrapper(context, R.style.Theme_MyApplication_Launcher).theme
        if (Build.VERSION.SDK_INT >= 31) {
            val background = TypedValue()
            assertTrue(theme.resolveAttribute(android.R.attr.windowSplashScreenIconBackgroundColor, background, true))
            assertEquals("Android must show the wordmark without an icon background", Color.TRANSPARENT, background.data)
        }
        val value = TypedValue()
        val iconAttr = if (Build.VERSION.SDK_INT >= 31) android.R.attr.windowSplashScreenAnimatedIcon
            else android.R.attr.windowBackground
        assertTrue(theme.resolveAttribute(iconAttr, value, true))
        val drawable = context.resources.getDrawable(value.resourceId, theme)
        val density = context.resources.displayMetrics.density
        val edge = (288 * density).toInt()
        val bitmap = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, edge, edge)
        drawable.draw(Canvas(bitmap))
        var ivory = 0
        var orange = 0
        val radius = 96f * density + 1f
        for (y in 0 until edge) for (x in 0 until edge) {
            val pixel = bitmap.getPixel(x, y)
            if (Color.alpha(pixel) < 200 || Color.red(pixel) < 190) continue
            val dx = x - edge / 2f
            val dy = y - edge / 2f
            assertTrue("Wordmark fits Android's unmasked centre", dx * dx + dy * dy < radius * radius)
            if (Color.blue(pixel) > 175) ivory++ else orange++
        }
        bitmap.recycle()
        assertTrue("Both the folded symbol and lettering are visible", orange > 30 && ivory > 30)

        compose.setContent { NuvioTheme { StartupSplashScreen(null, null) } }
        val surface = compose.onNodeWithTag("startup_material_ground")
        val ground = surface.fetchSemanticsNode().boundsInRoot
        val mark = compose.onNodeWithContentDescription(context.getString(R.string.kinno_profile_brand))
            .fetchSemanticsNode().boundsInRoot
        assertTrue(abs(mark.center.x - ground.center.x) < 1f && abs(mark.center.y - ground.center.y) < 1f)
        val status = context.getString(R.string.account_loading)
        val indicator = compose.onNodeWithContentDescription(status).fetchSemanticsNode().boundsInRoot
        compose.onNodeWithText(status).assertDoesNotExist()
        assertTrue("The progress mark is centered under the wordmark", abs(indicator.center.x - ground.center.x) < 1f)
        assertTrue("The progress mark sits at the reference height",
            abs((indicator.center.y - ground.top) / ground.height - .619f) < .012f)
        assertTrue("The slim track scales with the viewport width",
            indicator.width / ground.width in .20f..0.24f && indicator.width / indicator.height in 18f..26f)
        val capture = File(context.cacheDir, "kinno-startup-proof.png")
        capture.outputStream().use {
            assertTrue(surface.captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    @Test fun explicitCustomArtworkIsStillDisplayed() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val image = File.createTempFile("kinno-loading-fixture-", ".png", context.cacheDir)
        val expected = Color.rgb(32, 76, 50)
        val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply { eraseColor(expected) }
        image.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        try {
            compose.setContent { NuvioTheme {
                StartupSplashScreen("#FF00FF", image.toURI().toString())
            } }
            compose.waitUntil(5_000) { ground().getPixel(2, 2) == expected }
            assertEquals(expected, ground().getPixel(2, 2))
        } finally {
            image.delete()
        }
    }

    private fun ground(): Bitmap = compose.onNodeWithTag("startup_material_ground")
        .captureToImage().asAndroidBitmap()
}

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class StartupSplashReducedMotionTest {
    @get:Rule val compose = createComposeRule(effectContext = object : MotionDurationScale {
        override val scaleFactor = 0f
    })

    @Test fun disabledAnimationsHoldASteadyPartialLine() {
        compose.mainClock.autoAdvance = false
        compose.setContent { NuvioTheme { StartupSplashScreen(null, null) } }
        val indicator = compose.onNodeWithTag("startup_loading_indicator")
        compose.mainClock.advanceTimeBy(32)
        val first = indicator.captureToImage().asAndroidBitmap()
        assertTrue("The resting mark is near 63% filled", brightFillFraction(first) in .59f..0.67f)
        compose.mainClock.advanceTimeBy(1_200)
        assertTrue("The resting mark remains unchanged", first.sameAs(indicator.captureToImage().asAndroidBitmap()))
    }
}
