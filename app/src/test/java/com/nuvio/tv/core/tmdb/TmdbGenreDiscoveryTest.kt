package com.nuvio.tv.core.tmdb

import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbDiscoverResponse
import com.nuvio.tv.data.remote.api.TmdbDiscoverResult
import com.nuvio.tv.domain.model.ContentType
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response
import java.time.LocalDate

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class TmdbGenreDiscoveryTest {
    private fun item(id: Int) = TmdbDiscoverResult(id, title = "Movie $id", name = "Series $id", posterPath = "/$id.jpg", voteAverage = 8.5, releaseDate = "2020-01-01", firstAirDate = "2020-01-01")

    @Test fun onlyKnownFullReleasedDatesAreEligibleInTheirOwnMediaNamespace() {
        val today = LocalDate.parse("2026-11-15")
        val results = mergeGenrePages(listOf(GenrePage(ContentType.MOVIE, listOf(
            item(1).copy(releaseDate = "2026-11-15"), item(2).copy(releaseDate = "2026-11-16"),
            item(3).copy(releaseDate = null), item(4).copy(releaseDate = "2026"),
            item(5).copy(releaseDate = "2026-02-30"))),
            GenrePage(ContentType.SERIES, listOf(item(6).copy(firstAirDate = "2026-11-16"), item(7)))), today)
        assertEquals(listOf("tmdb:1", "tmdb:7"), results.map { it.id })
    }

    @Test fun typedUnionPreservesBothMediaIdentitiesAndNeverLabelsTmdbVotesAsImdb() {
        val merged = mergeGenrePages(listOf(
            GenrePage(ContentType.MOVIE, listOf(item(1), item(1), item(2).copy(adult = true))),
            GenrePage(ContentType.SERIES, listOf(item(1), item(3).copy(posterPath = null))),
        ))
        assertEquals(listOf(ContentType.MOVIE, ContentType.SERIES), merged.map { it.type })
        assertEquals(listOf("tmdb:1", "tmdb:1"), merged.map { it.id })
        assertTrue(merged.all { it.imdbRating == null })
    }

    @Test fun pairedGenresAreSeparateRequestsAndResultsKeepPerProviderOrder() = runTest {
        val api = mockk<TmdbApi>()
        coEvery { api.discoverMovies(any(), "fr", page = 1, sortBy = "popularity.desc", withGenres = "28", releaseDateLte = any()) } returns
            Response.success(TmdbDiscoverResponse(results = listOf(item(1), item(2)), totalPages = 1))
        coEvery { api.discoverTv(any(), "fr", page = 1, sortBy = "popularity.desc", withGenres = "10759", firstAirDateLte = any()) } returns
            Response.success(TmdbDiscoverResponse(results = listOf(item(3), item(4)), totalPages = 1))
        val result = TmdbGenreDiscovery(api, null, StandardTestDispatcher(testScheduler)).fetch(28, 10759, "fr")
        assertFalse(result.failed)
        assertEquals(listOf("tmdb:1", "tmdb:3", "tmdb:2", "tmdb:4"), result.items.map { it.id })
        coVerify(exactly = 1) { api.discoverMovies(any(), "fr", 1, "popularity.desc", withGenres = "28", releaseDateLte = any()) }
        coVerify(exactly = 1) { api.discoverTv(any(), "fr", 1, "popularity.desc", withGenres = "10759", firstAirDateLte = any()) }
    }

    @Test fun sparseSameGenrePagesFillTwentyWithoutDetailRequestsOrUnrelatedFallback() = runTest {
        val api = mockk<TmdbApi>()
        coEvery { api.discoverMovies(any(), any(), page = any(), sortBy = "popularity.desc", withGenres = "27", releaseDateLte = any()) } coAnswers {
            val page = thirdArg<Int>()
            Response.success(TmdbDiscoverResponse(page = page,
                results = (1..12).map { item((page - 1) * 12 + it) }, totalPages = 8))
        }
        val progress = mutableListOf<List<String>>()
        val result = TmdbGenreDiscovery(api, null, StandardTestDispatcher(testScheduler)).fetch(27, null, "en") {
            progress += it.map { item -> item.id }
        }
        assertEquals(20, result.items.size); assertTrue(result.hasMore)
        assertEquals(12, progress.first().size)
        assertEquals(progress.first(), progress.last().take(12))
        coVerify(exactly = 2) { api.discoverMovies(any(), any(), page = any(), sortBy = "popularity.desc", withGenres = "27", releaseDateLte = any()) }
        coVerify(exactly = 0) { api.discoverTv(any(), any(), page = any(), sortBy = any(), withGenres = any(), firstAirDateLte = any()) }
    }

    @Test fun scanStopsAtThreePagesAndReportsProviderFailureWithoutFalseEmpty() = runTest {
        val api = mockk<TmdbApi>()
        coEvery { api.discoverMovies(any(), any(), page = any(), sortBy = "popularity.desc", withGenres = "53", releaseDateLte = any()) } returns
            Response.success(TmdbDiscoverResponse(results = listOf(item(1).copy(posterPath = null)), totalPages = 99))
        val source = TmdbGenreDiscovery(api, null, StandardTestDispatcher(testScheduler))
        val bounded = source.fetch(53, null, "en")
        assertTrue(bounded.hasMore); assertTrue(bounded.items.isEmpty()); assertFalse(bounded.failed)
        coVerify(exactly = 3) { api.discoverMovies(any(), any(), page = any(), sortBy = "popularity.desc", withGenres = "53", releaseDateLte = any()) }
        coEvery { api.discoverMovies(any(), any(), page = any(), sortBy = "popularity.desc", withGenres = "53", releaseDateLte = any()) } returns
            Response.error(503, "unavailable".toResponseBody())
        assertTrue(source.fetch(53, null, "en").failed)
    }

    @Test fun cancellationPropagatesInsteadOfBecomingAnEmptyGenre() = runTest {
        val api = mockk<TmdbApi>()
        coEvery { api.discoverMovies(any(), any(), page = any(), sortBy = "popularity.desc", withGenres = "27", releaseDateLte = any()) } throws CancellationException()
        try {
            TmdbGenreDiscovery(api, null, StandardTestDispatcher(testScheduler)).fetch(27, null, "en")
            fail("Expected cancellation")
        } catch (_: CancellationException) { }
    }
}
