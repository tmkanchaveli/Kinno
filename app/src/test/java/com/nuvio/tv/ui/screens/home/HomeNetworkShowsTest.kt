package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.core.tmdb.TmdbEntityRailPageResult
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class HomeNetworkShowsTest {
    private fun item(id: String) = MetaPreview(id, ContentType.SERIES, name = id, poster = null,
        posterShape = PosterShape.POSTER, background = null, logo = null, description = null,
        releaseInfo = null, imdbRating = null, genres = emptyList(), released = "2020-01-01")
    private val empty = TmdbEntityRailPageResult(emptyList(), false)

    @Test fun fullWeeklyShelfKeepsPriorityAndProgressWithoutRequestingPopular() = runTest {
        val weekly = TmdbEntityRailPageResult((1..20).map { item("weekly-$it") }, false)
        var progress: List<MetaPreview> = emptyList()
        val result = fetchHomeNetworkShows(213, "en-US", { progress = it },
            fetchWeekly = { id, language, publish ->
                assertEquals(213, id); assertEquals("en-US", language)
                publish(weekly.items); weekly
            }, fetchPopular = { _, _ -> error("Weekly shows must keep priority") })
        assertEquals(weekly, result)
        assertEquals(weekly.items, progress)
    }

    @Test fun oneWeeklyShowIsFilledWithSameNetworkPopularShowsInOrder() = runTest {
        val weekly = TmdbEntityRailPageResult(listOf(item("weekly")), false)
        var progress: List<MetaPreview> = emptyList()
        var calls = 0
        val result = fetchHomeNetworkShows(453, "fr-FR", { progress = it }, { _, _, _ -> weekly },
            fetchPopular = { id, language ->
                calls++
                assertEquals(453, id); assertEquals("fr-FR", language)
                assertEquals(weekly.items, progress)
                TmdbEntityRailPageResult(listOf(item("weekly")) + (1..25).map { item("popular-$it") }, true)
            })
        assertEquals(1, calls)
        assertEquals(listOf("weekly") + (1..19).map { "popular-$it" }, result.items.map { it.id })
        assertFalse(result.failed)
    }

    @Test fun overlapAndDuplicateItemsKeepTheFirstTypedIdentityAndWeeklyOrder() = runTest {
        val weekly = TmdbEntityRailPageResult(listOf(item("b"), item("a"), item("b")), false)
        val movie = item("a").copy(type = ContentType.MOVIE)
        val popular = TmdbEntityRailPageResult(listOf(item("a"), item("c"), item("c"), movie), false)
        val result = fetchHomeNetworkShows(453, "en", {}, { _, _, _ -> weekly }, { _, _ -> popular })
        assertEquals(listOf(item("b"), item("a"), item("c"), movie), result.items)
    }

    @Test fun emptyPopularPageKeepsVerifiedWeeklyShows() = runTest {
        val weekly = TmdbEntityRailPageResult(listOf(item("weekly")), false)
        val result = fetchHomeNetworkShows(453, "en", {}, { _, _, _ -> weekly }, { _, _ -> empty })
        assertEquals(weekly, result)
    }

    @Test fun popularFailureOrExceptionKeepsWeeklyShowsAndRemainsRetryable() = runTest {
        val weekly = TmdbEntityRailPageResult(listOf(item("weekly")), false)
        for (throws in listOf(false, true)) {
            val result = fetchHomeNetworkShows(453, "en", {}, { _, _, _ -> weekly },
                fetchPopular = { _, _ ->
                    if (throws) error("synthetic offline") else empty.copy(failed = true)
                })
            assertEquals(weekly.items, result.items)
            assertTrue(result.failed)
        }
    }

    @Test fun completedEmptyWeeklyLookupRequestsPopularForTheSameNetworkAndLanguage() = runTest {
        val popular = TmdbEntityRailPageResult(listOf(item("popular")), true)
        var calls = 0
        val result = fetchHomeNetworkShows(56, "fr-FR", {}, { _, _, _ -> empty },
            fetchPopular = { id, language ->
                calls++
                assertEquals(56, id); assertEquals("fr-FR", language)
                popular
            })
        assertEquals(1, calls)
        assertEquals(popular, result)
    }

    @Test fun failedWeeklyResultsNeverBecomePopularWhetherEmptyOrPartiallyVerified() = runTest {
        for (items in listOf(emptyList(), listOf(item("verified")))) {
            val incomplete = TmdbEntityRailPageResult(items, false, failed = true)
            val result = fetchHomeNetworkShows(13, "en", {}, { _, _, _ -> incomplete },
                fetchPopular = { _, _ -> error("Incomplete verification is not an empty success") })
            assertEquals(incomplete, result)
        }
    }

    @Test fun popularFailureRetainsItsErrorInsteadOfBecomingAnEmptySuccess() = runTest {
        val failed = empty.copy(failed = true)
        val result = fetchHomeNetworkShows(56, "en", {}, { _, _, _ -> empty }, { _, _ -> failed })
        assertEquals(failed, result)
        assertTrue(result.failed)
    }

    @Test fun cancellationAtTheWeeklyBoundaryPreventsTheFallbackRequest() = runTest {
        var popularCalls = 0
        val job = launch {
            fetchHomeNetworkShows(56, "en", {},
                fetchWeekly = { _, _, _ -> currentCoroutineContext().cancel(); empty },
                fetchPopular = { _, _ -> popularCalls++; empty })
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(0, popularCalls)
    }

    @Test fun cancellationDuringPopularFetchPropagatesToTheTabRequest() = runTest {
        val failure = runCatching {
            fetchHomeNetworkShows(56, "en", {}, { _, _, _ -> empty },
                fetchPopular = { _, _ -> throw CancellationException("Synthetic cancellation") })
        }.exceptionOrNull()
        assertTrue(failure is CancellationException)
    }

    @Test fun futureAndUnknownWeeklyShowsAreRemovedBeforePopularFillAndProgress() = runTest {
        val future = item("future").copy(released = "2030-01-02")
        val unknown = item("unknown").copy(released = null, releaseInfo = "2020")
        val weekly = TmdbEntityRailPageResult(listOf(future, unknown, item("aired")), false)
        val progress = mutableListOf<List<String>>()
        val result = fetchHomeNetworkShows(49, "en", { progress += it.map { preview -> preview.id } },
            fetchWeekly = { _, _, publish -> publish(weekly.items); weekly },
            fetchPopular = { _, _ -> TmdbEntityRailPageResult(listOf(future, unknown) + (1..20).map { item("popular-$it") }, true) },
            today = "2030-01-01")
        assertEquals(listOf("aired") + (1..19).map { "popular-$it" }, result.items.map { it.id })
        assertTrue(progress.all { it == listOf("aired") })
    }
}
