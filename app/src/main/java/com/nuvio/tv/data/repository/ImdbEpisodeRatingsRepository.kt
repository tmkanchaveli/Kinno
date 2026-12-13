package com.nuvio.tv.data.repository

import android.util.Log
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.data.remote.api.ImdbTapframeApi
import com.nuvio.tv.data.remote.api.SeriesGraphApi
import com.nuvio.tv.data.remote.api.SeriesGraphSeasonRatingsDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ImdbEpisodeRatingsRepository internal constructor(
    private val imdbTapframeApi: ImdbTapframeApi,
    private val seriesGraphApi: SeriesGraphApi,
    private val dataset: ImdbEpisodeDatasetClient,
    private val scope: CoroutineScope,
    private val nowMs: () -> Long,
    private val customImdbConfigured: Boolean,
    private val customGraphConfigured: Boolean,
) {
    @Inject constructor(imdbTapframeApi: ImdbTapframeApi, seriesGraphApi: SeriesGraphApi,
        dataset: ImdbEpisodeDatasetClient) : this(imdbTapframeApi, seriesGraphApi, dataset,
        CoroutineScope(SupervisorJob() + Dispatchers.IO), System::currentTimeMillis,
        BuildConfig.IMDB_TAPFRAME_API_BASE_URL.isNotBlank(), BuildConfig.IMDB_RATINGS_API_BASE_URL.isNotBlank())

    private data class CacheEntry(val ratings: Map<Pair<Int, Int>, Double>, val expiresAtMs: Long)
    private val cache = LinkedHashMap<String, CacheEntry>(16, 0.75f, true)
    private val inFlight = mutableMapOf<String, Deferred<Map<Pair<Int, Int>, Double>>>()
    private val lock = Mutex()
    private val workers = Semaphore(2)

    suspend fun getEpisodeRatings(imdbId: String?, tmdbId: Int?): Map<Pair<Int, Int>, Double> {
        val imdb = imdbId?.trim()?.substringBefore(':')?.lowercase(Locale.ROOT)
            ?.takeIf { ImdbEpisodeDatasetClient.IMDB_ID.matches(it) }
        val tmdb = tmdbId?.takeIf { it > 0 }
        if (imdb == null && tmdb == null) return emptyMap()
        val key = imdb?.let { "imdb:$it" } ?: "tmdb:$tmdb"
        val deferred = lock.withLock {
            cache[key]?.let { entry ->
                if (entry.expiresAtMs > nowMs()) return entry.ratings
                cache.remove(key)
            }
            inFlight[key] ?: run {
                // Bound queued work as well as the two concurrent network requests.
                if (inFlight.size >= 16) return emptyMap()
                scope.async {
                try {
                    val ratings = workers.withPermit { fetch(imdb, tmdb) }
                    lock.withLock {
                        cache[key] = CacheEntry(ratings, nowMs() + if (ratings.isEmpty()) 90_000L else 6 * 60 * 60_000L)
                        while (cache.size > 64 || cache.values.sumOf { it.ratings.size } > 50_000) {
                            cache.remove(cache.keys.first())
                        }
                    }
                    ratings
                } finally {
                    withContext(NonCancellable) { lock.withLock { inFlight.remove(key) } }
                }
            }.also { inFlight[key] = it }
            }
        }
        return deferred.await()
    }

    private suspend fun fetch(imdb: String?, tmdb: Int?): Map<Pair<Int, Int>, Double> {
        if (imdb != null && customImdbConfigured) {
            val configured = safely {
                val response = imdbTapframeApi.getSeasonRatings(imdb)
                if (response.isSuccessful) toRatingsMap(response.body().orEmpty()) else emptyMap()
            }
            if (configured.isNotEmpty()) return configured
        }
        if (imdb != null) {
            val verified = safely { dataset.fetch(imdb) }
            if (verified.isNotEmpty()) return verified
        }
        // A user-configured IMDb service remains supported; never call localhost placeholders.
        if (tmdb != null && customGraphConfigured) return safely {
            val response = seriesGraphApi.getSeasonRatings(tmdb)
            if (response.isSuccessful) toRatingsMap(response.body().orEmpty()) else emptyMap()
        }
        return emptyMap()
    }

    private suspend fun safely(block: suspend () -> Map<Pair<Int, Int>, Double>): Map<Pair<Int, Int>, Double> = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        Log.w("ImdbEpisodeRatingsRepo", "Episode ratings source unavailable")
        emptyMap()
    }

    private fun toRatingsMap(payload: List<SeriesGraphSeasonRatingsDto>): Map<Pair<Int, Int>, Double> = buildMap {
        payload.forEach { season ->
            season.episodes.orEmpty().forEach episode@{ value ->
                val s = value.seasonNumber?.takeIf { it >= 0 } ?: return@episode
                val e = value.episodeNumber?.takeIf { it > 0 } ?: return@episode
                val rating = value.voteAverage?.takeIf { it.isFinite() && it in 1.0..10.0 } ?: return@episode
                put(s to e, rating)
            }
        }
    }
}
