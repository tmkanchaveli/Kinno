@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.nuvio.tv.ui.screens.home

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.ui.components.HeroCarousel
import com.nuvio.tv.ui.components.HeroCarouselBackdrop
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.asStable
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FeaturedCarouselArtworkTest {
    @get:Rule val compose = createComposeRule()

    @Test fun gridFeaturedStripKeepsArtworkAcrossTheCaptionTransition() = checkSelection(fullPage = false)

    @Test fun classicFullPageBackdropFollowsTheSelectedSlide() = checkSelection(fullPage = true)

    private fun checkSelection(fullPage: Boolean) {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val files = listOf(Color.RED, Color.BLUE).mapIndexed { index, color ->
            File.createTempFile("featured-hero-", ".png", cache).apply {
                val bitmap = if (index == 0) Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
                    else Bitmap.createBitmap(1280, 1920, Bitmap.Config.ARGB_8888)
                try {
                    bitmap.eraseColor(color)
                    outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                } finally { bitmap.recycle() }
            }
        }
        val items = files.mapIndexed { index, file ->
            val titleArtwork = Uri.fromFile(file).toString()
            MetaPreview(id = file.name, type = ContentType.MOVIE, name = "Film $index", poster = null,
                posterShape = PosterShape.POSTER, background = titleArtwork.takeIf { index == 0 },
                rawPosterUrl = titleArtwork.takeIf { index == 1 },
                logo = null, description = null, releaseInfo = null, imdbRating = null, genres = emptyList())
        }.asStable()
        val focus = FocusRequester()
        lateinit var input: InputModeManager
        try {
            compose.setContent {
                input = LocalInputModeManager.current
                NuvioTheme {
                    var selected by remember { mutableStateOf(items[0]) }
                    Box(Modifier.requiredSize(320.dp, 180.dp).testTag("artwork")) {
                        if (fullPage) HeroCarouselBackdrop(selected, fullPage = true, modifier = Modifier.fillMaxSize())
                        HeroCarousel(items, onItemClick = {}, onActiveItemChanged = { selected = it },
                            focusRequester = focus, showBackdrop = !fullPage, modifier = Modifier.testTag("slides"))
                    }
                }
            }
            compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); focus.requestFocus() }
            val artwork = compose.onNodeWithTag("artwork")
            fun sample(): Int = artwork.captureToImage().asAndroidBitmap().let {
                it.getPixel(it.width * 9 / 10, it.height / 8)
            }
            compose.waitUntil(8_000) { Color.red(sample()) > 190 }
            compose.mainClock.autoAdvance = false
            compose.onNodeWithTag("slides").performKeyInput { pressKey(Key.DirectionRight) }
            compose.mainClock.advanceTimeByFrame()
            assertTrue("The outgoing artwork survives the slide's first frame", Color.red(sample()) > 175)
            compose.mainClock.autoAdvance = true
            compose.waitUntil(8_000) { Color.blue(sample()) > 190 }
        } finally {
            compose.mainClock.autoAdvance = true
            files.forEach { it.delete() }
        }
    }
}
