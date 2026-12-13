package com.nuvio.tv.core.player

import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.Process
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SubtitleFileCacheTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val path = request.url.encodedPath
        if (path == "/transport") throw IOException("fixture-secret from ${request.url}")
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("fixture")
            .code(if (path == "/http") 403 else 200)
            .body(path.toResponseBody()).build()
    }.build()
    private val cache = SubtitleFileCache(context, client)

    private fun track(path: String) =
        SubtitleInput("https://fixture.invalid/$path?token=fixture-secret", "fixture-secret label", "en")

    @Test fun duplicateLabelsAndConcurrentHandoffsKeepTheirOwnFiles() = runBlocking {
        val published = mutableListOf<Uri>()
        try {
            val first = cache.cacheSubtitles(listOf(track("first.srt"), track("second.srt")))!!
            published += first.map { Uri.parse(it.url) }
            val later = listOf("again.srt", "concurrent.srt").map { path ->
                async { Uri.parse(cache.cacheSubtitles(listOf(track(path)))!!.single().url) }
            }.awaitAll()
            published += later
            assertEquals(4, published.distinct().size)
            assertTrue(published.all { it.scheme == "content" && it.authority == "${context.packageName}.fileprovider" })
            assertTrue(published.all { it.lastPathSegment?.endsWith(".srt") == true && "secret" !in it.toString() })
            val text = published.map { uri ->
                context.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
            }
            assertEquals(listOf("/first.srt", "/second.srt", "/again.srt", "/concurrent.srt"), text)
        } finally {
            published.forEach { context.contentResolver.delete(it, null, null) }
        }
    }

    @Test fun failuresNeverLogProviderUrlsLabelsOrExceptionMessages() = runBlocking {
        val boundary = UUID.randomUUID().toString()
        Log.i("KinnoSubtitleFixture", boundary)
        assertNull(cache.cacheSubtitles(listOf(
            track("http"), track("transport"), track("transport").copy(url = "fixture-secret")
        )))
        val command = "logcat -d --pid=${Process.myPid()} -v raw -s SubtitleFileCache:W KinnoSubtitleFixture:I"
        val output = ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .bufferedReader().use { it.readText() }
        assertTrue(output.contains(boundary))
        val messages = output.substringAfter(boundary)
        assertTrue("Subtitle download failed (HTTP 403)" in messages)
        assertTrue("Subtitle download failed (IOException)" in messages)
        assertTrue("Subtitle download failed (IllegalArgumentException)" in messages)
        assertTrue("fixture-secret" !in messages && "fixture.invalid" !in messages && "token" !in messages)
    }
}
