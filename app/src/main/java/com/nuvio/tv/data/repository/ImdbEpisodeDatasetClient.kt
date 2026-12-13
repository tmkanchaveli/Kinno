package com.nuvio.tv.data.repository

import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Small per-series shards generated from IMDb's official non-commercial datasets. */
@Singleton
class ImdbEpisodeDatasetClient internal constructor(
    client: OkHttpClient,
    moshi: Moshi,
    private val baseUrl: HttpUrl,
) {
    @Inject constructor(client: OkHttpClient, moshi: Moshi) : this(client, moshi,
        "https://raw.githubusercontent.com/ya0903/imdb-episode-dataset/main/data/shows/".toHttpUrl())

    private val client = client.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()
    private val adapter = moshi.adapter(ImdbDatasetShow::class.java)

    /** Called only by the repository's bounded IO worker. No bulk index or arbitrary URL fetch. */
    fun fetch(imdbId: String): Map<Pair<Int, Int>, Double> {
        require(IMDB_ID.matches(imdbId))
        val request = Request.Builder().url(baseUrl.newBuilder().addPathSegment("$imdbId.json").build())
            .header("Accept", "application/json").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return emptyMap()
            val body = response.body ?: return emptyMap()
            if (body.contentLength() > MAX_BYTES) throw IOException("Episode ratings response exceeds limit")
            // peekBody also bounds a chunked/unknown-length response before JSON allocation.
            val bounded = response.peekBody(MAX_BYTES + 1)
            if (bounded.contentLength() > MAX_BYTES) throw IOException("Episode ratings response exceeds limit")
            val show = adapter.fromJson(bounded.string()) ?: return emptyMap()
            if (show.id != imdbId) return emptyMap()
            return buildMap {
                show.seasons.forEach { (seasonKey, episodes) ->
                    val season = seasonKey.toIntOrNull()?.takeIf { it in 0..1000 } ?: return@forEach
                    episodes.forEach episode@{ (episodeKey, value) ->
                        val episode = episodeKey.toIntOrNull()?.takeIf { it in 1..100_000 } ?: return@episode
                        val rating = value.r?.takeIf { it.isFinite() && it in 1.0..10.0 } ?: return@episode
                        if ((value.v ?: 0) < 10) return@episode
                        put(season to episode, rating)
                    }
                }
            }
        }
    }

    companion object {
        internal val IMDB_ID = Regex("tt[0-9]{5,12}")
        private const val MAX_BYTES = 512L * 1024L
    }
}

@JsonClass(generateAdapter = true)
internal data class ImdbDatasetShow(
    val id: String? = null,
    val seasons: Map<String, Map<String, ImdbDatasetEpisode>> = emptyMap(),
)

@JsonClass(generateAdapter = true)
internal data class ImdbDatasetEpisode(val r: Double? = null, val v: Long? = null)
