/*
 * Native TV transport for Live TV adapted from luqmanfadlli/NuvioMobile-Enhanced
 * (GPL-3.0), commit 30da4fe36902b014416bede9d0c7e986d28cfb06.
 * Replaces the donor Ktor helpers with bounded, cancellable OkHttp requests.
 */
package com.nuvio.tv.core.livetv

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

const val LIVE_TV_MAX_BYTES: Int = 32 * 1024 * 1024
const val LIVE_TV_EPG_MAX_BYTES: Int = 160 * 1024 * 1024

data class LiveTvHttpResponse(
    val statusCode: Int,
    val body: ByteArray,
    val headers: Map<String, String> = emptyMap(),
    val finalUrl: String? = null,
) {
    fun text(): String = body.toString(Charsets.UTF_8).removePrefix("\uFEFF")
    override fun toString(): String = "LiveTvHttpResponse(statusCode=$statusCode, bytes=${body.size})"
}

interface LiveTvHttp {
    suspend fun get(
        url: String,
        headers: Map<String, String> = emptyMap(),
        maxBytes: Int = LIVE_TV_MAX_BYTES,
    ): LiveTvHttpResponse

    /** Implementations must confine authenticated portal redirects to the initial origin. */
    suspend fun getPortal(url: String, headers: Map<String, String>, maxBytes: Int): LiveTvHttpResponse =
        throw LiveTvException("This transport does not support authenticated portal requests.")

    /** The production transport consumes the response in place; fakes may reuse their small bodies. */
    suspend fun <T> readStream(
        url: String,
        headers: Map<String, String> = emptyMap(),
        maxBytes: Int = LIVE_TV_MAX_BYTES,
        consume: (InputStream) -> T,
    ): T {
        val response = get(url, headers, maxBytes)
        if (response.statusCode !in 200..299) throw LiveTvException("Live TV request failed (HTTP ${response.statusCode}).")
        return response.body.inputStream().use { consume(LiveTvBoundedInputStream(it, maxBytes)) }
    }
}

class OkHttpLiveTvHttp(private val client: OkHttpClient) : LiveTvHttp {
    private val portalClient = client.newBuilder().followRedirects(false).apply {
        interceptors().add(0, Interceptor { chain ->
            var request = chain.request()
            val origin = request.url
            repeat(20) {
                val response = chain.proceed(request)
                if (!response.isRedirect) return@Interceptor response
                val next = response.header("Location")?.let(request.url::resolve)
                response.close()
                if (next == null || !origin.hasSameOrigin(next)) throw IOException("Invalid portal redirect.")
                request = request.newBuilder().url(next).build()
            }
            throw IOException("Too many portal redirects.")
        })
    }.build()

    override suspend fun <T> readStream(
        url: String,
        headers: Map<String, String>,
        maxBytes: Int,
        consume: (InputStream) -> T,
    ): T {
        require(maxBytes > 0) { "Response limit must be positive" }
        val parsed = url.toHttpUrlOrNull() ?: throw LiveTvException("Enter a valid HTTP or HTTPS address.")
        val request = try {
            Request.Builder().url(parsed).apply { headers.forEach { (key, value) -> header(key, value) } }.build()
        } catch (_: IllegalArgumentException) {
            throw LiveTvException("The source supplied invalid request headers.")
        }
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            // A provider-wide guide can be much larger than a playlist; still bound the whole call.
            call.timeout().timeout(3, TimeUnit.MINUTES)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(LiveTvException("The Live TV source could not be reached."))
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        try {
                            if (!continuation.isActive) return
                            if (!response.isSuccessful) throw LiveTvException("Live TV request failed (HTTP ${response.code}).")
                            val body = response.body ?: throw LiveTvException("The Live TV source returned an empty response.")
                            if (body.contentLength() > maxBytes) throw LiveTvException("The Live TV response exceeds the size limit.")
                            val stream = LiveTvBoundedInputStream(body.byteStream(), maxBytes) {
                                if (!continuation.isActive) throw IOException("Cancelled")
                            }
                            val result = consume(stream)
                            if (continuation.isActive) continuation.resume(result)
                        } catch (error: Exception) {
                            val safe = error as? LiveTvException ?: LiveTvException("The Live TV response could not be read.")
                            if (continuation.isActive) continuation.resumeWithException(safe)
                        }
                    }
                }
            })
        }
    }

    override suspend fun getPortal(url: String, headers: Map<String, String>, maxBytes: Int) =
        get(portalClient, url, headers, maxBytes)

    override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int) =
        get(client, url, headers, maxBytes)

    private suspend fun get(transport: OkHttpClient, url: String, headers: Map<String, String>, maxBytes: Int): LiveTvHttpResponse {
        require(maxBytes > 0) { "Response limit must be positive" }
        val parsed = url.toHttpUrlOrNull() ?: throw LiveTvException("Enter a valid HTTP or HTTPS address.")
        val request = try {
            Request.Builder().url(parsed).apply { headers.forEach { (key, value) -> header(key, value) } }.build()
        } catch (_: IllegalArgumentException) {
            throw LiveTvException("The source supplied invalid request headers.")
        }
        return suspendCancellableCoroutine { continuation ->
            val call = transport.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(LiveTvException("The Live TV source could not be reached."))
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        try {
                            if (!continuation.isActive) return
                            if (!response.isSuccessful) throw LiveTvException("Live TV request failed (HTTP ${response.code}).")
                            val body = response.body ?: throw LiveTvException("The Live TV source returned an empty response.")
                            if (body.contentLength() > maxBytes) throw LiveTvException("The Live TV response exceeds the size limit.")
                            val bytes = body.byteStream().readLiveTvBounded(maxBytes) {
                                if (!continuation.isActive) throw IOException("Cancelled")
                            }
                            val result = LiveTvHttpResponse(response.code, bytes,
                                response.headers.toMultimap().mapValues { it.value.joinToString(", ") }, response.request.url.toString())
                            if (continuation.isActive) continuation.resume(result)
                        } catch (error: Exception) {
                            val safe = error as? LiveTvException ?: LiveTvException("The Live TV response could not be read.")
                            if (continuation.isActive) continuation.resumeWithException(safe)
                        }
                    }
                }
            })
        }
    }
}

internal fun HttpUrl.hasSameOrigin(other: HttpUrl): Boolean =
    scheme == other.scheme && host == other.host && port == other.port

/** Counts bytes as they are consumed without buffering the response. */
internal class LiveTvBoundedInputStream(
    private val input: InputStream,
    private val maxBytes: Int,
    private val checkCancelled: () -> Unit = {},
) : InputStream() {
    private var count = 0
    init { require(maxBytes > 0) }

    override fun read(): Int {
        checkCancelled()
        val value = input.read()
        if (value >= 0) countBytes(1)
        return value
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        checkCancelled()
        val read = input.read(buffer, offset, minOf(length, maxBytes - count + 1))
        if (read > 0) countBytes(read)
        return read
    }

    private fun countBytes(read: Int) {
        if (read > maxBytes - count) throw LiveTvException("The Live TV response exceeds the size limit.")
        count += read
    }

    override fun close() = input.close()
}

internal fun InputStream.readLiveTvBounded(maxBytes: Int, checkCancelled: () -> Unit = {}): ByteArray {
    val output = ByteArrayOutputStream(minOf(maxBytes, 16 * 1024))
    val buffer = ByteArray(8 * 1024)
    while (true) {
        checkCancelled()
        val read = read(buffer)
        if (read < 0) break
        if (read > maxBytes - output.size()) throw LiveTvException("The Live TV response exceeds the size limit.")
        output.write(buffer, 0, read)
    }
    return output.toByteArray()
}
