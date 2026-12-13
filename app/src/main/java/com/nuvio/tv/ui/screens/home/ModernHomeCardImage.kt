package com.nuvio.tv.ui.screens.home

import android.content.Context
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import com.nuvio.tv.core.image.CustomPosterFallbackInterceptor
import com.nuvio.tv.core.image.catalogCardArtwork
import com.nuvio.tv.core.image.orderedArtworkUrls
import com.nuvio.tv.domain.model.isPlaceholder
import coil3.request.ImageRequest
import coil3.request.crossfade

/** The same resolved artwork, decode size and explicit identity for prefetch and display. */
internal data class ModernHomeCardImage(
    val url: String?,
    val widthPx: Int,
    val heightPx: Int,
    val fallbackUrls: List<String>,
    val revision: Int,
) {
    val memoryCacheKey: String get() = "${url}_${widthPx}x${heightPx}_v$revision"
    val fallbackUrl: String? get() = fallbackUrls.firstOrNull()
    val cacheKeyExtras: Map<String, String> get() = CustomPosterFallbackInterceptor.fallbackExtras(fallbackUrls)

    fun request(context: Context): ImageRequest? {
        val data = url ?: return null
        return ImageRequest.Builder(context)
        .data(data)
        .crossfade(true)
        .memoryCacheKey(memoryCacheKey)
        .memoryCacheKeyExtras(cacheKeyExtras)
        .size(widthPx, heightPx)
        .apply {
            if (revision > 0) placeholderMemoryCacheKey("${url}_${widthPx}x${heightPx}_v${revision - 1}")
        }
        .build()
    }
}

internal data class ModernHomeCardArtwork(val urls: List<String>) {
    val url: String? get() = urls.firstOrNull()
    val fallbackUrl: String? get() = urls.getOrNull(1)
}

private val standardTmdbImage = Regex(
    """(https://(?:image\.tmdb\.org|media\.themoviedb\.org)/t/p/)(?:w\d+|original)(/[A-Za-z0-9_-]+\.(?:jpg|png))"""
)

/** Choose the CDN rendition by measured card pixels; 4K display hardware may still render the app at 1080p. */
internal fun landscapeCardSource(url: String?, widthPx: Int): String? {
    if (url == null || widthPx <= 500) return url
    val image = standardTmdbImage.matchEntire(url) ?: return url
    val tier = if (widthPx <= 780) "w780" else "w1280"
    return image.groupValues[1] + tier + image.groupValues[2]
}

internal fun modernHomeCardArtwork(
    item: ModernCarouselItem,
    useLandscapeOverlayTreatment: Boolean,
    alwaysShowLandscapeClearlogo: Boolean,
    expandEnabled: Boolean,
    isExpanded: Boolean,
    backdropUrl: String? = item.heroPreview.frozenBackdropUrl?.takeIf { !it.isPlaceholder() }
        ?: item.heroPreview.backdrop?.takeIf { !it.isPlaceholder() },
): ModernHomeCardArtwork {
    val folder = item.payload as? ModernPayload.CollectionFolder
    val landscapePoster = item.metaPreview?.landscapePoster?.takeUnless { it.isBlank() || it.isPlaceholder() }
    // backdropUrl may itself be the generated landscape when the source has no
    // backdrop. Clearlogo mode must use original art, including after a pattern
    // change while the card's first backdrop is still frozen in composition.
    val originalBackdrop = if (!landscapePoster.isNullOrBlank() &&
        item.metaPreview?.background.isNullOrBlank() && !item.metaPreview?.rawPosterUrl.isNullOrBlank()) {
        item.metaPreview?.rawPosterUrl
    } else backdropUrl?.takeUnless { it == landscapePoster }
        ?: item.metaPreview?.background
        ?: item.heroPreview.backdrop?.takeUnless { it == landscapePoster }
        ?: item.heroPreview.poster?.takeUnless { it == landscapePoster }
    val url = when {
        expandEnabled && isExpanded && useLandscapeOverlayTreatment -> {
            if (alwaysShowLandscapeClearlogo) originalBackdrop
            else landscapePoster ?: backdropUrl ?: item.heroPreview.backdrop ?: item.imageUrl ?: item.heroPreview.poster
        }
        expandEnabled && isExpanded && !alwaysShowLandscapeClearlogo && !landscapePoster.isNullOrBlank() -> landscapePoster
        expandEnabled && isExpanded -> if (alwaysShowLandscapeClearlogo) originalBackdrop
            else item.heroPreview.backdrop ?: item.imageUrl ?: item.heroPreview.poster
        useLandscapeOverlayTreatment && folder == null -> {
            if (alwaysShowLandscapeClearlogo) originalBackdrop
            else landscapePoster ?: backdropUrl ?: item.heroPreview.poster
        }
        folder != null && !folder.coverEmoji.isNullOrBlank() -> item.imageUrl
        else -> item.imageUrl ?: item.heroPreview.poster ?: item.heroPreview.backdrop
    }
    if (folder != null) return ModernHomeCardArtwork(orderedArtworkUrls(url))
    val wide = useLandscapeOverlayTreatment || (expandEnabled && isExpanded)
    val allowCustomLandscape = !wide || !alwaysShowLandscapeClearlogo
    val meta = item.metaPreview
    val sourceArt = meta?.catalogCardArtwork(wide, allowCustomLandscape).orEmpty()
    val firstFallback = if (url == landscapePoster && wide && allowCustomLandscape) meta?.background else meta?.rawPosterUrl
    val previewArt = if (!allowCustomLandscape && meta != null) emptyList()
        else orderedArtworkUrls(item.imageUrl, item.heroPreview.poster, item.heroPreview.backdrop)
    val urls = (orderedArtworkUrls(url, firstFallback) + sourceArt + previewArt)
        .distinct().filter { allowCustomLandscape || it != landscapePoster }
    return ModernHomeCardArtwork(urls)
}

internal fun modernHomeCardImage(
    artwork: ModernHomeCardArtwork,
    cardWidth: Dp,
    cardHeight: Dp,
    useLandscapeOverlayTreatment: Boolean,
    expandEnabled: Boolean,
    density: Density,
    revision: Int = 0,
): ModernHomeCardImage {
    val expandedWidth = if (useLandscapeOverlayTreatment) cardWidth else cardHeight * (16f / 9f)
    val decodeWidth = if (expandEnabled) maxOf(cardWidth, expandedWidth) else cardWidth
    val widthPx = with(density) { decodeWidth.roundToPx() }.coerceAtLeast(1)
    val heightPx = with(density) { cardHeight.roundToPx() }.coerceAtLeast(1)
    val url = if (useLandscapeOverlayTreatment) landscapeCardSource(artwork.url, widthPx) else artwork.url
    val fallbacks = artwork.urls.filterNot { it == url }
    return ModernHomeCardImage(url, widthPx, heightPx, fallbacks, revision)
}
