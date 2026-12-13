package com.nuvio.tv.ui.screens.home

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.imageLoader
import coil3.request.ImageRequest
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FullBleedHomeArtworkTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun expandedTextReadableAndArtVisibleBehindShelves() = verifyGrade(LayoutDirection.Ltr, 86)

    @Test fun compactRtlTextReadableAndArtVisibleBehindShelves() = verifyGrade(LayoutDirection.Rtl, 51)

    private fun verifyGrade(direction: LayoutDirection, shelfDp: Int) {
        val bright = mutableStateOf(true)
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                Box(Modifier.requiredSize(320.dp, 180.dp).testTag("scene").drawBehind {
                    val paper = if (bright.value) Color.White else Color(0xFF11243B)
                    drawRect(paper)
                    drawRect(if (bright.value) Color(0xFFAAE8FF) else Color(0xFF401121),
                        Offset(size.width * 0.45f, size.height * 0.55f), Size(size.width * 0.17f, size.height * 0.45f))
                }) {
                    HomeShelfArtworkShade(Modifier.fillMaxSize())
                }
            }
        }
        val node = compose.onNodeWithTag("scene")
        val brightFrame = node.captureToImage()
        val pixels = brightFrame.toPixelMap()
        fun x(fraction: Float) = ((if (direction == LayoutDirection.Ltr) fraction else 1 - fraction) * pixels.width).toInt()
        val textY = (pixels.height * shelfDp / 180f * 0.83f).toInt()
        val farSide = pixels[x(0.9f), pixels.height / 3]
        assertTrue("The open side of the hero preserves its artwork", farSide.luminance() > 0.97f)
        for (fraction in listOf(0.08f, 0.30f, 0.415f)) {
            val behindText = pixels[x(fraction), textY].luminance()
            assertTrue("Secondary text contrast at $fraction",
                (PetrolHomeMetadataInk.luminance() + 0.05f) / (behindText + 0.05f) >= 4.5f)
        }
        compose.runOnIdle { bright.value = false }
        val darkFrame = node.captureToImage()
        val dark = darkFrame.toPixelMap()
        val leading = x(.06f)
        val upper = (pixels.height * .2f).toInt()
        assertTrue("The image extends underneath the title shade at the leading edge",
            pixels[leading, upper].green - dark[leading, upper].green > .06f)
        for (fraction in listOf(0.57f, 0.73f, 0.88f)) {
            val y = (pixels.height * 0.81f).toInt()
            assertTrue("Underlying picture is visible below shelves at $fraction",
                pixels[x(fraction), y].green - dark[x(fraction), y].green > 0.12f)
        }
        val directory = File(context.cacheDir, "home-fullbleed-proof").apply { mkdirs() }
        listOf("bright" to brightFrame, "dark" to darkFrame).forEach { (name, frame) ->
            File(directory, "$direction-$name.png").outputStream().use {
                assertTrue(frame.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }
    }

    @Test fun stillCoversAllCornersWhenFullScreenTrailersAreOff() {
        val file = File.createTempFile("full-bleed", ".png", context.cacheDir)
        try {
            val plate = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
            plate.eraseColor(android.graphics.Color.RED)
            file.outputStream().use { plate.compress(Bitmap.CompressFormat.PNG, 100, it) }
            plate.recycle()
            val uri = android.net.Uri.fromFile(file).toString()
            val scene = ModernHeroSceneState(uri, null, false, false, false, null, null, null, true, false)
            val shown = AtomicBoolean()
            compose.setContent {
                Box(Modifier.requiredSize(320.dp, 180.dp).background(Color.Black).testTag("whole_hero")) {
                    ModernHeroScene(state = { scene }, isFullScreen = { false }, bgColor = Color.Black,
                        modifier = Modifier.requiredSize(140.dp, 75.dp), shelfArtworkModifier = Modifier.fillMaxSize(),
                        requestWidthPx = 320, requestHeightPx = 180, rowsTop = { 90.dp },
                        onTrailerEnded = {}, onFirstFrameRendered = {}, onTrailerDisposed = {},
                        onArtworkShown = { shown.set(it?.data == uri) })
                }
            }
            compose.waitUntil(5_000) { shown.get() }
            val pixels = compose.onNodeWithTag("whole_hero").captureToImage().toPixelMap()
            for (x in listOf(2, pixels.width - 3)) for (y in listOf(2, pixels.height - 3)) {
                val color = pixels[x, y]
                // Blue-green scrims desaturate the lower leading corner. Compare the red channel
                // against the scrims' maximum red channel (16/255), including raster rounding.
                assertTrue("Expected red image at ($x, $y), got $color", color.red > .068f)
            }
        } finally {
            file.delete()
        }
    }

    @Test fun cardChangeDissolvesBetweenOpaqueStillsAndEndsOnLatestSelection() {
        fun still(id: String, color: Color) = HomeArtworkFrame(id, ColorPainter(color))
        val frame = mutableStateOf(still("first", Color.Red))
        compose.setContent {
            Box(Modifier.requiredSize(160.dp, 90.dp).background(Color.Black).testTag("dissolve")) {
                HomeStillTransition(frame.value, Modifier.fillMaxSize())
            }
        }
        val node = compose.onNodeWithTag("dissolve")
        fun center() = node.captureToImage().toPixelMap().let { it[it.width / 2, it.height / 2] }
        assertTrue(center().red > .99f)
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { frame.value = still("second", Color.Blue) }
            compose.mainClock.advanceTimeBy(80)
            val mid = center()
            assertTrue("Old and new art both contribute to the dissolve: $mid", mid.red > .03f && mid.blue > .03f)
            assertTrue("The background never flashes through: $mid", mid.red + mid.blue > .94f)
            compose.runOnIdle { frame.value = still("first", Color.Red) }
            compose.mainClock.advanceTimeBy(64)
            val reversed = center()
            android.util.Log.i("KinnoArtProbe", "stage=midDissolveReversal beforeBlue=${mid.blue} after64msBlue=${reversed.blue}")
            assertTrue("Reversing the decoded-image transition reduces blue: $mid -> $reversed", reversed.blue < mid.blue)
            compose.runOnIdle { frame.value = still("third", Color.Green) }
            var sawGreenBlend = false
            repeat(17) {
                compose.mainClock.advanceTimeByFrame()
                val current = center()
                assertTrue("Three different artworks must never appear in one frame: $current",
                    listOf(current.red, current.green, current.blue).count { it > .035f } <= 2)
                if (current.green in .05f.. .95f) sawGreenBlend = true
            }
            assertTrue("The third decoded image replaces a retired layer and dissolves in", sawGreenBlend)
            compose.mainClock.advanceTimeBy(512)
            assertTrue("A new selection during the dissolve wins", center().green > .99f)
        } finally { compose.mainClock.autoAdvance = true }
    }

    @Test fun incomingPictureFadesInAndItsOffCenterLandmarkScalesBackToRest() {
        val stripes = Bitmap.createBitmap(240, 120, Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.BLACK)
            android.graphics.Canvas(this).drawRect(180f, 0f, 186f, 120f, android.graphics.Paint().apply {
                color = android.graphics.Color.WHITE
            })
        }
        val first = HomeArtworkFrame("old", ColorPainter(Color.Black))
        val next = HomeArtworkFrame("new", BitmapPainter(stripes.asImageBitmap()))
        val selected = mutableStateOf(first)
        compose.setContent {
            Box(Modifier.requiredSize(480.dp, 240.dp).background(Color.Black).testTag("art-scale")) {
                HomeStillTransition(selected.value, Modifier.fillMaxSize())
            }
        }
        fun landmark(): Pair<Float, Int> {
            val image = compose.onNodeWithTag("art-scale").captureToImage().asAndroidBitmap()
            val row = IntArray(image.width)
            image.getPixels(row, 0, row.size, 0, image.height / 2, row.size, 1)
            val red = row.map(android.graphics.Color::red)
            val peak = red.max()
            check(peak > 4) { "Expected a visible stripe" }
            val positions = red.indices.filter { red[it] >= peak / 2 }
            return (positions.average() / image.width).toFloat() to peak
        }
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { selected.value = next }
            compose.mainClock.advanceTimeBy(48)
            val early = landmark()
            compose.mainClock.advanceTimeBy(96)
            val middle = landmark()
            compose.mainClock.advanceTimeBy(288)
            val settled = landmark()
            android.util.Log.i("KinnoArtProbe", "landmark x/alpha early=$early middle=$middle settled=$settled")
            assertTrue("A visible intermediate opacity precedes the opaque final image",
                early.second in 5..219 && middle.second > early.second && settled.second >= 251)
            assertTrue("The right-hand stripe moves inward as the image scales from 1.03 to 1",
                early.first > settled.first + .002f && middle.first <= early.first && middle.first >= settled.first - .001f)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun unavailableHigherRenditionUsesTheProviderOnceAndPublishesItsOriginalIdentity() {
        class Missing
        val attempts = java.util.concurrent.atomic.AtomicInteger()
        val higher = ImageRequest.Builder(context).data(Missing()).size(32, 18)
            .fetcherFactory(Fetcher.Factory<Missing> { _, _, _ -> Fetcher {
                attempts.incrementAndGet()
                throw java.io.IOException("Rendition unavailable")
            } }, Missing::class).build()
        val plate = Bitmap.createBitmap(32, 18, Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.GREEN)
            val paint = android.graphics.Paint().apply { color = android.graphics.Color.BLUE }
            android.graphics.Canvas(this).drawRect(16f, 0f, 32f, 18f, paint)
        }
        val fallback = ImageRequest.Builder(context).data(plate).size(32, 18).build()
        val shown = mutableStateOf<ImageRequest?>(null)
        compose.setContent {
            Box(Modifier.requiredSize(128.dp, 72.dp).testTag("fallback")) {
                SettledHomeArtwork(higher, Modifier.fillMaxSize(), fallback) { shown.value = it }
            }
        }
        compose.waitUntil(5_000) { shown.value === fallback }
        val picture = compose.onNodeWithTag("fallback").captureToImage().toPixelMap()
        // Left-anchored 110% framing moves the centre of this plate to 55% of the screen.
        assertTrue(picture[(picture.width * .51f).toInt(), picture.height / 2].green > .95f)
        assertTrue(picture[(picture.width * .59f).toInt(), picture.height / 2].blue > .95f)
        assertEquals(1, attempts.get())
    }

    @Test fun brokenBackdropUsesTheSameTitlesPosterAndRechecksTheBackdropOnReturn() {
        val prefix = "kinno://fallback-poster/${System.nanoTime()}"
        val backdropStarts = java.util.concurrent.atomic.AtomicInteger()
        fun request(id: String, color: Int, fetch: () -> Unit = {}) =
            ImageRequest.Builder(context).data("$prefix/$id").memoryCacheKey("$prefix/$id").size(32, 18)
                .fetcherFactory(Fetcher.Factory<coil3.Uri> { _, _, _ -> Fetcher {
                    fetch()
                    val plate = Bitmap.createBitmap(32, 18, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
                    ImageFetchResult(plate.asImage(), false, DataSource.MEMORY)
                } }, coil3.Uri::class).build()
        val backdrop = request("backdrop", android.graphics.Color.BLUE) {
            if (backdropStarts.incrementAndGet() == 1) throw java.io.IOException("Missing backdrop")
        }
        val poster = request("poster", android.graphics.Color.GREEN)
        val other = request("other", android.graphics.Color.RED)
        val selected = mutableStateOf(other)
        val shown = mutableStateOf<ImageRequest?>(null)
        compose.setContent {
            Box(Modifier.requiredSize(128.dp, 72.dp).testTag("fallback-poster")) {
                SettledHomeArtwork(selected.value, Modifier.fillMaxSize(),
                    alternateModel = poster.takeIf { selected.value === backdrop }) { shown.value = it }
            }
        }
        val node = compose.onNodeWithTag("fallback-poster")
        fun pick(target: ImageRequest, source: ImageRequest) {
            compose.runOnIdle { selected.value = target }
            compose.waitUntil(5_000) { shown.value === target && HeroBackdropState.currentHeroBackdropUrl == source.data }
            compose.mainClock.advanceTimeBy(400)
        }
        fun center() = node.captureToImage().toPixelMap().let { it[it.width / 2, it.height / 2] }
        try {
            pick(other, other)
            pick(backdrop, poster)
            assertTrue("Poster pixels replace the failed backdrop", center().green > .95f)
            pick(other, other)
            pick(backdrop, backdrop)
            assertTrue("The recovered backdrop replaces its poster", center().blue > .95f)
            assertEquals(2, backdropStarts.get())
        } finally {
            context.imageLoader.memoryCache?.let { cache -> cache.keys.filter { it.key.startsWith(prefix) }.forEach(cache::remove) }
        }
    }

    @Test fun pendingPreferredRenditionKeepsOldPictureAndBypassesReadyFallback() {
        fun bitmap(color: Int) = Bitmap.createBitmap(32, 18, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        fun request(plate: Bitmap) = ImageRequest.Builder(context).data(plate).size(32, 18).build()
        val blue = bitmap(android.graphics.Color.BLUE)
        val provider = request(bitmap(android.graphics.Color.GREEN))
        val old = request(bitmap(android.graphics.Color.RED))
        val fetching = AtomicBoolean()
        class High
        val release = CompletableDeferred<Unit>()
        val higher = ImageRequest.Builder(context).data(High()).size(32, 18)
            .fetcherFactory(Fetcher.Factory<High> { _, _, _ -> Fetcher {
                fetching.set(true)
                release.await()
                ImageFetchResult(blue.asImage(), false, DataSource.MEMORY)
            } }, High::class).build()
        val shown = mutableStateOf<ImageRequest?>(null)
        val selected = mutableStateOf(old)
        compose.setContent {
            Box(Modifier.requiredSize(128.dp, 72.dp).testTag("progressive_art")) {
                SettledHomeArtwork(selected.value, Modifier.fillMaxSize(), provider.takeIf { selected.value === higher }) { shown.value = it }
            }
        }
        val node = compose.onNodeWithTag("progressive_art")
        fun pixel() = node.captureToImage().toPixelMap().let { it[it.width / 2, it.height / 2] }
        try {
            compose.waitUntil(5_000) { pixel().red > .95f }
            compose.mainClock.autoAdvance = false
            compose.runOnIdle { selected.value = higher }
            compose.mainClock.advanceTimeBy(224)
            compose.waitUntil(5_000) { fetching.get() }
            compose.mainClock.advanceTimeBy(144)
            val waiting = pixel()
            assertTrue("Only the old shot remains while preferred pixels are pending: $waiting", waiting.red > .80f && waiting.green < .02f)
            compose.runOnIdle { assertSame(old, shown.value) }
            compose.mainClock.autoAdvance = true
            release.complete(Unit)
            compose.waitUntil(5_000) { pixel().blue > .95f }
            compose.runOnIdle { assertSame(provider, shown.value) }
        } finally { compose.mainClock.autoAdvance = true; release.complete(Unit) }
    }

    @Test fun pendingRequestKeepsFirstImageAndSettledNullClearsIt() {
        fun bitmap(color: Int) = Bitmap.createBitmap(32, 18, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        val red = bitmap(android.graphics.Color.RED)
        val blue = bitmap(android.graphics.Color.BLUE)
        val started = AtomicBoolean()
        val release = CompletableDeferred<Unit>()
        class Pending
        val second = ImageRequest.Builder(context).data(Pending()).size(32, 18)
            .fetcherFactory(Fetcher.Factory<Pending> { _, _, _ -> Fetcher {
                started.set(true)
                release.await()
                ImageFetchResult(blue.asImage(), false, DataSource.MEMORY)
            } }, Pending::class)
            .build()
        val request = mutableStateOf<ImageRequest?>(ImageRequest.Builder(context).data(red).size(32, 18).build())
        val shown = mutableStateOf<ImageRequest?>(null)
        compose.setContent {
            Box(Modifier.requiredSize(128.dp, 72.dp).background(Color.Black).testTag("picture")) {
                SettledHomeArtwork(request.value, Modifier.fillMaxSize()) { shown.value = it }
            }
        }
        val node = compose.onNodeWithTag("picture")
        fun pixel() = node.captureToImage().toPixelMap().let { it[it.width / 2, it.height / 2] }
        try {
            compose.waitUntil(5_000) { pixel().red > 0.94f }
            compose.mainClock.autoAdvance = false
            compose.runOnIdle { request.value = second }
            compose.mainClock.advanceTimeBy(224)
            compose.waitUntil(5_000) { started.get() }
            val outgoing = pixel()
            assertTrue("The 250ms grace period keeps the original frame: $outgoing",
                outgoing.red > .98f && outgoing.green < .02f && outgoing.blue < .02f)
            compose.runOnIdle { assertSame(red, shown.value?.data) }
            compose.mainClock.autoAdvance = true
            release.complete(Unit)
            compose.waitUntil(5_000) { pixel().blue > 0.94f }
            compose.runOnIdle { assertSame(second, shown.value) }
            compose.runOnIdle { request.value = null }
            compose.waitUntil(5_000) { pixel().luminance() < 0.01f }
            compose.runOnIdle { assertNull(shown.value) }
        } finally { compose.mainClock.autoAdvance = true; release.complete(Unit) }
    }

    @Test fun heldFocusKeepsPriorMovieAndSettlingPublishesOnlyFinalArtForDetails() {
        fun bitmap(color: Int) = Bitmap.createBitmap(32, 18, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        val starts = java.util.concurrent.atomic.AtomicInteger()
        val blue = bitmap(android.graphics.Color.BLUE)
        val first = ImageRequest.Builder(context).data(bitmap(android.graphics.Color.RED)).size(32, 18).build()
        class Cold
        val cold = ImageRequest.Builder(context).data(Cold()).size(32, 18)
            .fetcherFactory(Fetcher.Factory<Cold> { _, _, _ -> Fetcher {
                starts.incrementAndGet()
                ImageFetchResult(blue.asImage(), false, DataSource.MEMORY)
            } }, Cold::class).build()
        val request = mutableStateOf(first)
        val allowFetch = mutableStateOf(true)
        val shown = mutableStateOf<ImageRequest?>(null)
        val handoff = HomeDetailArtwork()
        val owner = ModernPayload.Catalog("card", "next", "movie", "addon", "Next", null, "movie")
        compose.setContent {
            Box(Modifier.requiredSize(128.dp, 72.dp).background(Color.Black).testTag("focus-preview")) {
                SettledHomeArtwork(request.value, Modifier.fillMaxSize(), allowFetch = allowFetch.value, onPresented = { model, still ->
                        handoff.shown(owner.takeIf { model === cold }, still)
                    }) { shown.value = it }
            }
        }
        val node = compose.onNodeWithTag("focus-preview")
        fun pixel() = node.captureToImage().toPixelMap().let { it[it.width / 2, it.height / 2] }
        compose.waitUntil(5_000) { pixel().red > .99f }
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { request.value = cold; allowFetch.value = false }
            compose.mainClock.advanceTimeBy(32)
            val response = pixel()
            assertTrue("Rapid focus keeps the previous picture unchanged: $response", response.red > .98f)
            assertSame("The outgoing picture keeps its owner", first, shown.value)
            compose.mainClock.advanceTimeBy(480)
            val held = pixel()
            assertTrue("A disabled fetch leaves the last displayed movie in place: $held", held.red > .98f && held.blue < .02f)
            assertSame(first, shown.value)
            assertNull(handoff.forDetail("next", "movie", "addon"))
            assertEquals("Held navigation starts no hero I/O", 0, starts.get())
            compose.runOnIdle { allowFetch.value = true }
        } finally { compose.mainClock.autoAdvance = true }
        compose.waitUntil(5_000) { pixel().blue > .99f }
        assertSame(cold, shown.value)
        assertSame(blue, handoff.forDetail("next", "movie", "addon")?.bitmap)
        assertEquals(1, starts.get())
    }

    @Test fun settledVisitsReleaseTheOldSlotAndReloadOnReturn() {
        val starts = java.util.concurrent.atomic.AtomicInteger()
        val cache = requireNotNull(context.imageLoader.memoryCache)
        val prefix = "kinno://resident-art/${System.nanoTime()}"
        fun request(name: String, color: Int): ImageRequest {
            val url = "$prefix/$name"
            return ImageRequest.Builder(context).data(url).memoryCacheKey(url).size(32, 18)
                .memoryCachePolicy(coil3.request.CachePolicy.DISABLED)
                .listener(onStart = { starts.incrementAndGet() })
                .fetcherFactory(Fetcher.Factory<coil3.Uri> { _, _, _ -> Fetcher {
                    val bitmap = Bitmap.createBitmap(32, 18, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
                    ImageFetchResult(bitmap.asImage(), false, DataSource.MEMORY)
                } }, coil3.Uri::class)
                .build()
        }
        val red = request("red", android.graphics.Color.RED)
        val blue = request("blue", android.graphics.Color.BLUE)
        val selected = mutableStateOf(red)
        val shown = mutableStateOf<ImageRequest?>(null)
        compose.setContent {
            Box(Modifier.requiredSize(128.dp, 72.dp).testTag("resident_art")) {
                SettledHomeArtwork(selected.value, Modifier.fillMaxSize()) { shown.value = it }
            }
        }
        fun select(model: ImageRequest) {
            compose.runOnIdle { selected.value = model }
            compose.waitUntil(5_000) { shown.value === model }
            compose.mainClock.advanceTimeBy(400)
        }
        try {
            select(red)
            select(blue)
            assertEquals(2, starts.get())
            select(red.newBuilder().size(32, 18).build())
            assertEquals("A completed fade releases the outgoing red slot", 3, starts.get())
            val image = compose.onNodeWithTag("resident_art").captureToImage().toPixelMap()
            assertTrue(image[image.width / 2, image.height / 2].red > .95f)
            select(blue)
            assertEquals(4, starts.get())
            assertTrue("No decoded backdrop is retained in Coil", cache.keys.none { it.key.startsWith(prefix) })
            select(red)
            assertEquals(5, starts.get())
        } finally {
            cache.keys.filter { it.key.startsWith(prefix) }.forEach { cache.remove(it) }
        }
    }

    @Test fun fleetingFocusNeverFetchesAndLateCompletionCannotReplaceTheSelectedMovie() {
        class Still(val color: Int) {
            val started = AtomicBoolean()
            val released = CompletableDeferred<Unit>()
            val finished = AtomicBoolean()
        }
        fun request(still: Still) = ImageRequest.Builder(context).data(still).size(32, 18)
            .fetcherFactory(Fetcher.Factory<Still> { data, _, _ -> Fetcher {
                data.started.set(true)
                // A source can finish after navigation has already cancelled its request.
                withContext(NonCancellable) { data.released.await() }
                val bitmap = Bitmap.createBitmap(32, 18, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(data.color)
                data.finished.set(true)
                ImageFetchResult(bitmap.asImage(), false, DataSource.MEMORY)
            } }, Still::class)
            .build()
        val first = Still(android.graphics.Color.RED)
        val fleeting = Still(android.graphics.Color.GREEN)
        val settled = Still(android.graphics.Color.BLUE)
        val late = Still(android.graphics.Color.YELLOW)
        val firstRequest = request(first)
        val fleetingRequest = request(fleeting)
        val settledRequest = request(settled)
        val lateRequest = request(late)
        val focused = mutableStateOf(firstRequest)
        compose.setContent {
            Box(Modifier.requiredSize(128.dp, 72.dp).background(Color.Black).testTag("focus_art")) {
                SettledHomeArtwork(focused.value, Modifier.fillMaxSize())
            }
        }
        val picture = compose.onNodeWithTag("focus_art")
        fun pixel() = picture.captureToImage().toPixelMap().let { it[it.width / 2, it.height / 2] }
        try {
            first.released.complete(Unit)
            compose.waitUntil(5_000) { pixel().red > 0.94f }
            compose.mainClock.autoAdvance = false
            compose.runOnIdle { focused.value = fleetingRequest }
            compose.mainClock.advanceTimeBy(64)
            assertFalse("No request on an intermediate 64-ms stop", fleeting.started.get())
            compose.runOnIdle { focused.value = settledRequest }
            compose.mainClock.advanceTimeBy(160)
            assertFalse("Each card gets its own 180-ms dwell", settled.started.get())
            compose.mainClock.advanceTimeBy(64)
            compose.waitUntil(5_000) { settled.started.get() }
            val outgoing = pixel()
            assertTrue("Only the outgoing image is visible while the new request is pending: $outgoing",
                outgoing.red > .98f && outgoing.green < .02f && outgoing.blue < .02f)
            settled.released.complete(Unit)
            compose.mainClock.autoAdvance = true
            compose.waitUntil(5_000) { pixel().blue > 0.94f }
            compose.runOnIdle { focused.value = lateRequest }
            compose.waitUntil(5_000) { late.started.get() }
            compose.runOnIdle { focused.value = settledRequest }
            compose.waitForIdle()
            late.released.complete(Unit)
            compose.waitUntil(5_000) { late.finished.get() }
            compose.waitForIdle()
            assertTrue("A stale completion cannot replace the current blue picture", pixel().blue > 0.94f)
        } finally {
            compose.mainClock.autoAdvance = true
            for (image in listOf(first, fleeting, settled, late)) image.released.complete(Unit)
        }
    }
}
