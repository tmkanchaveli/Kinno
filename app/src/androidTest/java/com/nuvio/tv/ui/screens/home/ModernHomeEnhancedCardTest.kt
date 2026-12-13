package com.nuvio.tv.ui.screens.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ImageLoader
import coil3.request.SuccessResult
import com.nuvio.tv.core.image.CustomPosterFallbackInterceptor
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.tvPointerActivation
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Actual shared cards and Coil decoding. The local art is a synthetic provider fixture, no network IO. */
@RunWith(AndroidJUnit4::class)
class ModernHomeEnhancedCardTest {
    @get:Rule val compose = createComposeRule()
    private val requesters = List(2) { FocusRequester() }
    private val clicks = mutableListOf<Int>()
    private lateinit var inputMode: InputModeManager

    @Test fun enhancedArtStaysUncoveredAndFocusKeepsArtworkAndMetadataBoundsStable() {
        showCards()
        val artwork = compose.onNodeWithContentDescription("Source title 0", useUnmergedTree = true)
        compose.waitUntil(10_000) {
            near(artwork.captureToImage().asAndroidBitmap().getPixel(20, 100), BAND)
        }
        val artBounds = artwork.getUnclippedBoundsInRoot()
        assertEquals(240f, (artBounds.right - artBounds.left).value, .1f)
        assertEquals(135f, (artBounds.bottom - artBounds.top).value, .1f)
        val title = compose.onNodeWithText("Source title 0", useUnmergedTree = true)
        val year = compose.onAllNodesWithText("2026", useUnmergedTree = true)[0]
        assertTrue("Title is below embedded provider artwork", title.getUnclippedBoundsInRoot().top >= artBounds.bottom)
        assertTrue("Year is below the title", year.getUnclippedBoundsInRoot().top >= title.getUnclippedBoundsInRoot().bottom)
        val outerBefore = compose.onNodeWithTag("card_0").getUnclippedBoundsInRoot()
        focus(0)
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.waitForIdle()
        compose.onNode(isFocused() and hasAnyAncestor(hasTestTag("card_1")), useUnmergedTree = true).assertIsFocused()
        repeat(6) {
            compose.onRoot().performKeyInput { pressKey(if (it % 2 == 0) Key.DirectionLeft else Key.DirectionRight) }
        }
        compose.waitForIdle()
        assertEquals(artBounds, artwork.getUnclippedBoundsInRoot())
        assertEquals(outerBefore, compose.onNodeWithTag("card_0").getUnclippedBoundsInRoot())
        val pixels = artwork.captureToImage().asAndroidBitmap()
        for (x in 18..220 step 10) {
            assertTrue("Provider lower artwork must not gain a gradient or duplicate title", near(pixels.getPixel(x, 100), BAND))
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        File(context.getExternalFilesDir(null), "modern-home-enhanced-card.png").outputStream().use {
            compose.onNodeWithTag("fixture").captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test fun firstPointerTapAndRemoteOkActivateOnceAndMenuDoesNotSuppressNextClick() {
        showCards()
        compose.onNodeWithTag("card_0").performTouchInput { click() }
        compose.runOnIdle { assertEquals(listOf(0), clicks) }
        focus(1)
        compose.onRoot().performKeyInput { pressKey(Key.Menu); pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(listOf(0, 1), clicks) }
    }

    @Test fun failedCustomImageReportsTheSuccessfulOriginalFileIdentity() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "original-art-fallback.png")
        val bitmap = Bitmap.createBitmap(48, 27, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(BAND)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        val fallback = file.toURI().toString()
        val missing = File(context.cacheDir, "missing-custom-${System.nanoTime()}.png").toURI().toString()
        val loader = ImageLoader.Builder(context).components { add(CustomPosterFallbackInterceptor()) }.build()
        try {
            val spec = ModernHomeCardImage(missing, 48, 27, listOf("$missing-second", fallback), 0)
            val result = loader.execute(spec.request(context)!!)
            assertTrue("The real fallback interceptor must return decoded original art", result is SuccessResult)
            assertEquals("The renderer can identify successful fallback without a new cache key",
                fallback, result.request.data.toString())
            assertEquals(48, (result as SuccessResult).image.width)
            assertEquals(27, result.image.height)
        } finally {
            loader.shutdown()
        }
    }

    private fun focus(index: Int) = compose.runOnIdle {
        assertTrue(inputMode.requestInputMode(InputMode.Keyboard))
        assertTrue(requesters[index].requestFocus())
    }

    @Test fun catalogTitlesStayVisibleBeforeFocusWhenPostersAreMissingOrFail() {
        showCards(missingArt = true)
        compose.waitUntil(6_000) {
            compose.onAllNodesWithTag("catalog_poster_fallback", useUnmergedTree = true)
                .fetchSemanticsNodes().size == 2
        }
        for (index in 0..1) {
            compose.onNode(hasTestTag("catalog_poster_fallback") and hasContentDescription("Source title $index"),
                useUnmergedTree = true).assertIsDisplayed()
        }
    }

    private fun showCards(missingArt: Boolean = false) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "enhanced-art-fixture.png")
        val bitmap = Bitmap.createBitmap(480, 270, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(android.graphics.Color.rgb(41, 72, 92))
        val paint = Paint().apply { color = BAND }
        canvas.drawRect(0f, 160f, 480f, 240f, paint)
        paint.color = android.graphics.Color.WHITE
        paint.textSize = 28f
        canvas.drawText("PROVIDER ART", 24f, 50f, paint)
        canvas.drawText("GENRE / YEAR / RATINGS", 24f, 145f, paint)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        val items = List(2) { index ->
            val url = when {
                !missingArt -> file.toURI().toString()
                index == 0 -> null
                else -> File(context.cacheDir, "absent-poster-${System.nanoTime()}.png").toURI().toString()
            }
            val meta = MetaPreview("tmdb:$index", ContentType.SERIES, name = "Source title $index",
                poster = url, posterShape = PosterShape.POSTER, background = null, logo = null,
                description = null, releaseInfo = "2026", imdbRating = null, genres = emptyList(),
                landscapePoster = url, rawPosterUrl = url)
            buildCatalogItem(meta, CatalogRow("fixture", "Fixture", "", "fixture", "Fixture", ContentType.SERIES, items = listOf(meta)),
                true, 0, showFullReleaseDate = false)
        }
        compose.setContent {
            inputMode = LocalInputModeManager.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                NuvioTheme {
                    Row(Modifier.requiredSize(560.dp, 230.dp).background(Color(0xFF0C1117))
                        .padding(24.dp).testTag("fixture"), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        items.forEachIndexed { index, item ->
                            val click = { clicks += index; Unit }
                            ModernCarouselCard(item, useLandscapeOverlayTreatment = true,
                                showLabels = true, cardCornerRadius = 12.dp, cardWidth = 240.dp, cardHeight = 135.dp,
                                focusedPosterBackdropExpandEnabled = false, isBackdropExpanded = false,
                                playTrailerInExpandedCard = false, focusedPosterBackdropTrailerMuted = true,
                                trailerPreviewUrl = null, trailerPreviewAudioUrl = null, isWatched = false,
                                focusRequester = requesters[index], onFocused = {}, onClick = click,
                                onLongPress = null, onBackdropInteraction = {}, onTrailerEnded = {},
                                modifier = Modifier.testTag("card_$index").tvPointerActivation(onClick = click))
                        }
                    }
                }
            }
        }
    }

    private fun near(actual: Int, expected: Int) =
        abs(android.graphics.Color.red(actual) - android.graphics.Color.red(expected)) <= 3 &&
            abs(android.graphics.Color.green(actual) - android.graphics.Color.green(expected)) <= 3 &&
            abs(android.graphics.Color.blue(actual) - android.graphics.Color.blue(expected)) <= 3

    private companion object { val BAND = android.graphics.Color.rgb(50, 111, 82) }
}
