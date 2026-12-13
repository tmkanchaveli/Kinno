package com.nuvio.tv.ui.screens.home

import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.useKinnoPetrol
import com.nuvio.tv.ui.util.asStable
import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeCompactTitleFocusTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun heldRightUpdatesEachTitleAndItsOwnFactsOnTheFirstFrameWithoutChangingTheArtworkOwner() {
        fun png(width: Int, height: Int, color: Int): ByteArray {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            return try {
                bitmap.eraseColor(color)
                ByteArrayOutputStream().use { out ->
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
                    out.toByteArray()
                }
            } finally { bitmap.recycle() }
        }
        val first = png(1920, 1080, Color.RED)
        val other = png(1920, 1080, Color.BLUE)
        val thumbnail = png(24, 36, Color.GREEN)
        val requests = CopyOnWriteArrayList<String>()
        val origin = object : NanoHTTPD("127.0.0.1", 0) {
            override fun serve(session: IHTTPSession): Response {
                requests += session.uri
                val bytes = when (session.uri) {
                    "/first.png" -> first
                    "/second.png", "/third.png" -> other
                    "/card.png" -> thumbnail
                    else -> return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "")
                }
                return newFixedLengthResponse(Response.Status.OK, "image/png", bytes.inputStream(), bytes.size.toLong())
            }
        }
        origin.start()
        try {
            val base = "http://127.0.0.1:${origin.listeningPort}"
            val names = listOf("Cobalt Moon", "Paper Birds", "Glass Coast")
            val years = listOf("1991", "2002", null)
            val filenames = listOf("first", "second", "third")
            val films = names.mapIndexed { i, name ->
                MetaPreview(id = "title-$i", type = ContentType.MOVIE, name = name,
                    posterShape = PosterShape.POSTER, poster = "$base/card.png",
                    background = "$base/${filenames[i]}.png", logo = null, description = null,
                    releaseInfo = years[i], imdbRating = null, genres = emptyList())
            }
            val heading = "Coastal cinema"
            val remainingFilms = (4..12).map { position ->
                films[2].copy(id = "title-filler-$position", name = "Coastal film $position")
            }
            val shelves = listOf(
                CatalogRow("title-fixture", "Fixture", "", "opening", "Opening shelf", ContentType.MOVIE,
                    items = listOf(films[0].copy(id = "opening", name = "Opening film")), hasMore = false),
                CatalogRow("title-fixture", "Fixture", "", "coast", heading, ContentType.MOVIE,
                    items = films + remainingFilms, hasMore = false),
            )
            val rows = shelves.mapIndexed { index, row ->
                HeroCarouselRow("title-row-$index", row.catalogName, index,
                    row.items.map { film ->
                        // A catalogue background is also eligible for poster recovery and prefetch.
                        // Give the full-size URLs only to the hero so a request unambiguously
                        // measures its dwell, even while the rail is warming its thumbnails.
                        val item = buildCatalogItem(film.copy(background = null), row, false, 0)
                        val card = item.copy(heroPreview = item.heroPreview.copy(
                            backdrop = null, frozenBackdropUrl = film.background))
                        assertEquals(film.background, card.heroPreview.sharpArtworkSources().first())
                        assertEquals(listOf(film.poster), modernHomeCardArtwork(card,
                            useLandscapeOverlayTreatment = false, alwaysShowLandscapeClearlogo = false,
                            expandEnabled = false, isExpanded = false).urls)
                        card
                    }.asStable())
            }
            val presentation = ModernHomePresentationState(rows.asStable(), buildCarouselRowLookups(rows))
            val ui = HomeUiState(catalogRows = shelves, isLoading = false, layoutPreferencesReady = true,
                modernHeroFullScreenBackdropEnabled = false, modernHomePresentation = presentation)
            val focus = HomeScreenFocusState()
            val artwork = HomeDetailArtwork()
            val entry = FocusRequester()
            val enriching = mutableStateOf<String?>(null)
            val enriched = mutableStateOf<Map<String, MetaPreview>>(emptyMap())
            val failed = mutableStateOf<Set<String>>(emptySet())
            lateinit var input: InputModeManager
            var expectedGutter = 0f
            compose.setContent {
                input = LocalInputModeManager.current
                NuvioTheme {
                    expectedGutter = with(LocalDensity.current) { (if (useKinnoPetrol) 50.dp else 52.dp).toPx() }
                    CompositionLocalProvider(LocalContentFocusRequester provides entry, LocalHomeDetailArtwork provides artwork) {
                        ModernHomeContent(ui, modernPresentation = presentation, focusState = focus,
                            enrichingItemId = enriching, enrichedPreviews = enriched, failedEnrichmentIds = failed,
                            onNavigateToDetail = { _, _, _ -> }, onContinueWatchingClick = {},
                            onRequestTrailerPreview = { _, _, _, _ -> }, onLoadMoreCatalog = { _, _, _, _ -> },
                            onRemoveContinueWatching = { _, _, _, _ -> }, onSaveFocusState = { _, _, _, _, _, _, _, _ -> })
                    }
                }
            }
            fun card(name: String) = compose.onNode(hasContentDescription(name) and isFocusable())
            fun key(which: Int, action: Int, down: Long, repeats: Int = 0) = compose.runOnIdle {
                compose.activity.dispatchKeyEvent(KeyEvent(down, SystemClock.uptimeMillis(), action, which, repeats))
            }
            val alignmentErrors = mutableListOf<String>()
            fun caption(index: Int, settled: Boolean) {
                val shelf = compose.onNode(hasText(heading)).fetchSemanticsNode().boundsInRoot
                val frame = compose.onRoot().captureToImage().asAndroidBitmap()
                val phase = if (settled) "settled" else "first-frame"
                File(compose.activity.cacheDir, "kinno-immediate-title-$index-$phase.png").outputStream().use {
                    check(frame.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
                fun aboveShelf(text: String, substring: Boolean = false) =
                    compose.onAllNodes(hasText(text, substring = substring)).fetchSemanticsNodes()
                        .map { it.boundsInRoot }.filter { it.height > 0 && it.bottom <= shelf.top + 1f }
                val title = aboveShelf(names[index]).singleOrNull()
                assertNotNull("Missing compact title ${names[index]} above $heading after focus", title)
                for (old in names.filter { it != names[index] }) assertTrue("Old hero title still visible: $old", aboveShelf(old).isEmpty())
                for (year in years.filterNotNull()) {
                    assertEquals("Year $year must belong solely to the currently focused film", year == years[index],
                        aboveShelf(year, substring = true).isNotEmpty())
                }
                val facts = aboveShelf("Movie", substring = true).single()
                val focusedBounds = card(names[index]).fetchSemanticsNode().boundsInRoot
                val x = requireNotNull(title).left
                Log.i("KinnoTitleProbe", "focus=$index clock=${compose.mainClock.currentTime} titleX=$x factsX=${facts.left} shelfX=${shelf.left} cardX=${focusedBounds.left} expected=$expectedGutter")
                fun aligned(label: String, value: Float, tolerance: Float = 1.01f) {
                    if (kotlin.math.abs(expectedGutter - value) > tolerance)
                        alignmentErrors += "card $index $label x=$value expected $expectedGutter"
                }
                aligned("title", x)
                aligned("facts", facts.left)
                aligned("shelf", shelf.left)
                if (settled) aligned("settled focused card", focusedBounds.left, 2.01f)
                if (!settled) {
                    val pixel = frame.getPixel(frame.width * 4 / 5, frame.height / 5)
                    assertTrue("The old sharp red photograph stays on screen", Color.red(pixel) > 155 && Color.green(pixel) < 24 && Color.blue(pixel) < 24)
                    assertNotNull("Only A owns the currently drawn image", artwork.forDetail(films[0].id, "movie", ""))
                    assertNull(artwork.forDetail(films[index].id, "movie", ""))
                    assertTrue("No intermediate B/C backdrop fetches: $requests", requests.none { it == "/second.png" || it == "/third.png" })
                }
            }
            compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
            card("Opening film").performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
            val down = SystemClock.uptimeMillis()
            key(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.ACTION_DOWN, down)
            key(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.ACTION_UP, down)
            card(names[0]).assertIsFocused()
            compose.waitUntil(8_000) { artwork.forDetail(films[0].id, "movie", "") != null }
            compose.mainClock.advanceTimeBy(800)
            compose.waitForIdle()
            caption(0, true)
            assertTrue("Only A should load before the first Right: $requests",
                requests.none { it == "/second.png" || it == "/third.png" })
            compose.mainClock.autoAdvance = false
            val right = SystemClock.uptimeMillis()
            for (index in 1..2) {
                val start = compose.mainClock.currentTime
                key(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.ACTION_DOWN, right, repeats = index - 1)
                card(names[index]).assertIsFocused()
                assertEquals("Input delivery must not advance the test clock", start, compose.mainClock.currentTime)
                compose.mainClock.advanceTimeByFrame()
                caption(index, false)
                assertEquals("Caption was inspected on the first post-focus frame", 16, compose.mainClock.currentTime - start)
                if (index == 1) compose.mainClock.advanceTimeBy(64)
            }
            key(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.ACTION_UP, right)
            compose.mainClock.autoAdvance = true
            compose.waitUntil(8_000) { artwork.forDetail(films[2].id, "movie", "") != null }
            compose.mainClock.advanceTimeBy(550)
            caption(2, true)
            assertTrue("The settled final title loaded its own backdrop", "/third.png" in requests)
            assertFalse("The passed-over middle movie was never loaded", "/second.png" in requests)
            assertTrue(alignmentErrors.joinToString(), alignmentErrors.isEmpty())
        } finally {
            compose.mainClock.autoAdvance = true
            origin.stop()
        }
    }
}
