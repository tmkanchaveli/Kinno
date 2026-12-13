package com.nuvio.tv.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.domain.model.AppTheme
import com.nuvio.tv.domain.model.CustomThemeColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KinnoMaterialRenderingTest {
    @get:Rule val compose = createComposeRule()

    @Test fun materialPanelRemainsOpaqueAndItsCornersStayClearOverChangingArt() {
        val artwork = mutableStateOf(Color.Red)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                Box(Modifier.requiredSize(180.dp, 80.dp).background(artwork.value).testTag("material")) {
                    KinnoMaterialBackground(Modifier.offset(20.dp, 20.dp).requiredSize(140.dp, 40.dp),
                        cornerRadius = 20.dp)
                }
            }
        }
        val before = compose.onNodeWithTag("material").captureToImage().toPixelMap()
        compose.runOnIdle { artwork.value = Color.Blue }
        val after = compose.onNodeWithTag("material").captureToImage().toPixelMap()
        assertEquals(before[90, 40].toArgb(), after[90, 40].toArgb())
        assertEquals(1f, after[90, 40].alpha)
        assertNotEquals(before[20, 20].toArgb(), after[20, 20].toArgb())
        assertEquals(Color.Blue.toArgb(), after[20, 20].toArgb())
    }

    @Test fun defaultDockTransmitsArtworkAndHasOpposingSpecularCorners() {
        val artwork = mutableStateOf(Color.Black)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                NuvioTheme {
                    Box(Modifier.requiredSize(152.dp, 80.dp).background(artwork.value).testTag("opticalDock")) {
                        Box(Modifier.offset(12.dp, 8.dp).requiredSize(128.dp, 64.dp)
                            .kinnoControlSurface(radius = 32.dp, dock = true))
                    }
                }
            }
        }
        val target = compose.onNodeWithTag("opticalDock")
        val dark = target.captureToImage().toPixelMap()
        compose.runOnIdle { artwork.value = Color.White }
        val light = target.captureToImage().toPixelMap()
        val transmitted = light[76, 40].red - dark[76, 40].red
        assertTrue("Artwork is visible through the dark lens: $transmitted", transmitted in 0.15f..0.50f)
        for (x in listOf(12, 139)) for (y in listOf(8, 71)) {
            assertEquals(Color.Black.toArgb(), dark[x, y].toArgb())
            assertEquals(Color.White.toArgb(), light[x, y].toArgb())
        }
        // Compare opposing shoulders at identical heights, cancelling the vertical
        // body gradient. A uniform rim or flipped lighting cannot satisfy both.
        var upperLeftGlint = 0f
        var lowerRightGlint = 0f
        for (dx in 4..19) for (dy in 3..19) {
            val left = 12 + dx
            val right = 139 - dx
            val top = 8 + dy
            val bottom = 71 - dy
            upperLeftGlint = maxOf(upperLeftGlint, dark[left, top].red - dark[right, top].red)
            lowerRightGlint = maxOf(lowerRightGlint, dark[right, bottom].red - dark[left, bottom].red)
        }
        assertTrue("Upper-left glint has directional contrast: $upperLeftGlint", upperLeftGlint > 0.16f)
        assertTrue("Lower-right glint has directional contrast: $lowerRightGlint", lowerRightGlint > 0.16f)
    }

    @Test fun selectionCanReverseMidTransitionWithoutLeavingAnOldRectangle() {
        val bounds = mutableStateOf(WaterlineBounds(10f, 10f, 60f, 36f))
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                Box(Modifier.requiredSize(220.dp, 60.dp).background(Color.Black).testTag("selection")) {
                    KinnoMaterialSelectionIndicator(bounds.value, 220f, Modifier.fillMaxSize())
                }
            }
        }
        compose.runOnIdle { bounds.value = WaterlineBounds(140f, 10f, 70f, 36f) }
        compose.mainClock.advanceTimeBy(64)
        compose.runOnIdle { bounds.value = WaterlineBounds(30f, 10f, 90f, 36f) }
        compose.mainClock.advanceTimeBy(240)
        val pixels = compose.onNodeWithTag("selection").captureToImage().toPixelMap()
        val selected = pixels[75, 28]
        assertTrue("Settled tab has a neutral highlight over black",
            selected.red > 0.08f && selected.red - selected.blue in 0f..0.04f)
        assertEquals(Color.Black.toArgb(), pixels[175, 28].toArgb())
        assertEquals(Color.Black.toArgb(), pixels[30, 10].toArgb())
    }

    @Test fun defaultControlsUsePetrolAndCopperAndRespectThemeChanges() {
        val theme = mutableStateOf(AppTheme.WHITE)
        val amoled = mutableStateOf(false)
        val artwork = mutableStateOf(Color.Black)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                NuvioTheme(appTheme = theme.value, amoledMode = amoled.value,
                    amoledSurfacesMode = amoled.value,
                    customThemeColors = CustomThemeColors.solid(0x0055CC)) {
                    Box(Modifier.requiredSize(160.dp, 40.dp).background(artwork.value).testTag("controls")) {
                        Box(Modifier.requiredSize(80.dp, 40.dp).kinnoControlSurface(dock = true))
                        Box(Modifier.offset(x = 80.dp).requiredSize(80.dp, 40.dp)
                            .kinnoControlSurface(selected = true))
                    }
                }
            }
        }
        fun sample() = compose.onNodeWithTag("controls").captureToImage().toPixelMap()
        val petrol = sample()
        assertTrue(petrol[40, 8].blue > petrol[40, 8].red)
        assertTrue(petrol[40, 8].green > petrol[40, 32].green)
        assertTrue(petrol[120, 20].red > petrol[120, 20].blue)
        compose.runOnIdle { theme.value = AppTheme.CUSTOM }
        val custom = sample()
        assertTrue(custom[120, 20].blue > custom[120, 20].red)
        compose.runOnIdle { artwork.value = Color.White }
        val customOnWhite = sample()
        assertEquals(custom[40, 20].toArgb(), customOnWhite[40, 20].toArgb())
        assertEquals(custom[120, 20].toArgb(), customOnWhite[120, 20].toArgb())
        compose.runOnIdle { theme.value = AppTheme.WHITE; amoled.value = true }
        assertEquals(Color.Black.toArgb(), sample()[40, 20].toArgb())
    }
}
