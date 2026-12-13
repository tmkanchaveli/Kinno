package com.nuvio.tv.ui.screens.home

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.imageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Precision
import com.nuvio.tv.ui.screens.detail.DetailBackdropImage
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeArtworkFallbackRevisitTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun horizontalReturnLoadsTheFinalProviderAfterReleasingTheOldSlot() {
        ArtworkOrigin().use { origin ->
            val starts = CopyOnWriteArrayList<String>()
            fun request(path: String) = ImageRequest.Builder(context).data(origin.url(path)).size(32, 18)
                .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED)
                .listener(onStart = { starts.add(path) }).build()
            val preferred = request("preferred")
            val provider = request("provider")
            val other = request("b")
            val focused = mutableStateOf<Int?>(null)
            val focusAt = AtomicLong()
            val initial = FocusRequester()
            val shown = mutableStateOf<ImageRequest?>(null)
            compose.setContent {
                Box(Modifier.requiredSize(128.dp, 72.dp).testTag("picture")) {
                    SettledHomeArtwork(when (focused.value) { 0 -> preferred; 1 -> other; else -> null },
                        Modifier.fillMaxSize(), provider.takeIf { focused.value == 0 }) { shown.value = it }
                    Row {
                        repeat(2) { index ->
                            Box(Modifier.requiredSize(24.dp).then(if (index == 0) Modifier.focusRequester(initial) else Modifier)
                                .onFocusChanged {
                                    if (it.isFocused) {
                                        focusAt.set(SystemClock.elapsedRealtimeNanos())
                                        focused.value = index
                                    }
                                }.focusable())
                        }
                    }
                    LaunchedEffect(Unit) { initial.requestFocus() }
                }
            }
            fun confirm(stage: String, expected: ImageRequest) {
                compose.waitUntil(5_000) { shown.value === expected }
                compose.mainClock.advanceTimeBy(400)
                val pixels = compose.onNodeWithTag("picture").captureToImage().toPixelMap()
                val center = pixels[pixels.width / 2, pixels.height / 2]
                assertTrue("Matching pixels at $stage", if (expected === provider) center.green > .95f else center.blue > .95f)
                val elapsed = (SystemClock.elapsedRealtimeNanos() - focusAt.get()) / 1_000_000
                Log.i("KinnoArtProbe", "stage=$stage focusToPixelCheckMs=$elapsed starts=$starts http=${origin.hits}")
            }
            try {
                confirm("A-cold", provider)
                compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
                confirm("B-cold", other)
                val coldStarts = starts.toList()
                val coldHttp = origin.hits.toList()
                assertEquals(listOf("preferred", "provider", "b"), coldStarts)
                assertEquals(coldStarts, coldHttp)
                compose.onRoot().performKeyInput { pressKey(Key.DirectionLeft) }
                confirm("A-warm", provider)
                assertEquals(listOf("preferred", "provider"), starts.drop(coldStarts.size))
                assertEquals("After the outgoing slot was discarded, reload the uncached provider",
                    listOf("preferred", "provider"), origin.hits.drop(coldHttp.size))
            } finally {
                val cache = context.imageLoader.memoryCache
                cache?.keys?.filter { it.key.startsWith(origin.baseUrl) }?.forEach(cache::remove)
            }
        }
    }

    @Test fun changedProvidersAndLaterRecoveredPreferredRenditionReachDetailsAtFullSize() {
        ArtworkOrigin().use { origin ->
            val starts = CopyOnWriteArrayList<String>()
            fun request(path: String, width: Int = 32) = ImageRequest.Builder(context).data(origin.url(path))
                .size(width, width * 9 / 16).diskCachePolicy(CachePolicy.DISABLED)
                .listener(onStart = { starts.add(path) }).build()
            val preferred = request("preferred")
            val provider = request("provider")
            val changed = request("changed")
            val wide = changed.newBuilder().size(64, 36).build()
            val other = request("b")
            val selection = mutableStateOf<Pair<ImageRequest, ImageRequest?>>(preferred to provider)
            val visible = mutableStateOf<ImageRequest?>(null)
            val opening = mutableStateOf<HomeDetailStill?>(null)
            val details = mutableStateOf(false)
            val detailBitmap = mutableStateOf<Bitmap?>(null)
            compose.setContent {
                Box(Modifier.requiredSize(128.dp, 72.dp).testTag("guard")) {
                    if (details.value) {
                        DetailBackdropImage(opening.value, other, Modifier.fillMaxSize(), 1f) { detailBitmap.value = it }
                    } else {
                        val (high, fallback) = selection.value
                        SettledHomeArtwork(high, Modifier.fillMaxSize(), fallback,
                            onPresented = { _, still -> opening.value = still }, onShown = { visible.value = it })
                    }
                }
            }
            fun select(high: ImageRequest, fallback: ImageRequest? = null) {
                compose.runOnIdle { selection.value = high to fallback }
                compose.waitUntil(5_000) { visible.value === (fallback ?: high) }
                compose.mainClock.advanceTimeBy(400)
            }
            fun pixel() = compose.onNodeWithTag("guard").captureToImage().toPixelMap().let { it[it.width / 2, it.height / 2] }
            val cache = requireNotNull(context.imageLoader.memoryCache)
            try {
                select(preferred, provider)
                assertTrue(pixel().green > .95f)
                // Same preferred source, changed provider in-place.
                select(preferred, changed)
                assertTrue(pixel().red > .95f)
                assertEquals(listOf("preferred", "provider", "preferred", "changed"), starts.toList())
                select(preferred, wide)
                assertEquals(listOf("preferred", "changed"), starts.takeLast(2))
                assertEquals(6, starts.size)
                select(other)
                val beforeEviction = starts.size
                select(preferred, wide)
                assertEquals(listOf("preferred", "changed"), starts.drop(beforeEviction))
                assertTrue(pixel().red > .95f)
                select(other)
                origin.preferredAvailable = true
                val beforeWarm = starts.size
                select(preferred, wide)
                assertEquals(listOf("preferred"), starts.drop(beforeWarm))
                assertTrue(pixel().blue > .95f)
                select(other)
                select(preferred, wide)
                val sharp = requireNotNull(opening.value)
                val beforeDetails = starts.size
                compose.runOnIdle { details.value = true }
                compose.waitUntil(5_000) { detailBitmap.value != null }
                assertSame(sharp.bitmap, detailBitmap.value)
                assertTrue(pixel().blue > .95f)
                assertEquals(beforeDetails, starts.size)
            } finally {
                cache.keys.filter { it.key.startsWith(origin.baseUrl) }.forEach(cache::remove)
            }
        }
    }

    @Test fun openingDetailsWhileTheProviderIsPendingUsesFullMetadataInsteadOfTheCachedThumbnail() {
        class Unavailable
        val highStarts = AtomicInteger()
        val providerStarts = AtomicInteger()
        val metadataStarts = AtomicInteger()
        val release = CompletableDeferred<Unit>()
        val url = "kinno://detail-fallback/${System.nanoTime()}"
        fun bitmap(width: Int, height: Int, color: Int) =
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        val thumbnail = bitmap(8, 4, android.graphics.Color.RED)
        val homePixels = bitmap(320, 180, android.graphics.Color.GREEN)
        val detailPixels = bitmap(320, 180, android.graphics.Color.BLUE)
        val small = ImageRequest.Builder(context).data(url).memoryCacheKey(url).size(8, 4)
            .precision(Precision.EXACT).fetcherFactory(Fetcher.Factory<coil3.Uri> { _, _, _ -> Fetcher {
                ImageFetchResult(thumbnail.asImage(), true, DataSource.MEMORY)
            } }, coil3.Uri::class).build()
        val cacheKey = requireNotNull((runBlocking { context.imageLoader.execute(small) } as SuccessResult).memoryCacheKey)
        assertEquals("The provider already has a shelf-size decode", 8,
            requireNotNull(context.imageLoader.memoryCache?.get(cacheKey)).image.width)
        val metadata = ImageRequest.Builder(context).data(detailPixels).size(320, 180)
            .listener(onStart = { metadataStarts.incrementAndGet() }).build()
        val preferred = ImageRequest.Builder(context).data(Unavailable()).size(320, 180)
            .fetcherFactory(Fetcher.Factory<Unavailable> { _, _, _ -> Fetcher {
                highStarts.incrementAndGet()
                throw java.io.IOException("Unavailable test rendition")
            } }, Unavailable::class).build()
        val provider = ImageRequest.Builder(context).data(url).memoryCacheKey(url).size(320, 180)
            .precision(Precision.EXACT).fetcherFactory(Fetcher.Factory<coil3.Uri> { _, _, _ -> Fetcher {
                providerStarts.incrementAndGet()
                release.await()
                ImageFetchResult(homePixels.asImage(), false, DataSource.MEMORY)
            } }, coil3.Uri::class).build()
        val details = mutableStateOf(false)
        val opening = mutableStateOf<HomeDetailStill?>(null)
        val displayed = mutableStateOf<Bitmap?>(null)
        compose.setContent {
            Box(Modifier.requiredSize(128.dp, 72.dp).testTag("handoff")) {
                if (details.value) DetailBackdropImage(opening.value, metadata, Modifier.fillMaxSize(), 1f) { displayed.value = it }
                else SettledHomeArtwork(preferred, Modifier.fillMaxSize(), provider,
                    onPresented = { _, still -> opening.value = still })
            }
        }
        try {
            compose.waitUntil(5_000) { providerStarts.get() == 1 }
            compose.runOnIdle {
                assertNull("An 8px cached thumbnail cannot open this title's Details", opening.value)
                details.value = true
            }
            compose.waitUntil(5_000) { displayed.value != null }
            release.complete(Unit)
            compose.waitForIdle()
            val pixels = compose.onNodeWithTag("handoff").captureToImage().toPixelMap()
            assertTrue("Details renders its own sharp blue image after Home detaches",
                pixels[pixels.width / 2, pixels.height / 2].blue > .95f)
            assertEquals(320, displayed.value?.width)
            assertEquals(listOf(1, 1, 1), listOf(highStarts.get(), providerStarts.get(), metadataStarts.get()))
        } finally {
            release.complete(Unit)
            context.imageLoader.memoryCache?.remove(cacheKey)
        }
    }
}

private class ArtworkOrigin : AutoCloseable {
    private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
    val baseUrl = "http://127.0.0.1:${server.localPort}/${System.nanoTime()}/"
    fun url(path: String) = baseUrl + path
    val hits = CopyOnWriteArrayList<String>()
    private fun plate(color: Int): ByteArray = ByteArrayOutputStream().use { bytes ->
        Bitmap.createBitmap(32, 18, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
            .compress(Bitmap.CompressFormat.PNG, 100, bytes)
        bytes.toByteArray()
    }
    @Volatile var preferredAvailable = false
    private val images = mapOf("provider" to plate(android.graphics.Color.GREEN), "b" to plate(android.graphics.Color.BLUE),
        "changed" to plate(android.graphics.Color.RED))
    private val worker = thread(isDaemon = true, name = "home-artwork-test-origin") {
        try {
            while (!server.isClosed) server.accept().use { socket ->
                socket.soTimeout = 5_000
                val reader = socket.getInputStream().bufferedReader()
                val name = reader.readLine()?.substringBeforeLast(' ')?.substringAfterLast('/') ?: return@use
                while (!reader.readLine().isNullOrEmpty()) Unit
                hits.add(name)
                val bytes = if (name == "preferred" && preferredAvailable) images["b"] else images[name]
                val status = if (bytes == null) "404 Not Found" else "200 OK"
                socket.getOutputStream().apply {
                    write(("HTTP/1.1 $status\r\nContent-Type: image/png\r\nContent-Length: ${bytes?.size ?: 0}\r\n" +
                        "Cache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray())
                    if (bytes != null) write(bytes)
                    flush()
                }
            }
        } catch (e: SocketException) {
            if (!server.isClosed) throw e
        }
    }
    override fun close() {
        server.close()
        worker.join(5_000)
    }
}
