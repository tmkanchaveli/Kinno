package com.nuvio.tv.ui.screens.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/** A VOD's advertised thumbnail index and at most one compressed JPEG sheet. */
internal class PlayerSeekArtworkSession private constructor(
    private val origin: HttpUrl,
    private val directImagePlaylist: Boolean,
    private val headers: Headers,
) {
    private val mutex = Mutex()
    private var indexChecked = false
    private var index: HlsSeekImageIndex? = null
    @Volatile private var lastSheet: Pair<HttpUrl, ByteArray>? = null

    fun releaseSheet() { lastSheet = null }

    suspend fun loadIndex(): HlsSeekImageIndex? = withContext(Dispatchers.Default) {
        mutex.withLock {
            if (!indexChecked) index = readIndex()
            index
        }
    }

    private suspend fun readIndex(): HlsSeekImageIndex? {
        val first = read(origin, MAX_PLAYLIST_BYTES) ?: return null
        val playlist = if (directImagePlaylist) first else {
            val url = HlsSeekImageIndex.rendition(first.url, first.bytes.toString(Charsets.UTF_8))
            if (url == null) {
                indexChecked = true
                return null
            }
            read(url, MAX_PLAYLIST_BYTES) ?: return null
        }
        indexChecked = true
        return HlsSeekImageIndex.parse(playlist.url, playlist.bytes.toString(Charsets.UTF_8))
    }

    suspend fun loadSheet(url: HttpUrl): ByteArray? = mutex.withLock {
        lastSheet?.takeIf { it.first == url }?.let { return@withLock it.second }
        val bytes = read(url, MAX_SHEET_BYTES)?.bytes ?: return@withLock null
        // Never hand arbitrary video, HTML errors or encrypted bytes to the image decoder.
        if (bytes.size < 3 || bytes[0] != 0xff.toByte() || bytes[1] != 0xd8.toByte() || bytes[2] != 0xff.toByte()) return@withLock null
        lastSheet = url to bytes
        bytes
    }

    private fun permitted(url: HttpUrl): Boolean =
        url.username.isEmpty() && url.password.isEmpty() && (!origin.isHttps || url.isHttps) &&
            (!directImagePlaylist || isInHeaderScope(url, origin))

    private data class Download(val url: HttpUrl, val bytes: ByteArray)

    private suspend fun read(url: HttpUrl, limit: Long): Download? {
        if (!permitted(url)) return null
        val request = Request.Builder().url(url).tag(PlayerSeekArtworkSession::class.java, this).build()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = continuation.resume(null)
                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use {
                            val body = it.body ?: return@use null
                            if (!it.isSuccessful || body.contentLength() > limit) return@use null
                            val source = body.source()
                            if (source.request(limit + 1)) null else Download(it.request.url, source.readByteArray())
                        }
                    } catch (_: IOException) { null }
                    continuation.resume(result)
                }
            })
        }
    }

    companion object {
        private const val MAX_PLAYLIST_BYTES = 512L * 1024
        private const val MAX_SHEET_BYTES = 2L * 1024 * 1024
        private val client by lazy {
            OkHttpClient.Builder().callTimeout(4, TimeUnit.SECONDS)
                .followSslRedirects(false)
                .addNetworkInterceptor { chain ->
                    val request = chain.request()
                    val session = checkNotNull(request.tag(PlayerSeekArtworkSession::class.java))
                    if (!session.permitted(request.url)) throw IOException("Disallowed preview origin")
                    // Apply credentials at the last hop only. A public rendition may name a different CDN.
                    val next = request.newBuilder()
                    for ((name, value) in session.headers) {
                        if (isInHeaderScope(request.url, session.origin)) next.header(name, value)
                        else next.removeHeader(name)
                    }
                    chain.proceed(next.build())
                }.build()
        }

        fun forStream(streamUrl: String?, headers: Map<String, String>, isHls: Boolean = false,
                      imagePlaylistUrl: String? = null): PlayerSeekArtworkSession? {
            val url = (imagePlaylistUrl ?: streamUrl)?.toHttpUrlOrNull() ?: return null
            if (imagePlaylistUrl == null && !isHls && !url.encodedPath.endsWith(".m3u8", ignoreCase = true)) return null
            val declared = Headers.Builder()
            headers.forEach { (name, value) ->
                if (name.lowercase() !in STREAM_REQUEST_EXCLUDED_HEADERS && !name.equals("Accept-Encoding", true)) {
                    runCatching { declared.set(name, value) }
                }
            }
            return PlayerSeekArtworkSession(url, imagePlaylistUrl != null, declared.build())
        }

        @Suppress("DEPRECATION")
        suspend fun decodeTile(bytes: ByteArray, tile: SeekImageTile): Bitmap? = withContext(Dispatchers.Default) {
            try {
                val decoder = BitmapRegionDecoder.newInstance(bytes, 0, bytes.size, false) ?: return@withContext null
                try {
                    if (decoder.width !in 1..8192 || decoder.height !in 1..8192) return@withContext null
                    val rect = if (tile.width == 0) Rect(0, 0, decoder.width, decoder.height)
                        else Rect(tile.x, tile.y, tile.x + tile.width, tile.y + tile.height)
                    if (rect.right > decoder.width || rect.bottom > decoder.height) return@withContext null
                    val options = BitmapFactory.Options().apply {
                        inSampleSize = 1
                        while ((maxOf(rect.width(), rect.height()) + inSampleSize - 1) / inSampleSize > 384) inSampleSize *= 2
                        inPreferredConfig = Bitmap.Config.RGB_565
                    }
                    decoder.decodeRegion(rect, options)
                } finally { decoder.recycle() }
            } catch (_: IOException) { null }
              catch (_: IllegalArgumentException) { null }
        }
    }
}
