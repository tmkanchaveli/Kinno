package com.nuvio.tv.ui.screens.player

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.ui.theme.NuvioTheme
import java.io.File
import java.text.NumberFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaLoadingOverlayTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun knownZeroAndFractionHaveOneRangeAndUnknownProgressHasNoPercent() {
        val fraction = mutableStateOf<Float?>(0f)
        compose.setContent {
            NuvioTheme {
                LoadingOverlay(true, null, title = "Test film", message = "Buffering", progress = fraction.value)
            }
        }
        val matcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)
        fun range(): ProgressBarRangeInfo = compose.onAllNodes(matcher, useUnmergedTree = true)
            .fetchSemanticsNodes().single().config[SemanticsProperties.ProgressBarRangeInfo]
        val percent = NumberFormat.getPercentInstance(context.resources.configuration.locales[0])
        for (known in listOf(0f, 0.42f)) {
            compose.runOnIdle { fraction.value = known }
            val actual = range()
            assertEquals(0f..1f, actual.range)
            assertEquals(known, actual.current, 0.0001f)
            compose.onNodeWithText(percent.format(known.toDouble()), substring = true, useUnmergedTree = true)
                .assertIsDisplayed()
        }
        for (unknown in listOf(null, Float.NaN, Float.POSITIVE_INFINITY)) {
            compose.runOnIdle { fraction.value = unknown }
            assertEquals(ProgressBarRangeInfo.Indeterminate, range())
            compose.onAllNodesWithText(percent.format(0), substring = true, useUnmergedTree = true).assertCountEquals(0)
            compose.onAllNodesWithText(percent.format(0.42), substring = true, useUnmergedTree = true).assertCountEquals(0)
        }
    }

    @Test fun titleAndStatusRemainReadableOverRealBrightArtwork() {
        val image = File.createTempFile("media-loading-art-", ".png", context.cacheDir)
        val title = "Snow on the Coast"
        val status = "Preparing the stream"
        val artwork = mutableStateOf<String?>(null)
        try {
            val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.WHITE)
            image.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
            compose.setContent {
                NuvioTheme {
                    Box(Modifier.requiredSize(640.dp, 360.dp).testTag("loading_scene")) {
                        LoadingOverlay(true, artwork.value, title = title, message = status, progress = 0.42f)
                    }
                }
            }
            val scene = compose.onNodeWithTag("loading_scene")
            fun farSide(): Float = scene.captureToImage().toPixelMap().let { it[it.width * 7 / 8, it.height / 6].green }
            val emptyGround = farSide()
            compose.runOnIdle { artwork.value = image.toURI().toString() }
            compose.waitUntil(5_000) { farSide() > emptyGround + 0.12f }
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText(title, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            for (label in listOf(title, status)) {
                val node = compose.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
                val pixels = node.captureToImage().toPixelMap()
                // Compare the brightest glyph interior with the nearby backing on the same scanline.
                val contrast = (0 until pixels.height).maxOf { y ->
                    var low = 1f
                    var high = 0f
                    for (x in 0 until pixels.width) {
                        val luminance = pixels[x, y].luminance()
                        low = minOf(low, luminance)
                        high = maxOf(high, luminance)
                    }
                    (high + 0.05f) / (low + 0.05f)
                }
                assertTrue("Readable \"$label\" on white artwork (contrast $contrast)", contrast >= 4.5f)
            }
            File(context.cacheDir, "kinno-media-loading-proof.png").outputStream().use {
                assertTrue(scene.captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            image.delete()
        }
    }
}
