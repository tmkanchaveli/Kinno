package com.nuvio.tv.core.image

import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.isPlaceholder

/** Only the supplied title's artwork is eligible. Empty provider fields and skeletons aren't images. */
internal fun orderedArtworkUrls(vararg urls: String?): List<String> =
    urls.mapNotNull { it?.trim()?.takeIf { url -> url.isNotEmpty() && !url.isPlaceholder() } }.distinct()

internal fun MetaPreview.catalogCardArtwork(landscape: Boolean, useCustomLandscape: Boolean): List<String> {
    val customLandscape = landscapePoster.takeIf { useCustomLandscape }
    return if (landscape) {
        val portrait = poster.takeIf { useCustomLandscape || rawPosterUrl.isNullOrBlank() || it == rawPosterUrl }
        orderedArtworkUrls(customLandscape, background, rawPosterUrl, portrait)
    } else {
        orderedArtworkUrls(poster, rawPosterUrl, background, customLandscape)
    }
}
