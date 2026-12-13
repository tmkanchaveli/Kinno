package com.nuvio.tv.ui.components

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.ui.theme.NuvioTheme
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LandscapeGridCaptionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun posterFailureShowsAReadableTitleAndHealthyArtReplacesIt() {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val absent = File(cache, "absent-poster-" + System.nanoTime()).toURI().toString()
        val background = mutableStateOf<String?>(null)
        val focus = FocusRequester()
        val healthy = File.createTempFile("grid-healthy-poster-", ".png", cache)
        val item = MetaPreview(id = "fixture", type = ContentType.MOVIE, name = "Quiet Night",
            poster = null, posterShape = PosterShape.POSTER, background = null, logo = null, description = null,
            releaseInfo = null, imdbRating = null, genres = emptyList())
        try {
            val bitmap = Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.GREEN)
            healthy.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            compose.setContent {
                NuvioTheme {
                    CompositionLocalProvider(LocalLandscapePosterMode provides false) {
                        GridContentCard(item.copy(poster = absent, rawPosterUrl = "$absent-original", background = background.value),
                            {}, Modifier.testTag("poster_fixture"), showLabel = false, focusRequester = focus,
                            imageCrossfade = false, sharedBackdrop = CatalogBackdropArtwork(absent, painter = null))
                    }
                }
            }
            compose.runOnIdle { assertTrue(focus.requestFocus()) }
            compose.waitUntil(6_000) {
                compose.onAllNodesWithTag("catalog_poster_fallback", true).fetchSemanticsNodes().isNotEmpty()
            }
            val pixels = compose.onNodeWithTag("poster_fixture").captureToImage().toPixelMap()
            val ground = pixels[pixels.width / 4, pixels.height / 5].luminance()
            val brightest = (pixels.width / 5 until pixels.width * 4 / 5).maxOf { x ->
                (pixels.height / 3 until pixels.height * 2 / 3).maxOf { y -> pixels[x, y].luminance() }
            }
            assertTrue("Fallback type is legible on the poster face", (brightest + .05f) / (ground + .05f) >= 4.5f)

            // The primary and original remain broken. Later catalog enrichment supplies only a backdrop.
            compose.runOnIdle { background.value = healthy.toURI().toString() }
            compose.waitUntil(6_000) {
                val image = compose.onNodeWithTag("poster_fixture").captureToImage().toPixelMap()
                image[image.width / 2, image.height / 2].green > .95f
            }
            assertTrue(compose.onAllNodesWithTag("catalog_poster_fallback", true).fetchSemanticsNodes().isEmpty())
        } finally {
            healthy.delete()
        }
    }

    @Test fun backdropUsesItsWidthAndRestoresTheTitleWhenTheLogoIsMissing() {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val file = File.createTempFile("grid-logo-", ".png", cache)
        val logo = mutableStateOf<String?>(null)
        val title = "Apocalypse Z: New Beginning"
        val item = MetaPreview(id = "test", type = ContentType.MOVIE, name = title, poster = null,
            posterShape = PosterShape.POSTER, background = null, logo = null, description = null,
            releaseInfo = null, imdbRating = null, genres = emptyList())
        try {
            file.outputStream().use {
                val bitmap = Bitmap.createBitmap(32, 12, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(android.graphics.Color.YELLOW)
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            compose.setContent { NuvioTheme {
                CompositionLocalProvider(LocalLandscapePosterMode provides true) {
                    GridContentCard(item.copy(logo = logo.value), {}, Modifier.testTag("grid_card"),
                        posterCardStyle = PosterCardStyle(height = 168.dp), showLabel = false)
                }
            } }
            val caption = compose.onNodeWithText(title, useUnmergedTree = true)
            caption.assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            caption.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            val card = compose.onNodeWithTag("grid_card").fetchSemanticsNode().boundsInRoot
            assertTrue("Caption spans the card apart from padding", layout.size.width > card.width * 0.80f)
            assertTrue("The first word fits on one line", layout.getLineEnd(0, visibleEnd = true) >= "Apocalypse".length)

            compose.runOnIdle { logo.value = file.toURI().toString() }
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText(title, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
            }
            compose.runOnIdle { logo.value = File(cache, file.name + ".missing").toURI().toString() }
            caption.assertIsDisplayed()
        } finally { file.delete() }
    }
}
