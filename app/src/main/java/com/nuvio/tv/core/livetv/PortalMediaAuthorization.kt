package com.nuvio.tv.core.livetv

import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** Used only by the in-process Media3 player. No credential is serialized into player arguments. */
internal class PortalMediaAuthorization(private val origin: HttpUrl, private val credentials: Map<String, String>) {
    fun client(isCurrent: () -> Boolean): OkHttpClient = mediaClient.newBuilder()
        .addNetworkInterceptor { chain -> chain.proceed(requestFor(chain.request(), isCurrent())) }
        .build()

    // OkHttp runs network interceptors again after a redirect and for every adaptive segment.
    internal fun requestFor(request: Request, active: Boolean): Request = request.newBuilder().apply {
        credentials.keys.forEach(::removeHeader)
        if (active && origin.hasSameOrigin(request.url)) credentials.forEach { (name, value) -> header(name, value) }
    }.build()

    companion object {
        // This client uses platform certificate and hostname checks, including on retry.
        private val mediaClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }
}
