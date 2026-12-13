package com.nuvio.tv.ui.screens.player

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.nuvio.tv.core.network.IPv4FirstDns
import com.nuvio.tv.core.network.PlaybackSocketFactory
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

internal object PlayerPlaybackNetworking {
    private const val LOOPBACK_READ_TIMEOUT_SECONDS = 65L

    internal val playbackHttpClient: OkHttpClient by lazy {
        val dispatcher = okhttp3.Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 32
        }
        OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .dns(IPv4FirstDns())
            .socketFactory(PlaybackSocketFactory)
            .eventListenerFactory(PlaybackConnectionEvents)
            .protocols(listOf(okhttp3.Protocol.HTTP_1_1))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .addNetworkInterceptor(MediaRedirectHeaderGuard)
            .build()
    }

    private data class MediaHeaderScope(val origin: HttpUrl?, val supplied: Set<String>)

    // Each redirect, manifest, segment and range fetch may have a different destination.
    private object MediaRedirectHeaderGuard : Interceptor {
        override fun intercept(chain: Interceptor.Chain): okhttp3.Response {
            val request = chain.request()
            val original = chain.call().request()
            val scope = request.tag(MediaHeaderScope::class.java)
            val origin = if (scope == null) original.url else scope.origin
            if (isInHeaderScope(request.url, origin)) return chain.proceed(request)
            val next = request.newBuilder()
            val supplied = scope?.supplied.orEmpty()
            for (name in original.headers.names() + supplied) {
                // These describe the requested representation or byte position, including seeks.
                val lower = name.lowercase()
                if (lower in mediaTransportHeaders && lower !in supplied) continue
                if (!isStreamHeaderAllowed(name, request.url, origin)) next.removeHeader(name)
            }
            return chain.proceed(next.build())
        }
    }

    private val mediaTransportHeaders = setOf("range", "accept", "accept-encoding")

    fun withStreamHeaders(client: OkHttpClient, headers: Map<String, String>, streamUrl: String?): OkHttpClient {
        if (headers.isEmpty()) return client
        val declared = headers.filterKeys { it.lowercase() !in STREAM_REQUEST_EXCLUDED_HEADERS }
        val supplied = declared.keys.map { it.lowercase() }.toSet()
        val origin = streamUrl?.toHttpUrlOrNull()
        val builder = client.newBuilder()
        if (MediaRedirectHeaderGuard !in client.networkInterceptors) builder.addNetworkInterceptor(MediaRedirectHeaderGuard)
        return builder.addInterceptor { chain ->
            val request = chain.request()
            val scope = MediaHeaderScope(if (streamUrl == null) request.url else origin, supplied)
            val next = request.newBuilder().tag(MediaHeaderScope::class.java, scope)
            declared.forEach { (name, value) -> next.header(name, value) }
            chain.proceed(next.build())
        }.build()
    }

    fun createHttpClient(
        defaultHeaders: Map<String, String> = emptyMap(),
        useLongReadTimeout: Boolean = false,
        streamUrl: String? = null,
    ): OkHttpClient {
        val builder = playbackHttpClient.newBuilder()
        if (useLongReadTimeout) builder.readTimeout(LOOPBACK_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        val client = NuvioExoPlayerPerformanceHelper.applyNetworkOptimizations(builder).build()
        return withStreamHeaders(client, defaultHeaders, streamUrl)
    }

    @UnstableApi
    fun createHttpDataSourceFactory(
        defaultHeaders: Map<String, String> = emptyMap(),
        useLongReadTimeout: Boolean = false,
        streamUrl: String? = null,
    ): DataSource.Factory {
        val requestHeaders = defaultHeaders.mapNotNull { (rawKey, rawValue) ->
            val key = rawKey.trim()
            val value = rawValue.trim()
            if (key.isEmpty() || value.isEmpty() || key.lowercase() in STREAM_REQUEST_EXCLUDED_HEADERS) {
                null
            } else {
                key to value
            }
        }.toMap()
        val client = createHttpClient(requestHeaders, useLongReadTimeout, streamUrl)
        val httpFactory = OkHttpDataSource.Factory(client).apply {
            setDefaultRequestProperties(requestHeaders)
            if (requestHeaders.none { it.key.equals("User-Agent", ignoreCase = true) }) {
                setUserAgent(PlayerMediaSourceFactory.DEFAULT_USER_AGENT)
            }
        }
        return LoggingDataSourceFactory(httpFactory, "HTTP")
    }

    @UnstableApi
    fun createDataSourceFactory(
        context: android.content.Context,
        defaultHeaders: Map<String, String> = emptyMap(),
        streamUrl: String? = null,
    ): DataSource.Factory {
        return DefaultDataSource.Factory(context, createHttpDataSourceFactory(defaultHeaders, streamUrl = streamUrl))
    }
}
