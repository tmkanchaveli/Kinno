package com.nuvio.tv.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
import androidx.test.filters.SdkSuppress
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KinnoNestedGlassBoundaryTest {
    @get:Rule val compose = createComposeRule()

    @Test @SdkSuppress(minSdkVersion = 33)
    fun selectedLensDoesNotShadeItsCaptureRectangleOverTheParentCapsule() {
        val selected = mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, 1f)) {
                val backdrop = remember { HazeState() }
                Box(Modifier.requiredSize(240.dp, 72.dp).testTag("nested_glass")) {
                    Canvas(Modifier.fillMaxSize().hazeSource(backdrop)) {
                        drawRect(Color(0xFF324960))
                        for (x in 0..240 step 12) drawRect(Color(0xFFB9C9DB),
                            Offset(x.dp.toPx(), 0f), Size(6.dp.toPx(), size.height))
                    }
                    KinnoLiquidGlassBackground(Modifier.offset(12.dp, 12.dp).requiredSize(216.dp, 48.dp),
                        hazeState = backdrop, cornerRadius = 24.dp)
                    if (selected.value) KinnoLiquidGlassBackground(
                        Modifier.offset(20.dp, 20.dp).requiredSize(90.dp, 32.dp),
                        hazeState = backdrop, cornerRadius = 16.dp,
                        tint = Color(0xFFB94B08).copy(alpha = 0.22f))
                }
            }
        }
        val fixture = compose.onNodeWithTag("nested_glass")
        val parent = fixture.captureToImage().toPixelMap()
        compose.runOnIdle { selected.value = true }
        val nested = fixture.captureToImage().toPixelMap()
        // Inside the selected lens's 12dp sample margin, outside its rounded silhouette.
        val exterior = listOf(44 to 44, 48 to 48, 212 to 44, 212 to 100,
            80 to 32, 120 to 112, 24 to 72, 232 to 72)
        exterior.forEach { (x, y) ->
            assertEquals("Selection must preserve the parent material outside its pill at ($x,$y)",
                parent[x, y].toArgb(), nested[x, y].toArgb())
        }
        assertTrue("Selected lens must still render its material",
            parent[130, 72].toArgb() != nested[130, 72].toArgb())
    }
}
