package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** Real GPU rendering at a fractional fade endpoint, with bright synthetic media underneath. */
@RunWith(AndroidJUnit4::class)
class ModernHeroGradientTest {
    @get:Rule val compose = createComposeRule()

    @Test fun petrolShadeProtectsTitleAndPreservesFarSideArtwork() {
        val ground = Color(0xFF172B32)
        val artwork = Color(0xFFFFCC80)
        compose.setContent {
            Box(Modifier.requiredSize(320.dp, 180.dp).background(artwork).testTag("petrol_hero")) {
                ModernHeroGradientLayer(ground, { false }, { 180.dp }, modifier = Modifier.fillMaxSize(),
                    petrolTitleShade = true)
            }
        }
        val pixels = compose.onNodeWithTag("petrol_hero").captureToImage().toPixelMap()
        val y = pixels.height / 4
        assertTrue(pixels[pixels.width / 10, y].red < 0.30f)
        val farSide = pixels[3 * pixels.width / 4, y]
        assertTrue(abs(farSide.red - artwork.red) < 0.01f &&
            abs(farSide.green - artwork.green) < 0.01f && abs(farSide.blue - artwork.blue) < 0.01f)
    }

    @Test fun headerExtendedArtworkDoesNotLeakAtFractionalGroundBoundary() {
        val ground = Color(0xFF0C1117)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, 1f)) {
                NuvioTheme {
                    Box(Modifier.requiredSize(500.dp, 300.dp).clipToBounds().testTag("hero_gradient")) {
                        val plane = Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)
                            .height(404.dp).offset(y = (-104).dp)
                        Box(plane.background(Color(0xFFF6D173)))
                        ModernHeroGradientLayer(ground, isFullScreen = { true },
                            rowsTop = { 207.28.dp }, modifier = plane)
                    }
                }
            }
        }
        val pixels = compose.onNodeWithTag("hero_gradient").captureToImage().toPixelMap()
        // 207.28dp mask coordinate -104dp chrome extension =206.56 physical px.
        // The formerly exposed scanline is206; every row below must be page ground.
        for (y in 206..214) {
            for (x in listOf(pixels.width / 2, pixels.width - 8)) {
                val actual = pixels[x, y]
                assertTrue("Bright media leaked at ($x,$y): $actual",
                    abs(actual.red - ground.red) < 0.015f &&
                        abs(actual.green - ground.green) < 0.015f &&
                        abs(actual.blue - ground.blue) < 0.015f)
            }
        }
    }
}
