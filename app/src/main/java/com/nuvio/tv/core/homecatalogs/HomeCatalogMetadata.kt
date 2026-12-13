package com.nuvio.tv.core.homecatalogs

import com.nuvio.tv.core.tmdb.TMDB_REQUEST_KEY
import com.nuvio.tv.core.tmdb.TmdbApiKeyStore
import com.nuvio.tv.core.tmdb.withTmdbConfiguration
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers

internal data class HomeCatalogConfiguration(val revision: Long, val configured: Boolean)
internal data class HomeCatalogMetadata(
    val title: String?, val poster: String?, val background: String?, val description: String?,
    val released: String?, val genres: List<String>, val runtime: String?, val language: String?,
)

internal interface HomeCatalogMetadataSource {
    fun configuration(): HomeCatalogConfiguration
    fun onInvalidated(listener: () -> Unit) {}
    suspend fun get(reference: HomeCatalogReference, language: String, revision: Long): HomeCatalogMetadata?
}

/** Exactly one details request per title; no images/credits/videos/external-ID fan-out. */
internal class TmdbHomeCatalogMetadata(private val api: TmdbApi, private val keys: TmdbApiKeyStore) : HomeCatalogMetadataSource {
    override fun configuration(): HomeCatalogConfiguration = keys.snapshot().let {
        HomeCatalogConfiguration(it.revision, it.key.isNotEmpty())
    }
    override fun onInvalidated(listener: () -> Unit) = keys.addInvalidationListener(listener)
    override suspend fun get(reference: HomeCatalogReference, language: String, revision: Long): HomeCatalogMetadata? =
        withTmdbConfiguration(keys, Dispatchers.IO) {
            val configuration = configuration()
            if (configuration.revision != revision) throw CancellationException("TMDB configuration changed")
            if (!configuration.configured) return@withTmdbConfiguration null
            val response = if (reference.type == ContentType.MOVIE) {
                api.getMovieDetails(reference.tmdbId, TMDB_REQUEST_KEY, language)
            } else api.getTvDetails(reference.tmdbId, TMDB_REQUEST_KEY, language)
            if (!response.isSuccessful) return@withTmdbConfiguration null
            val details = response.body()?.takeIf { it.id == reference.tmdbId } ?: return@withTmdbConfiguration null
            HomeCatalogMetadata(
                title = (details.title ?: details.name)?.trim()?.takeIf { it.isNotBlank() }?.take(512),
                poster = image(details.posterPath, "w500"), background = image(details.backdropPath, "w1280"),
                description = details.overview?.takeIf { it.isNotBlank() }?.take(4096),
                released = (details.releaseDate ?: details.firstAirDate)?.let { runCatching { LocalDate.parse(it).toString() }.getOrNull() },
                genres = details.genres.orEmpty().mapNotNull { it.name?.takeIf(String::isNotBlank)?.take(128) }.take(16),
                runtime = (details.runtime ?: details.episodeRunTime?.firstOrNull())?.takeIf { it in 1..10000 }?.toString(),
                language = details.originalLanguage?.take(32),
            )
        }

    private fun image(path: String?, size: String): String? = path
        ?.takeIf { it.length <= 256 && it.matches(Regex("/[A-Za-z0-9_.-]+")) }
        ?.let { "https://image.tmdb.org/t/p/$size$it" }
}

internal fun HomeCatalogReference.preview(metadata: HomeCatalogMetadata? = null): MetaPreview = MetaPreview(
    id = imdbId ?: "tmdb:$tmdbId", type = type, name = metadata?.title ?: title,
    poster = metadata?.poster, posterShape = PosterShape.POSTER, background = metadata?.background,
    logo = null, description = metadata?.description, releaseInfo = metadata?.released?.take(4) ?: year?.toString(),
    imdbRating = null, genres = metadata?.genres.orEmpty(), runtime = metadata?.runtime,
    language = metadata?.language, released = metadata?.released, imdbId = imdbId,
)
