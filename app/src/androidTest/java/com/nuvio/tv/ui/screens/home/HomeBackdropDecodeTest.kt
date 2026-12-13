package com.nuvio.tv.ui.screens.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.ExifInterface
import coil3.BitmapImage
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.ImageLoader
import coil3.imageLoader
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.request.CachePolicy
import coil3.request.SuccessResult
import coil3.request.ImageRequest
import coil3.request.allowHardware
import fi.iki.elonen.NanoHTTPD
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeBackdropDecodeTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val quality = HomeHeroArtworkQuality(1920, 1080, 1920)

    @Test fun fullSizedPortraitIsCroppedButSmallPortraitCannotFillTheHero() = runBlocking {
        val loader = ImageLoader.Builder(context).build()
        try {
            for (width in listOf(320, 1280)) withPng(width, width * 3 / 2) { file ->
                val request = requireNotNull(homeHeroRequests(context, listOf(android.net.Uri.fromFile(file).toString()), quality)).preferred
                val result = decodeHomeBackdrop(loader, request)?.image
                if (width == 320) assertNull(result) else {
                    assertEquals(1280, result?.width)
                    assertEquals(720, result?.height)
                }
            }
        } finally { loader.shutdown() }
    }

    @Test fun rotatedPortraitCropKeepsTheLeftAndRightSidesInDisplayOrder() = runBlocking {
        val file = File.createTempFile("kinno-rotated-portrait-", ".jpg", context.cacheDir)
        val loader = ImageLoader.Builder(context).build()
        try {
            // The unrotated upper/lower bands become the right/left bands after EXIF rotation.
            val encoded = Bitmap.createBitmap(1920, 1280, Bitmap.Config.ARGB_8888)
            try {
                encoded.eraseColor(Color.RED)
                Canvas(encoded).drawRect(0f, 640f, 1920f, 1280f, Paint().apply { color = Color.BLUE })
                file.outputStream().use { check(encoded.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
            } finally { encoded.recycle() }
            ExifInterface(file.path).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
                saveAttributes()
            }
            val request = requireNotNull(homeHeroRequests(context, listOf(android.net.Uri.fromFile(file).toString()), quality)).preferred
            val bitmap = (decodeHomeBackdrop(loader, request)?.image as? BitmapImage)?.bitmap
            requireNotNull(bitmap)
            assertEquals(1280, bitmap.width)
            assertEquals(720, bitmap.height)
            assertTrue(Color.blue(bitmap.getPixel(200, 360)) > 220)
            assertTrue(Color.red(bitmap.getPixel(1080, 360)) > 220)
        } finally {
            loader.shutdown()
            file.delete()
        }
    }

    @Test fun portraitAndPanoramicSourcesStayWithinBothTextureBounds() = runBlocking {
        val loader = ImageLoader.Builder(context).build()
        try {
            for ((width, height) in listOf(144 to 4200, 4200 to 144)) {
                withPng(width, height) { file ->
                    val url = android.net.Uri.fromFile(file).toString()
                    val request = requireNotNull(homeHeroRequests(context, listOf(url), quality)).preferred
                    assertEquals(CachePolicy.DISABLED, request.memoryCachePolicy)
                    val result = (loader.execute(request) as SuccessResult).image
                    assertTrue("Decoded ${result.width} x ${result.height}", result.width in 1..1920 && result.height in 1..1080)
                    assertNull("A narrow strip cannot fill the TV", decodeHomeBackdrop(loader, request))
                }
            }
        } finally { loader.shutdown() }
    }

    @Test fun thumbnailServedAsFullArtworkIsRejectedButCinemaArtworkIsAccepted() = runBlocking {
        val loader = ImageLoader.Builder(context).build()
        try {
            for ((width, height) in listOf(24 to 36, 640 to 360, 1280 to 536)) {
                withPng(width, height) { file ->
                    val url = android.net.Uri.fromFile(file).toString()
                    val request = requireNotNull(homeHeroRequests(context, listOf(url), quality)).preferred
                    val image = decodeHomeBackdrop(loader, request)?.image
                    if (width == 1280) {
                        assertEquals(width, image?.width)
                        assertEquals(height, image?.height)
                    } else assertNull("A ${width}x$height thumbnail must never reach either backdrop layer", image)
                }
            }
        } finally { loader.shutdown() }
    }

    @Test fun decodeDeadlineDoesNotIncludeTimeSpentWaitingForSourceBytes() = runBlocking {
        withPng(1280, 720) { file ->
            val bytes = file.readBytes()
            val requested = CountDownLatch(1)
            val allowResponse = CountDownLatch(1)
            val decoderStarted = AtomicLong(-1)
            val events = java.util.concurrent.CopyOnWriteArrayList<String>()
            val origin = object : NanoHTTPD("127.0.0.1", 0) {
                override fun serve(session: IHTTPSession): Response {
                    requested.countDown()
                    if (!allowResponse.await(4, TimeUnit.SECONDS))
                        return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Gate timed out")
                    return newFixedLengthResponse(Response.Status.OK, "image/png", bytes.inputStream(), bytes.size.toLong())
                }
            }
            origin.start()
            try {
                val url = "http://127.0.0.1:${origin.listeningPort}/image.png"
                val request = requireNotNull(homeHeroRequests(context, listOf(url), quality)).preferred.newBuilder()
                    .allowHardware(false)
                    .decoderFactory { _, _, _ ->
                        decoderStarted.compareAndSet(-1, SystemClock.elapsedRealtime())
                        null
                    }
                    .listener(onSuccess = { _, result -> events += "decoded ${result.image.width}x${result.image.height}" },
                        onError = { _, error -> events += "error ${error.throwable}" },
                        onCancel = { events += "cancelled" }).build()
                val pending = async(Dispatchers.Default) { decodeHomeBackdrop(context.imageLoader, request) }
                assertTrue("The HTTP fetch must reach the controlled source", requested.await(3, TimeUnit.SECONDS))
                delay(550)
                assertEquals("No decoder starts until the source supplies bytes", -1L, decoderStarted.get())
                assertTrue("The 400-ms decode limit must not cancel a 550-ms fetch", !pending.isCompleted)
                val sourceReleased = SystemClock.elapsedRealtime()
                allowResponse.countDown()
                val decoded = pending.await()
                assertNotNull("A delayed source still decodes: decoder=${decoderStarted.get()} release=$sourceReleased $events", decoded)
                assertTrue(decoderStarted.get() >= sourceReleased)
                val bitmap = (requireNotNull(decoded).image as BitmapImage).bitmap
                assertEquals(1280, bitmap.width)
                assertEquals(720, bitmap.height)
                assertEquals(Color.BLUE, bitmap.getPixel(640, 360))
            } finally {
                allowResponse.countDown()
                origin.stop()
            }
        }
    }

    @Test fun blockedDecoderReturnsControlBeforeNativeWorkUnwinds() = runBlocking {
        val loader = ImageLoader.Builder(context).build()
        val startedAt = AtomicLong()
        val release = CountDownLatch(1)
        try {
            withPng(48, 32) { file ->
                val request = ImageRequest.Builder(context).data(file).size(48, 32)
                    .decoderFactory { _, _, _ -> object : Decoder {
                        override suspend fun decode(): DecodeResult? {
                            startedAt.set(SystemClock.elapsedRealtime())
                            release.await(3, TimeUnit.SECONDS)
                            return null
                        }
                    } }.build()
                assertNull(decodeHomeBackdrop(loader, request))
                val spent = SystemClock.elapsedRealtime() - startedAt.get()
                assertTrue("Returned after $spent ms of decoding", spent in 320..900)
            }
        } finally {
            release.countDown()
            loader.shutdown()
        }
    }

    private suspend fun withPng(width: Int, height: Int, block: suspend (File) -> Unit) {
        val file = File.createTempFile("kinno-hero-", ".png", context.cacheDir)
        try {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(android.graphics.Color.BLUE)
                file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally { bitmap.recycle() }
            block(file)
        } finally { file.delete() }
    }
}
