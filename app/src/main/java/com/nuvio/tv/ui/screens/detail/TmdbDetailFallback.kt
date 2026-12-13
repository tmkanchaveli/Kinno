package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.core.tmdb.TmdbEnrichment
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.PosterShape

/** Standalone TMDB metadata has no IMDb rating; TMDB scores use the separate detail rating state. */
internal fun TmdbEnrichment.toDetailFallbackMeta(
    id: String,
    type: ContentType,
    rawType: String,
    fallbackTitle: String,
    includeTrailers: Boolean,
): Meta = Meta(
    id = id,
    type = type,
    rawType = rawType,
    name = localizedTitle ?: originalTitle ?: fallbackTitle,
    poster = poster,
    posterShape = PosterShape.POSTER,
    background = backdrop,
    logo = logo,
    description = description,
    releaseInfo = releaseInfo,
    status = status,
    imdbRating = null,
    genres = genres,
    runtime = runtimeMinutes?.toString(),
    director = director,
    writer = writer,
    cast = castMembers.map { it.name },
    castMembers = castMembers,
    videos = emptyList(),
    productionCompanies = productionCompanies,
    networks = networks,
    ageRating = ageRating,
    country = countries?.joinToString(", "),
    awards = null,
    language = language,
    links = emptyList(),
    // The synthetic fallback must obey the same trailer preference as the enrichment merge.
    trailers = if (includeTrailers) trailers else emptyList(),
)
