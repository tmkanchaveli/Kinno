package com.nuvio.tv.ui.theme

import android.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color as UiColor
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TvSmokedSurfaceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun sharpVideoBoundaryShowsThroughTintAndTheTopRimIsOnePixel() {
        compose.setContent {
            Box(Modifier.size(160.dp, 60.dp).testTag("scene").drawBehind {
                drawRect(UiColor.Black)
                val split = (size.width.toInt() / 2).toFloat()
                drawRect(UiColor.White, Offset(split, 0f), Size(size.width - split, size.height))
            }) {
                Box(Modifier.fillMaxSize().tvSmokedSurface(12.dp))
            }
        }
        val frame = compose.onNodeWithTag("scene").captureToImage().asAndroidBitmap()
        val y = frame.height / 2
        val x = frame.width / 2
        fun assertRgb(pixel: Int, red: Int, green: Int, blue: Int) {
            assertTrue("Unexpected blended surface " + Integer.toHexString(pixel),
                Color.red(pixel) in red-2..red+2 && Color.green(pixel) in green-2..green+2 &&
                    Color.blue(pixel) in blue-2..blue+2)
        }
        assertRgb(frame.getPixel(x - 1, y), 13, 19, 24)
        assertRgb(frame.getPixel(x, y), 51, 57, 62)
        assertRgb(frame.getPixel(x / 2, 0), 47, 52, 56)
        assertRgb(frame.getPixel(x / 2, 1), 13, 19, 24)
        assertRgb(frame.getPixel(x / 2, frame.height - 1), 13, 19, 24)
    }
}
