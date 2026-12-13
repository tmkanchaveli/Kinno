package com.nuvio.tv.core.tmdb

import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbDiscoverResult
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import javax.inject.Inject
import javax.inject.Singleton
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Separate movie/TV namespaces; a pair never becomes an AND filter in one request. */
@Singleton
class TmdbGenreDiscovery internal constructor(
    private val api: TmdbApi,
    private val keys: TmdbApiKeyStore?,
    private val dispatcher: CoroutineDispatcher,
) {
    @Inject constructor(api: TmdbApi, keys: TmdbApiKeyStore) : this(api, keys, Dispatchers.IO)
    private val permits = Semaphore(2)

    /** One lazy browse page; retains all typed results, so continuation cannot skip preview overflow. */
    suspend fun fetchPage(movieGenreId: Int?, tvGenreId: Int?, language: String, page: Int): TmdbEntityRailPageResult =
        withTmdbConfiguration(keys, dispatcher) {
            require(page in 1..500)
            val today = LocalDate.now()
            val pages = loadPages(listOfNotNull(
                movieGenreId?.let { ContentType.MOVIE to it }, tvGenreId?.let { ContentType.SERIES to it }),
                language, page, today)
            TmdbEntityRailPageResult(mergeGenrePages(pages, today),
                hasMore = page < 500 && pages.any { it.hasMore }, failed = pages.any { it.failed })
        }

    suspend fun fetch(movieGenreId: Int?, tvGenreId: Int?, language: String,
        onProgress: (List<MetaPreview>) -> Unit = {},
    ): TmdbEntityRailPageResult =
        withTmdbConfiguration(keys, dispatcher) {
            val kinds = listOfNotNull(
                movieGenreId?.takeIf { it > 0 }?.let { ContentType.MOVIE to it },
                tvGenreId?.takeIf { it > 0 }?.let { ContentType.SERIES to it },
            )
            val collected = mutableListOf<MetaPreview>()
            val seen = mutableSetOf<Pair<ContentType, String>>()
            val exhausted = mutableSetOf<ContentType>()
            var failed = false
            var hasMore = false
            val today = LocalDate.now()
            for (page in 1..3) {
            val pages = loadPages(kinds.filterNot { it.first in exhausted }, language, page, today)
            pages.filter { !it.failed && !it.hasMore }.forEach { exhausted += it.type }
            val merged = mergeGenrePages(pages, today)
            val remaining = 20 - collected.size
            val newItems = merged.filter { (it.type to it.id) !in seen }
            merged.forEach { if (seen.add(it.type to it.id) && collected.size < 20) collected += it }
            failed = failed || pages.any { it.failed }
            hasMore = pages.any { it.hasMore } || newItems.size > remaining
            if (collected.size >= 6) onProgress(collected.toList())
            if (collected.size >= 20 || failed || !hasMore) break
            }
            TmdbEntityRailPageResult(
                items = collected.toList(), hasMore = hasMore, failed = failed,
            )
        }

    private suspend fun loadPages(kinds: List<Pair<ContentType, Int>>, language: String, page: Int, today: LocalDate) =
        coroutineScope {
            kinds.map { (type, id) -> async {
                permits.withPermit {
                    try {
                        val response = if (type == ContentType.MOVIE) api.discoverMovies(
                            TMDB_REQUEST_KEY, language, page = page, sortBy = "popularity.desc", withGenres = id.toString(),
                            releaseDateLte = today.toString(),
                        ) else api.discoverTv(
                            TMDB_REQUEST_KEY, language, page = page, sortBy = "popularity.desc", withGenres = id.toString(),
                            firstAirDateLte = today.toString(),
                        )
                        check(response.isSuccessful)
                        val body = checkNotNull(response.body())
                        GenrePage(type, body.results.orEmpty(), hasMore = page < (body.totalPages ?: page))
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { GenrePage(type, emptyList(), failed = true) }
                }
            } }.awaitAll()
        }
}

internal data class GenrePage(val type: ContentType, val items: List<TmdbDiscoverResult>,
    val failed: Boolean = false, val hasMore: Boolean = false)

internal fun mergeGenrePages(pages: List<GenrePage>, today: LocalDate = LocalDate.now()): List<MetaPreview> =
    (0 until (pages.maxOfOrNull { it.items.size } ?: 0))
    .flatMap { index -> pages.mapNotNull { page -> page.items.getOrNull(index)?.let { page.type to it } } }
    .filter { (_, item) -> item.id > 0 && !item.adult }
    .filter { (type, item) ->
        val date = if (type == ContentType.MOVIE) item.releaseDate else item.firstAirDate
        runCatching { LocalDate.parse(date) }.getOrNull()?.let { !it.isAfter(today) } == true
    }
    .distinctBy { (type, item) -> type to item.id }
    .mapNotNull { (type, item) ->
        val title = (if (type == ContentType.MOVIE) item.title ?: item.originalTitle else item.name ?: item.originalName)
            ?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        val posterPath = item.posterPath?.takeIf { it.startsWith('/') } ?: return@mapNotNull null
        MetaPreview(id = "tmdb:${item.id}", type = type, name = title,
            poster = "https://image.tmdb.org/t/p/w500$posterPath", posterShape = PosterShape.POSTER,
            background = item.backdropPath?.takeIf { it.startsWith('/') }?.let { "https://image.tmdb.org/t/p/w1280$it" },
            logo = null,
            description = item.overview?.takeIf { it.isNotBlank() },
            releaseInfo = (if (type == ContentType.MOVIE) item.releaseDate else item.firstAirDate)?.take(4),
            // Discovery votes are TMDB votes; card badges explicitly say IMDb.
            imdbRating = null, genres = emptyList())
    }
