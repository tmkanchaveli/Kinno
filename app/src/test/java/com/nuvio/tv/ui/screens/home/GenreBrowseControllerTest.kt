package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.core.tmdb.TmdbEntityRailPageResult
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.ui.screens.catalogItemIsWatched
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class GenreBrowseControllerTest {
    private fun context(profile: Int = 1) = HomeGenreContext(profile, "en", 1, true, true)
    private fun item(id: Int, type: ContentType = ContentType.MOVIE) = MetaPreview("tmdb:$id", type,
        name = "$id", poster = null, posterShape = PosterShape.POSTER, background = null, logo = null,
        description = null, releaseInfo = null, imdbRating = null, genres = emptyList())

    @Test fun watchedBadgeOnLaterGenrePagesUsesTheCurrentProfilesTypedIds() = runTest {
        val controller = GenreBrowseController(this, HOME_GENRES.first()) { _, _, page ->
            TmdbEntityRailPageResult(listOf(item(page), item(page, ContentType.SERIES)), hasMore = page < 2)
        }
        controller.configure(context()); runCurrent()
        controller.loadMore(); runCurrent()
        val (movie, series) = controller.state.value.row.items.takeLast(2)
        val movies = setOf("tmdb:2")
        assertTrue(catalogItemIsWatched(movie, movies, emptySet()))
        assertFalse(catalogItemIsWatched(series, movies, emptySet()))
        assertTrue(catalogItemIsWatched(series, emptySet(), setOf("tmdb:2")))
        assertFalse(catalogItemIsWatched(movie, emptySet(), emptySet()))
    }

    @Test fun backdropUsesFirstAvailableWideArtworkAndStaysStableWhenMoreTitlesAppend() {
        val posterOnly = item(1).copy(poster = "poster", background = " ", landscapePoster = "")
        val landscapeOnly = item(2).copy(landscapePoster = "wide")
        val hasBoth = item(3).copy(background = "background", landscapePoster = "second-wide")

        assertNull(genreBackdropUrl(emptyList()))
        assertNull(genreBackdropUrl(listOf(posterOnly)))
        assertEquals("wide", genreBackdropUrl(listOf(posterOnly, landscapeOnly)))
        assertEquals("wide", genreBackdropUrl(listOf(posterOnly, landscapeOnly, hasBoth)))
        assertEquals("background", genreBackdropUrl(listOf(hasBoth, landscapeOnly)))
    }

    @Test fun pagesAppendTypedItemsAndDoNotLoadTheEntireCatalogEagerly() = runTest {
        val pages = mutableListOf<Int>()
        val controller = GenreBrowseController(this, HOME_GENRES.first()) { _, _, page ->
            pages += page
            TmdbEntityRailPageResult(listOf(item(page), item(page, ContentType.SERIES)), hasMore = page < 2)
        }
        controller.configure(context()); runCurrent()
        assertEquals(listOf(1), pages); assertEquals(2, controller.state.value.row.items.size)
        controller.loadMore(); controller.loadMore(); runCurrent()
        assertEquals(listOf(1, 2), pages); assertEquals(4, controller.state.value.row.items.size)
        controller.loadMore(); runCurrent(); assertEquals(listOf(1, 2), pages)
    }

    @Test fun partialFailureKeepsItemsButRetriesSamePageWithoutDuplicateIdentities() = runTest {
        var calls = 0
        val pages = mutableListOf<Int>()
        val controller = GenreBrowseController(this, HOME_GENRES.first()) { _, _, page ->
            pages += page
            TmdbEntityRailPageResult(listOf(item(1)), hasMore = false, failed = ++calls == 1)
        }
        controller.configure(context()); runCurrent()
        assertTrue(controller.state.value.failed); assertEquals(1, controller.state.value.row.items.size)
        controller.loadMore(); runCurrent(); assertEquals(1, calls)
        controller.retry(); runCurrent()
        assertEquals(listOf(1, 1), pages); assertFalse(controller.state.value.failed)
        assertEquals(1, controller.state.value.row.items.size)
    }

    @Test fun profileChangeClearsOldRowsAndRejectsLateNonCooperativePublication() = runTest {
        val old = CompletableDeferred<TmdbEntityRailPageResult>()
        var calls = 0
        val controller = GenreBrowseController(this, HOME_GENRES.first()) { _, _, _ ->
            if (++calls == 1) withContext(NonCancellable) { old.await() }
            else TmdbEntityRailPageResult(listOf(item(2)), false)
        }
        controller.configure(context()); runCurrent(); controller.configure(context(2))
        assertTrue(controller.state.value.row.items.isEmpty()); runCurrent()
        old.complete(TmdbEntityRailPageResult(listOf(item(1)), false)); runCurrent()
        assertEquals(2, controller.state.value.profileId)
        assertEquals("tmdb:2", controller.state.value.row.items.single().id)
    }

    @Test fun sparsePagesStopAfterThreeAndExposeFurtherContinuation() = runTest {
        var calls = 0
        val controller = GenreBrowseController(this, HOME_GENRES.first()) { _, _, _ ->
            calls++; TmdbEntityRailPageResult(emptyList(), true)
        }
        controller.configure(context()); runCurrent()
        assertEquals(3, calls); assertTrue(controller.state.value.row.hasMore)
        assertFalse(controller.state.value.row.isLoading)
    }
}
