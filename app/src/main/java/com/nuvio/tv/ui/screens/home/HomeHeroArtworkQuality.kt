package com.nuvio.tv.ui.screens.home

import android.app.ActivityManager
import android.content.Context
import android.graphics.ColorSpace
import android.os.Build
import android.view.WindowManager
import coil3.Extras
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.colorSpace
import coil3.request.crossfade
import coil3.request.maxBitmapSize
import coil3.size.Precision
import coil3.size.Scale
import coil3.size.Size
import kotlin.math.roundToInt

internal data class HomeHeroArtworkQuality(
    val widthPx: Int,
    val heightPx: Int,
    val sourceWidthPx: Int,
)

/** Used only for the single settled Home backdrop. The current HDMI mode can exceed the UI buffer. */
@Suppress("DEPRECATION")
internal fun homeHeroArtworkQuality(context: Context, viewportWidthPx: Int, viewportHeightPx: Int): HomeHeroArtworkQuality {
    val mode = context.getSystemService(WindowManager::class.java)?.defaultDisplay?.mode
    val lowRam = context.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true
    return homeHeroArtworkQuality(viewportWidthPx, viewportHeightPx, mode?.physicalWidth, mode?.physicalHeight, lowRam)
}

internal fun homeHeroArtworkQuality(
    viewportWidthPx: Int,
    viewportHeightPx: Int,
    outputWidthPx: Int?,
    outputHeightPx: Int?,
    lowRam: Boolean,
): HomeHeroArtworkQuality {
    val width = viewportWidthPx.coerceAtLeast(1)
    val height = viewportHeightPx.coerceAtLeast(1)
    val outputWidth = outputWidthPx?.takeIf { it > 0 } ?: width
    val outputHeight = outputHeightPx?.takeIf { it > 0 } ?: height
    val widthLimit = if (lowRam) 1280 else 1920
    val heightLimit = widthLimit * 9 / 16
    val scale = minOf(1.0, minOf(outputWidth, widthLimit).toDouble() / width,
        minOf(outputHeight, heightLimit).toDouble() / height)
    val decodeWidth = (width * scale).roundToInt().coerceAtLeast(1)
    val decodeHeight = (height * scale).roundToInt().coerceAtLeast(1)
    return HomeHeroArtworkQuality(decodeWidth, decodeHeight, decodeWidth)
}

private val publicTmdbImage = Regex(
    """(https://(?:image\.tmdb\.org|media\.themoviedb\.org)/t/p/)(w(?:92|154|185|300|342|500|780|1280|1920)|original)/([A-Za-z0-9_-]+\.(?:jpg|jpeg|png|webp))"""
)
private val publicMetaHubBackdrop = Regex(
    """https://images\.metahub\.space/background/(small|medium|large|original)/(tt[0-9]+/img)"""
)

/** Match complete public rendition routes. Custom hosts, signed URLs and crop instructions retain their identity. */
internal fun homeHeroArtworkSource(url: String, quality: HomeHeroArtworkQuality): String {
    val width = quality.sourceWidthPx
    publicTmdbImage.matchEntire(url)?.let { match ->
        val (base, _, image) = match.destructured
        val target = when {
            width <= 780 -> "w780"
            width <= 1280 -> "w1280"
            else -> "w1920"
        }
        return "$base$target/$image"
    }
    publicMetaHubBackdrop.matchEntire(url)?.let { match ->
        val (_, image) = match.destructured
        val target = when {
            width > 1280 -> "large"
            width > 480 -> "medium"
            else -> "small"
        }
        return "https://images.metahub.space/background/$target/$image"
    }
    return url
}

/** A bounded CDN fallback may differ from the original metadata URL used by the detail screen. */
internal val heroFetchUrl = Extras.Key<String?>(null)
internal val heroDecodeQuality = Extras.Key<HomeHeroArtworkQuality?>(null)

internal fun homeHeroRequests(context: Context, sources: List<String>, quality: HomeHeroArtworkQuality,
    forceSrgb: Boolean = false): HomeArtworkRequest? {
    val first = sources.firstOrNull() ?: return null
    fun request(url: String, fetchUrl: String = url) = ImageRequest.Builder(context).data(url)
        .apply {
            extras[heroDecodeQuality] = quality
            if (fetchUrl != url) extras[heroFetchUrl] = fetchUrl
            if (forceSrgb && Build.VERSION.SDK_INT >= 26) colorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
        }
        .memoryCachePolicy(CachePolicy.DISABLED)
        .size(quality.widthPx, quality.heightPx)
        .maxBitmapSize(Size(quality.widthPx, quality.heightPx))
        // Keep the native dimensions of a small original so it cannot masquerade as full art.
        .precision(Precision.INEXACT)
        .scale(Scale.FIT)
        .crossfade(false)
        .build()
    // Keep the original provider identity for Details. If its URL explicitly asks for the
    // unbounded original or for a larger tier, try a smaller known route on failure.
    fun safeFallback(url: String): String {
        val size = publicTmdbImage.matchEntire(url)?.groupValues?.get(2)
        if (size == "original" || (size?.removePrefix("w")?.toIntOrNull() ?: 0) > quality.widthPx) {
            return url.replace("/$size/", if (quality.widthPx > 1280) "/w1280/" else "/w780/")
        }
        val tier = publicMetaHubBackdrop.matchEntire(url)?.groupValues?.get(1)
        if (tier == "original" || (tier == "large" && quality.widthPx <= 1280)) {
            return url.replace("/$tier/", if (quality.widthPx > 480) "/medium/" else "/small/")
        }
        return url
    }
    val preferred = homeHeroArtworkSource(first, quality)
    val fallback = safeFallback(first)
    val alternates = sources.drop(1).flatMap { listOf(homeHeroArtworkSource(it, quality), safeFallback(it)) }
        .distinct().filterNot { it == preferred || it == fallback }.map { request(it) }
    return HomeArtworkRequest(request(preferred), first.takeIf { it != preferred }?.let { request(it, fallback) }, alternates)
}
