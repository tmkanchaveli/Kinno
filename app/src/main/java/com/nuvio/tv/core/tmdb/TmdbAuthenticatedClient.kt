package com.nuvio.tv.core.tmdb

import com.nuvio.tv.BuildConfig
import java.io.IOException
import okhttp3.Authenticator
import okhttp3.Dispatcher
import okhttp3.EventListener
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response

// Services never hold credentials; the authenticated transport replaces this query placeholder.
internal const val TMDB_REQUEST_KEY = ""

/** TMDB query credentials must never reach the shared logger, breadcrumbs or URL-keyed disk cache. */
internal fun tmdbAuthenticatedClient(base: OkHttpClient, keys: TmdbApiKeyStore): OkHttpClient {
    val client = base.newBuilder().apply {
        interceptors().clear()
        networkInterceptors().clear()
        cache(null)
        dispatcher(Dispatcher())
        followRedirects(false)
        followSslRedirects(false)
        authenticator(Authenticator.NONE)
        proxyAuthenticator(Authenticator.NONE)
        eventListener(EventListener.NONE)
        addInterceptor(TmdbApiKeyInterceptor(keys))
    }.build()
    keys.addInvalidationListener { client.dispatcher.cancelAll() }
    return client
}

internal class TmdbApiKeyInterceptor(private val keys: TmdbApiKeyStore) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val url = original.url
        if (!url.isHttps || url.host != "api.themoviedb.org" || url.port != 443 ||
            !url.encodedPath.startsWith("/3/") || url.username.isNotEmpty() || url.password.isNotEmpty()) {
            throw IOException("TMDB request destination is not allowed")
        }
        val snapshot = keys.snapshot()
        if (snapshot.key.isEmpty()) throw IOException("TMDB API key is not configured")
        val safeRequest = original.newBuilder()
            .url(url.newBuilder().removeAllQueryParameters("api_key").build())
            .removeHeader("Authorization")
            .build()
        val request = safeRequest.newBuilder()
            .url(safeRequest.url.newBuilder().addQueryParameter("api_key", snapshot.key).build())
            .header("User-Agent", "NuvioFork/${BuildConfig.VERSION_NAME.ifBlank { "dev" }}")
            .build()
        val response = try {
            chain.proceed(request)
        } catch (_: IOException) {
            // Do not retain the underlying exception: its message/cause may contain a request URL.
            throw IOException("TMDB request failed")
        }
        if (!keys.isCurrent(snapshot)) {
            response.close()
            throw IOException("TMDB configuration changed")
        }
        if (response.code in 300..399) {
            response.close()
            throw IOException("TMDB redirects are not allowed")
        }
        // Retrofit errors and caller diagnostics only see a credential-free request.
        return response.newBuilder()
            .request(safeRequest)
            .networkResponse(null)
            .cacheResponse(null)
            .priorResponse(null)
            .message("TMDB response")
            .build()
    }
}
