package com.nuvio.tv.ui.screens.home

import android.os.SystemClock
import coil3.ImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

private const val HERO_DECODE_TIMEOUT_MS = 400L

/** The fetch can use its ordinary network deadline. The 400 ms budget begins after it supplies bytes. */
internal suspend fun decodeHomeBackdrop(loader: ImageLoader, request: ImageRequest): SuccessResult? {
    val started = CompletableDeferred<Long>()
    val knownLandscape = (request.data as? String)?.startsWith("https://images.metahub.space/background/") == true
    val guarded = request.newBuilder().apply {
        request.extras[heroFetchUrl]?.let { data(it) }
        decoderFactory { result, options, imageLoader ->
            started.complete(SystemClock.elapsedRealtime())
            request.decoderFactory?.create(result, options, imageLoader)
                ?: request.extras[heroDecodeQuality]?.takeUnless { knownLandscape }?.let { homePortraitDecoder(result.source, it) }
        }
    }.build()
    // enqueue owns the decoder and its input stream. Disposing abandons an unresponsive native
    // call without making the UI wait for it to unwind or closing a stream still being read.
    val pending = loader.enqueue(guarded)
    return try {
        val result: SuccessResult? = select {
            pending.job.onAwait { it as? SuccessResult }
            started.onAwait { startMs ->
                val remainingMs = HERO_DECODE_TIMEOUT_MS - (SystemClock.elapsedRealtime() - startMs)
                withTimeoutOrNull(remainingMs) { pending.job.await() as? SuccessResult }
            }
        }
        val quality = request.extras[heroDecodeQuality]
        // Accept a 720p or widescreen cinema rendition, even when 1080p is unavailable.
        val minWidth = quality?.widthPx?.coerceAtMost(1280) ?: 1
        val minHeight = quality?.heightPx?.coerceAtMost(480) ?: 1
        result?.takeIf {
            it.image.width in minWidth..(quality?.widthPx ?: 1920) &&
                it.image.height in minHeight..(quality?.heightPx ?: 1080)
        }
    } finally {
        pending.dispose()
    }
}
