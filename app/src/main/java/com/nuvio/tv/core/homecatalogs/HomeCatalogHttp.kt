package com.nuvio.tv.core.homecatalogs

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal fun interface HomeCatalogFeed {
    suspend fun get(definition: HomeCatalogDefinition): String
}

/** Anonymous transport: no account interceptors, cookies, cache, redirect or authenticator. */
internal class PublicHomeCatalogFeed : HomeCatalogFeed {
    private val client = OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS).build()

    override suspend fun get(definition: HomeCatalogDefinition): String {
        // Do not turn this into a caller-controlled URL fetcher.
        if (HOME_CATALOGS.none { it == definition }) throw HomeCatalogException()
        val request = Request.Builder().url(definition.url).header("Accept", "application/json").build()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, error: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(HomeCatalogException())
                }
                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        try {
                            if (!response.isSuccessful) throw HomeCatalogException()
                            val body = response.body ?: throw HomeCatalogException()
                            if (body.contentLength() > HOME_CATALOG_MAX_BYTES) throw HomeCatalogException()
                            val text = body.byteStream().use { input ->
                                readHomeCatalogBody(input) { continuation.isActive }
                            }
                            if (continuation.isActive) continuation.resume(text)
                        } catch (_: Exception) {
                            if (continuation.isActive) continuation.resumeWithException(HomeCatalogException())
                        }
                    }
                }
            })
        }
    }
}

internal fun readHomeCatalogBody(input: InputStream, active: () -> Boolean = { true }): String {
    val output = ByteArrayOutputStream(16 * 1024)
    val buffer = ByteArray(8192)
    while (true) {
        if (!active()) throw HomeCatalogException()
        val count = input.read(buffer)
        if (count < 0) break
        if (output.size() + count > HOME_CATALOG_MAX_BYTES) throw HomeCatalogException()
        output.write(buffer, 0, count)
    }
    try {
        return Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(output.toByteArray())).toString()
    } catch (_: Exception) { throw HomeCatalogException() }
}
