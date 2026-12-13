package com.nuvio.tv.ui.screens.detail

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DetailArtworkRefractionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    @SdkSuppress(minSdkVersion = 33)
    fun playLensKeepsCenterRegisteredBendsTheEdgeAndFallsBackWhenArtworkIsUnavailable() {
        val stripes = stripedArtwork(inverted = false)
        val inverse = stripedArtwork(inverted = true)
        val background = stripes.asImageBitmap()
        val canPresent = mutableStateOf(false)
        val scene = DetailArtworkScene(
            shade = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888),
            ground = Color.Black,
            canPresent = { canPresent.value },
        ).apply { artwork = stripes }
        val requester = FocusRequester()
        lateinit var input: InputModeManager
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1f), LocalDetailArtworkScene provides scene) {
                NuvioTheme {
                    input = LocalInputModeManager.current
                    Box(Modifier.requiredSize(224.dp, 100.dp).onGloballyPositioned {
                        scene.viewport = it.size
                        scene.origin = it.positionInRoot()
                    }.drawBehind { drawImage(background) }) {
                        Box(Modifier.offset(16.dp, 20.dp)) {
                            PlayButton("Play", onClick = {}, focusRequester = requester,
                                modifier = Modifier.requiredSize(180.dp, 48.dp).testTag("lens"))
                        }
                    }
                }
            }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); requester.requestFocus() }
        val control = compose.onNodeWithTag("lens").assertIsFocused()
        fun capture(): Bitmap {
            compose.mainClock.advanceTimeBy(1200)
            compose.waitForIdle()
            return control.captureToImage().asAndroidBitmap()
        }
        val fallback = capture()
        compose.runOnIdle { canPresent.value = true }
        val active = capture()
        // Invert only the shader's source. The visible bitmap behind the button stays fixed,
        // so the direction of this difference isolates the sample taken by the lens.
        compose.runOnIdle { scene.artwork = inverse }
        val inverted = capture()
        val midY = active.height / 2
        fun greenDifference(x: Int) =
            AndroidColor.green(active.getPixel(x, midY)) - AndroidColor.green(inverted.getPixel(x, midY))

        // Interior, away from label and icon: x=132 is on a dark stripe and 140 on light.
        // The quiet copper tint should still show a measurable change when the
        // sampled backdrop switches between black and white.
        val minSignal = 9
        assertTrue("Interior dark stripe at its original location", greenDifference(132) < -minSignal)
        assertTrue("Interior light stripe at its original location", greenDifference(140) > minSignal)
        // x=4 on the unobstructed background is dark. The curved left edge pulls its
        // sample inward across x=8 onto the adjacent light stripe.
        assertTrue("Curved edge samples the neighboring light stripe", greenDifference(4) > minSignal)

        compose.runOnIdle { scene.artwork = null }
        val missing = capture()
        for (x in listOf(4, 132, 140)) {
            assertEquals("Missing art uses the same material as an inactive scene at x=$x",
                fallback.getPixel(x, midY), missing.getPixel(x, midY))
        }
    }

    private fun stripedArtwork(inverted: Boolean): Bitmap {
        val pixels = IntArray(224 * 100) { index ->
            val light = (index % 224) % 16 >= 8
            if (light != inverted) AndroidColor.WHITE else AndroidColor.BLACK
        }
        return Bitmap.createBitmap(pixels, 224, 100, Bitmap.Config.ARGB_8888)
    }
}
