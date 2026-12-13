package com.nuvio.tv.ui.screens.home

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.asStable
import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeArtworkOnsetTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun dpadDebouncesRequestsAndRevealsOnlyTheFinalSharpPicture() {
        fun png(color: Int, width: Int = 1920, height: Int = 1080): ByteArray {
            val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            return try {
                image.eraseColor(color)
                ByteArrayOutputStream().use {
                    check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
                    it.toByteArray()
                }
            } finally { image.recycle() }
        }
        val red = png(Color.RED)
        val blue = png(Color.BLUE)
        val thumbnail = png(Color.GREEN, 24, 36)
        val enrichedArt = png(Color.YELLOW)
        val allowBlue = CountDownLatch(1)
        val blueRequested = CountDownLatch(1)
        val origin = object : NanoHTTPD("127.0.0.1", 0) {
            override fun serve(session: IHTTPSession): Response {
                val data = when (session.uri) {
                    "/first.png" -> red
                    "/thumbnail.png" -> thumbnail
                    "/enriched.png" -> enrichedArt
                    "/second.png" -> {
                        blueRequested.countDown()
                        if (!allowBlue.await(45, TimeUnit.SECONDS)) {
                            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "")
                        }
                        blue
                    }
                    else -> return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "")
                }
                return newFixedLengthResponse(Response.Status.OK, "image/png", data.inputStream(), data.size.toLong())
            }
        }
        origin.start()
        try {
            val items = listOf("first", "second").map { name ->
                val url = "http://127.0.0.1:${origin.listeningPort}/$name.png"
                val poster = if (name == "second") url.replace("second.png", "thumbnail.png") else url
                MetaPreview(id = "onset:$name", type = ContentType.MOVIE, name = name,
                    posterShape = PosterShape.POSTER, poster = poster, background = url, logo = null,
                    description = null, releaseInfo = null, imdbRating = null, genres = emptyList())
            }
            val catalog = CatalogRow("onset", "Fixture", "", "films", "Featured", ContentType.MOVIE,
                items = items, hasMore = false)
            val row = HeroCarouselRow("onset:films", catalog.catalogName, 0,
                items.map { buildCatalogItem(it, catalog, false, 0) }.asStable())
            val presentation = ModernHomePresentationState(listOf(row).asStable(), buildCarouselRowLookups(listOf(row)))
            val ui = HomeUiState(catalogRows = listOf(catalog), isLoading = false, layoutPreferencesReady = true,
                modernHeroFullScreenBackdropEnabled = false, modernHomePresentation = presentation)
            val focus = HomeScreenFocusState()
            val entry = FocusRequester()
            val artwork = HomeDetailArtwork()
            val enriching = mutableStateOf<String?>(null)
            val enriched = mutableStateOf<Map<String, MetaPreview>>(emptyMap())
            val failed = mutableStateOf<Set<String>>(emptySet())
            lateinit var input: InputModeManager
            compose.setContent {
                input = LocalInputModeManager.current
                NuvioTheme {
                    CompositionLocalProvider(LocalContentFocusRequester provides entry, LocalHomeDetailArtwork provides artwork) {
                        ModernHomeContent(ui, modernPresentation = presentation, focusState = focus,
                            enrichingItemId = enriching, enrichedPreviews = enriched, failedEnrichmentIds = failed,
                            onNavigateToDetail = { _, _, _ -> }, onContinueWatchingClick = {},
                            onRequestTrailerPreview = { _, _, _, _ -> }, onLoadMoreCatalog = { _, _, _, _ -> },
                            onRemoveContinueWatching = { _, _, _, _ -> }, onSaveFocusState = { _, _, _, _, _, _, _, _ -> })
                    }
                }
            }
            fun card(index: Int) = compose.onNode(hasContentDescription(items[index].name) and isFocusable())
            // The outgoing color and its subtle dim are measured in the art-only area above the shelf.
            fun pixel(): Int = compose.onRoot().captureToImage().asAndroidBitmap().let { image ->
                image.getPixel(image.width * 4 / 5, image.height / 5)
            }
            fun waitForColor(channel: (Int) -> Int) {
                compose.waitUntil(8_000) { channel(pixel()) > 135 }
                compose.mainClock.advanceTimeBy(400)
                compose.waitForIdle()
            }
            fun press(keyCode: Int, expected: Int) {
                InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(keyCode)
                card(expected).assertIsFocused()
            }
            fun checkThumbnailAbsent(color: Int) {
                assertTrue("Tiny green shelf image appeared in hero: ${Color.red(color)}/${Color.green(color)}/${Color.blue(color)}",
                    Color.green(color) <= maxOf(Color.red(color), Color.blue(color)) + 8)
            }
            // Test-clock timestamps count rendered Compose frames from the injected key. The cold
            // server gate stays shut while these samples run, regardless of host or network speed.
            fun sample(count: Int): List<Int> = buildList {
                repeat(count) {
                    compose.mainClock.advanceTimeByFrame()
                    val current = pixel()
                    checkThumbnailAbsent(current)
                    add(current)
                }
            }
            compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
            card(0).performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
            waitForColor(Color::red)
            compose.waitUntil(8_000) {
                val shelf = card(1).captureToImage().asAndroidBitmap()
                Color.green(shelf.getPixel(shelf.width / 2, shelf.height / 2)) > 170
            }
            val initialRed = Color.red(pixel())
            compose.mainClock.autoAdvance = false
            press(KeyEvent.KEYCODE_DPAD_RIGHT, 1)
            assertTrue("Quick transit keeps A visible", sample(8).all { Color.red(it) >= initialRed - 4 })
            assertTrue("Passing B in 128ms does not load its backdrop", blueRequested.count == 1L)
            press(KeyEvent.KEYCODE_DPAD_LEFT, 0)
            assertTrue("Reversal suppresses the cancelled request", sample(15).all { Color.red(it) >= initialRed - 4 })
            assertTrue(blueRequested.count == 1L)
            press(KeyEvent.KEYCODE_DPAD_RIGHT, 1)
            val started = compose.mainClock.currentTime
            assertTrue("No image movement during debounce", sample(11).all { Color.red(it) >= initialRed - 4 })
            assertTrue("No fetch before the 180-ms dwell", blueRequested.count == 1L)
            while (blueRequested.count != 0L && compose.mainClock.currentTime - started < 288) sample(1)
            val fetchMs = compose.mainClock.currentTime - started
            assertTrue("Stable focus should start its request after one dwell: $fetchMs", blueRequested.count == 0L)
            // A full-screen PixelCopy can cost hundreds of real milliseconds on the emulator.
            // Probe around the transition boundary without consuming the real HTTP call timeout.
            val pendingStart = compose.mainClock.currentTime
            val waiting = listOf(16, 192, 224, 240, 256, 272, 288, 304, 352, 432).map { elapsed ->
                compose.mainClock.advanceTimeBy(pendingStart + elapsed - compose.mainClock.currentTime)
                elapsed to pixel().also(::checkThumbnailAbsent)
            }
            val dimAt = waiting.firstOrNull { (_, color) -> Color.red(color) < initialRed - 9 }?.first ?: -1
            Log.i("KinnoHomeOnset", "focusToHttpMs=$fetchMs httpToVisibleDimMs=$dimAt pendingRed=${waiting.map { it.first to Color.red(it.second) }}")
            assertTrue("Keep the old picture for 250ms after loading starts, then fade: $dimAt", dimAt in 224..304)
            val dark = waiting.last().second
            assertTrue("The delayed image fades to dark petrol, got ${Integer.toHexString(dark)}",
                Color.red(dark) < 24 && Color.green(dark) < 32 && Color.blue(dark) in 5..38)
            assertTrue("Details cannot borrow the green card while its own backdrop is loading",
                artwork.forDetail(items[1].id, "movie", "") == null)
            allowBlue.countDown()
            val frames = sample(46).map(Color::blue)
            Log.i("KinnoHomeOnset", "singleFinalFade blue=$frames")
            assertTrue("Blue must arrive in one continuous dissolve: $frames",
                frames.last() > 225 && frames.any { it in 35..210 } &&
                    frames.zipWithNext().all { (a, b) -> b >= a - 3 })
            val replacement = "http://127.0.0.1:${origin.listeningPort}/enriched.png"
            compose.runOnIdle { enriched.value = mapOf(items[1].id to items[1].copy(background = replacement)) }
            repeat(32) {
                compose.mainClock.advanceTimeByFrame()
                val current = pixel()
                assertTrue("Late metadata must not switch the settled photograph during this visit",
                    Color.blue(current) > 225 && Color.green(current) < 10)
            }
            assertTrue("Details receives the decoded blue movie rather than its small shelf poster",
                artwork.forDetail(items[1].id, "movie", "")?.bitmap?.let { it.width > 100 && it.height > 100 } == true)
            val initialBlue = Color.blue(pixel())
            press(KeyEvent.KEYCODE_DPAD_LEFT, 0)
            val warm = sample(38)
            val onset = (warm.indexOfFirst { Color.red(it) >= 8 && Color.blue(it) <= initialBlue - 4 } + 1) * 16
            Log.i("KinnoHomeOnset", "warmOnsetMs=$onset warmRed=${warm.map(Color::red)}")
            assertTrue("Resident art also observes the full 180ms debounce: $onset", onset in 180..272)
            assertTrue("The warm return completes", Color.red(warm.last()) > 225)
            compose.mainClock.autoAdvance = true
            waitForColor(Color::red)
            press(KeyEvent.KEYCODE_DPAD_RIGHT, 1)
            compose.waitUntil(8_000) {
                val color = pixel()
                Color.red(color) > 150 && Color.green(color) > 150 && Color.blue(color) < 15
            }
        } finally {
            compose.mainClock.autoAdvance = true
            allowBlue.countDown()
            origin.stop()
        }
    }
}
