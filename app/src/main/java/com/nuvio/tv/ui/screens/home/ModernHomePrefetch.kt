package com.nuvio.tv.ui.screens.home

import android.content.Context
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import coil3.ImageLoader
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.transformations
import com.nuvio.tv.domain.model.ContinueWatchingCardStyle
import com.nuvio.tv.ui.components.continueWatchingCarouselImage
import com.nuvio.tv.ui.components.continueWatchingImageCacheKey
import com.nuvio.tv.ui.util.BlurTransformation

/** Shared by both lookahead directions; catalogue requests use the display request unchanged. */
internal data class ModernHomePrefetchImage(
    val image: ModernHomeCardImage,
    val continueWatchingBlur: Boolean? = null,
) {
    val memoryCacheKey: String get() = continueWatchingBlur?.let {
        continueWatchingImageCacheKey(image.url, image.widthPx, image.heightPx, it)
    } ?: image.memoryCacheKey

    fun request(context: Context): ImageRequest? = image.request(context)?.let { request ->
        if (continueWatchingBlur == null) request else request.newBuilder()
            .memoryCacheKey(memoryCacheKey)
            .apply { if (continueWatchingBlur) transformations(BlurTransformation()) }
            .build()
    }
}

internal fun modernHomePrefetchImage(
    item: ModernCarouselItem,
    density: Density,
    useLandscapePosters: Boolean,
    alwaysShowLandscapeClearlogo: Boolean,
    expandEnabled: Boolean,
    portraitCardWidth: Dp,
    portraitCardHeight: Dp,
    landscapeCardWidth: Dp,
    landscapeCardHeight: Dp,
    continueWatchingCardWidth: Dp,
    continueWatchingCardHeight: Dp,
    continueWatchingCardStyle: ContinueWatchingCardStyle,
    useEpisodeThumbnails: Boolean,
    blurUnwatchedEpisodes: Boolean,
): ModernHomePrefetchImage? {
    val payload = item.payload
    if (payload is ModernPayload.ContinueWatching) {
        return continueWatchingCarouselImage(payload.item, density, continueWatchingCardWidth,
            continueWatchingCardHeight, continueWatchingCardStyle, useEpisodeThumbnails, blurUnwatchedEpisodes,
            if (continueWatchingCardStyle == ContinueWatchingCardStyle.CARD) ::landscapeCardSource else null)
    }
    val metrics = item.catalogCardMetrics(useLandscapePosters, portraitCardWidth, portraitCardHeight,
        landscapeCardWidth, landscapeCardHeight)
    return ModernHomePrefetchImage(modernHomeCardImage(
        modernHomeCardArtwork(item, useLandscapePosters, alwaysShowLandscapeClearlogo, expandEnabled, isExpanded = false),
        metrics.width, metrics.height, useLandscapePosters,
        expandEnabled, density))
}

/** Execute belongs to the page effect: hiding Home or changing the lookahead cancels its request. */
internal suspend fun prefetchModernHomeImage(loader: ImageLoader, context: Context, spec: ModernHomePrefetchImage) {
    if (loader.memoryCache?.get(MemoryCache.Key(spec.memoryCacheKey, spec.image.cacheKeyExtras)) != null) return
    spec.request(context)?.let { loader.execute(it) }
}
