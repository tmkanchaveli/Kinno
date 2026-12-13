package com.nuvio.tv.core.homecatalogs

import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview

data class HomeCatalogDefinition(
    val id: String,
    val title: String,
    val url: String,
    val type: ContentType,
    val maxItems: Int = 20,
)

// Public source configuration attributed to ProdigyV21/ARVIO, web/lib/defaultCatalogs.json
// at 33e57fdf1f412680ce73f477fa559fb17b3ac33f. Loader implementation is native Kinno code.
val HOME_CATALOGS: List<HomeCatalogDefinition> = listOf(
    HomeCatalogDefinition("trending_movies", "Trending in Movies", "https://mdblist.com/lists/snoak/trending-movies/json", ContentType.MOVIE),
    HomeCatalogDefinition("trending_shows", "Trending in Shows", "https://mdblist.com/lists/snoak/trakt-s-trending-shows/json", ContentType.SERIES),
    HomeCatalogDefinition("trending_anime", "Trending in Anime", "https://mdblist.com/lists/snoak/trending-anime-shows/json", ContentType.SERIES),
    HomeCatalogDefinition("top10_movies", "Top 10 Movies Today", "https://mdblist.com/lists/snoak/top-10-movies-of-the-day/json", ContentType.MOVIE, 10),
    HomeCatalogDefinition("top10_shows", "Top 10 Shows Today", "https://mdblist.com/lists/snoak/top-10-shows-of-the-day/json", ContentType.SERIES, 10),
    HomeCatalogDefinition("just_added", "Just Added", "https://mdblist.com/lists/snoak/latest-movies-digital-release/json", ContentType.MOVIE),
    HomeCatalogDefinition("top_movies_week", "Top Movies This Week", "https://mdblist.com/lists/linaspurinis/top-watched-movies-of-the-week/json", ContentType.MOVIE),
    HomeCatalogDefinition("kdramas", "New in K-Dramas", "https://mdblist.com/lists/snoak/latest-kdrama-shows/json", ContentType.SERIES),
    HomeCatalogDefinition("coming_soon", "Coming Soon", "https://mdblist.com/lists/snoak/upcoming-movies/json", ContentType.MOVIE),
)

data class HomeCatalogShelfResult(
    val items: List<MetaPreview>,
    val failed: Boolean,
    val metadataIncomplete: Boolean = false,
    /** True when the public reference list came from this loader's bounded memory cache. */
    val fromCache: Boolean = false,
    /** Local successful feed retrieval time, not a claim about the provider's chart freshness. */
    val savedAtMillis: Long? = null,
)

internal data class HomeCatalogReference(
    val tmdbId: Int,
    val imdbId: String?,
    val title: String,
    val type: ContentType,
    val year: Int?,
)

internal class HomeCatalogException : Exception("The public catalog could not be loaded.")
internal const val HOME_CATALOG_MAX_BYTES = 256 * 1024
internal const val HOME_CATALOG_MAX_REFERENCES = 250
