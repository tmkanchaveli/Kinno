package com.nuvio.tv.core.image

import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.request.ErrorResult

/**
 * Tries each alternate for this card once, preserving decode size and transformations.
 */
class CustomPosterFallbackInterceptor : Interceptor {

    companion object {
        const val FALLBACK_URL_KEY = "custom_poster_fallback_url"

        private fun key(index: Int) = if (index == 0) FALLBACK_URL_KEY else "${FALLBACK_URL_KEY}_$index"

        internal fun fallbackExtras(urls: List<String>): Map<String, String> =
            urls.mapIndexed { index, url -> key(index) to url }.toMap()
    }

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        var result = chain.proceed()
        var index = 0
        while (result is ErrorResult) {
            val fallbackUrl = chain.request.memoryCacheKeyExtras[key(index++)] ?: break
            if (fallbackUrl.isBlank() || fallbackUrl == chain.request.data) continue
            val fallbackRequest = chain.request.newBuilder()
                .data(fallbackUrl)
                // Distinguish different titles even when their provider returns the same dead primary URL.
                .memoryCacheKeyExtra("resolved_poster_url", fallbackUrl)
                .build()
            result = chain.withRequest(fallbackRequest).proceed()
        }
        return result
    }
}
