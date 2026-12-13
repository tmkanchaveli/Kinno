package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.core.tmdb.TmdbEntityRailPageResult
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class HomeGenreRailControllerTest {
    private fun context(profile: Int = 1, revision: Long = 1, configured: Boolean = true, language: String = "en") =
        HomeGenreContext(profile, language, revision, ready = true, configured = configured)
    private fun item(id: String) = MetaPreview(id, ContentType.MOVIE, name = id, poster = null,
        posterShape = PosterShape.POSTER, background = null, logo = null, description = null,
        releaseInfo = null, imdbRating = null, genres = emptyList())
    private fun page(id: String) = TmdbEntityRailPageResult(listOf(item(id)), hasMore = true)

    @Test fun focusKeepsCurrentCatalogUntilQuietIncludingCacheHits() = runTest {
        val fetched = mutableListOf<Int>()
        val controller = HomeGenreRailController(this) { genre, _, _ -> fetched += genre.id; page("${genre.id}") }
        controller.configure(context()); controller.setVisible(true); runCurrent()
        controller.focusSelect(12); runCurrent()
        assertEquals(28, controller.state.value.genre.id)
        assertEquals("28", controller.state.value.items.single().id)
        advanceTimeBy(80); controller.focusSelect(35); runCurrent()
        advanceTimeBy(199); runCurrent(); assertEquals(listOf(28), fetched)
        advanceTimeBy(1); runCurrent(); assertEquals(listOf(28, 35), fetched)
        controller.focusSelect(28); runCurrent()
        assertEquals("35", controller.state.value.items.single().id)
        advanceTimeBy(200); runCurrent()
        assertEquals("28", controller.state.value.items.single().id)
        controller.focusSelect(28); runCurrent(); assertEquals(listOf(28, 35), fetched)
    }

    @Test fun explicitActivationBypassesPendingFocusDelayOnce() = runTest {
        val fetched = mutableListOf<Int>()
        val controller = HomeGenreRailController(this) { genre, _, _ -> fetched += genre.id; page("${genre.id}") }
        controller.configure(context()); controller.setVisible(true); runCurrent()
        controller.focusSelect(35); controller.select(35); runCurrent()
        assertEquals(listOf(28, 35), fetched)
        advanceTimeBy(200); runCurrent(); assertEquals(listOf(28, 35), fetched)
    }

    @Test fun browseReturnRequestSurvivesHiddenRowAndIsConsumedOnlyByItsExactToken() = runTest {
        val controller = HomeGenreRailController(this) { genre, _, _ -> page("genre-${genre.id}") }
        controller.configure(context()); controller.setVisible(true); controller.select(35); runCurrent()
        controller.setVisible(false)
        controller.requestReturnFocus()
        val request = controller.state.value.returnFocusRequest
        assertTrue(request > 0L)
        controller.setVisible(true); runCurrent()
        assertEquals(35, controller.state.value.genre.id)
        assertEquals("genre-35", controller.state.value.items.single().id)
        assertEquals(request, controller.state.value.returnFocusRequest)
        controller.consumeReturnFocus(request + 1)
        assertEquals(request, controller.state.value.returnFocusRequest)
        controller.consumeReturnFocus(request)
        assertEquals(0L, controller.state.value.returnFocusRequest)
    }

    @Test fun profileChangeClearsReturnRequestAndOldCompletionCannotConsumeNewProfileRequest() = runTest {
        val controller = HomeGenreRailController(this) { _, _, _ -> page("fixture") }
        controller.configure(context()); controller.requestReturnFocus()
        val previous = controller.state.value.returnFocusRequest
        controller.configure(context(profile = 2))
        assertEquals(0L, controller.state.value.returnFocusRequest)
        controller.requestReturnFocus()
        val current = controller.state.value.returnFocusRequest
        assertTrue(current > previous)
        controller.consumeReturnFocus(previous)
        assertEquals(current, controller.state.value.returnFocusRequest)
        controller.configure(context(profile = 2).copy(ready = false))
        controller.requestReturnFocus()
        assertEquals(0L, controller.state.value.returnFocusRequest)
    }

    @Test fun configuredGenreDoesNotLoadUntilVisibleAndMissingKeyRemainsSetup() = runTest {
        var calls = 0
        val controller = HomeGenreRailController(this) { _, _, _ -> calls++; page("one") }
        controller.configure(context()); runCurrent(); assertEquals(0, calls)
        controller.setVisible(true); runCurrent(); assertEquals(1, calls)
        controller.configure(context(revision = 2, configured = false)); runCurrent()
        assertEquals(HomeGenrePhase.SETUP, controller.state.value.phase)
        assertTrue(controller.state.value.items.isEmpty()); assertEquals(1, calls)
    }

    @Test fun staleNonCooperativeGenreAndProgressCannotPublishAfterSwitch() = runTest {
        val old = CompletableDeferred<TmdbEntityRailPageResult>()
        lateinit var oldProgress: (List<MetaPreview>) -> Unit
        val controller = HomeGenreRailController(this) { genre, _, progress ->
            if (genre.id == 28) { oldProgress = progress; withContext(NonCancellable) { old.await() } }
            else page("comedy")
        }
        controller.configure(context()); controller.setVisible(true); runCurrent()
        controller.select(35); runCurrent()
        oldProgress(listOf(item("old-progress"))); old.complete(page("old-result")); runCurrent()
        assertEquals(35, controller.state.value.genre.id)
        assertEquals("comedy", controller.state.value.items.single().id)
    }

    @Test fun leavingViewportCancelsRequestAndReturningStartsItAgain() = runTest {
        val first = CompletableDeferred<TmdbEntityRailPageResult>()
        var calls = 0
        val controller = HomeGenreRailController(this) { _, _, _ ->
            if (++calls == 1) first.await() else page("visible")
        }
        controller.configure(context()); controller.setVisible(true); runCurrent()
        controller.setVisible(false); first.complete(page("offscreen")); runCurrent()
        assertTrue(controller.state.value.items.isEmpty())
        controller.setVisible(true); runCurrent()
        assertEquals(2, calls); assertEquals("visible", controller.state.value.items.single().id)
    }

    @Test fun profileSelectionsAndPositionsAreIsolatedAndOldItemsClearImmediately() = runTest {
        val controller = HomeGenreRailController(this) { genre, _, _ -> page("genre-${genre.id}") }
        controller.configure(context()); controller.setVisible(true); controller.select(53); runCurrent()
        controller.rememberPosition(1, 53, HomeNetworkPosition(8, 12, 9))
        controller.configure(context(profile = 2))
        assertTrue(controller.state.value.items.isEmpty()); assertEquals(28, controller.state.value.genre.id)
        assertEquals(HomeNetworkPosition(), controller.position(53)); runCurrent()
        controller.configure(context()); runCurrent()
        assertEquals(53, controller.state.value.genre.id)
        assertEquals(HomeNetworkPosition(8, 12, 9), controller.position(53))
    }

    @Test fun oneHourCacheExpiresAndLanguageOrKeyRevisionNeverReuseOldResults() = runTest {
        var clock = 0L; var calls = 0
        val controller = HomeGenreRailController(this, nowMillis = { clock }) { _, language, _ -> page("$language-${++calls}") }
        controller.configure(context()); controller.setVisible(true); runCurrent()
        controller.setVisible(false); clock = 3_599_999; controller.setVisible(true); runCurrent()
        assertEquals(1, calls)
        controller.setVisible(false); clock++; controller.setVisible(true); runCurrent(); assertEquals(2, calls)
        controller.configure(context(language = "fr")); runCurrent(); assertEquals(3, calls)
        controller.configure(context(language = "fr", revision = 2)); runCurrent(); assertEquals(4, calls)
    }

    @Test fun partialFailureRemainsRetryableAndLateProgressCannotReplaceTerminalResult() = runTest {
        val result = CompletableDeferred<TmdbEntityRailPageResult>()
        lateinit var progress: (List<MetaPreview>) -> Unit
        val controller = HomeGenreRailController(this) { _, _, callback -> progress = callback; result.await() }
        controller.configure(context()); controller.setVisible(true); runCurrent()
        progress(listOf(item("verified"))); runCurrent()
        assertEquals(HomeGenrePhase.LOADING, controller.state.value.phase)
        assertEquals("verified", controller.state.value.items.single().id)
        result.complete(TmdbEntityRailPageResult(listOf(item("verified")), false, failed = true)); runCurrent()
        progress(listOf(item("late"))); runCurrent()
        assertEquals(HomeGenrePhase.ERROR, controller.state.value.phase)
        assertEquals("verified", controller.state.value.items.single().id)
    }

    @Test fun donorGenrePairsUseSeparateMovieAndTvNamespaces() {
        assertEquals(listOf(28 to 10759, 12 to 10759, 35 to 35, 80 to 80, 18 to 18, 99 to 99,
            10751 to 10751, 14 to 10765, 27 to null, 878 to 10765, 53 to null),
            HOME_GENRES.map { it.movieGenreId to it.tvGenreId })
        assertEquals(HomeGenre(18, "Drama", 18, 18), HOME_GENRES[4])
    }

    @Test fun mixedMovieAndSeriesWithSameTmdbIdHaveDistinctPosterAndFocusIdentities() {
        val movie = item("tmdb:42")
        val series = movie.copy(type = ContentType.SERIES, rawType = "series")
        val presentation = addHomeGenreRow(ModernHomePresentationState(),
            HomeGenreRailState(items = listOf(movie, series)), "Browse by genre", false, false)
        val items = presentation.rows.list.single().items.list
        assertEquals(2, items.map { it.key }.distinct().size)
        assertEquals(2, items.map { (it.payload as ModernPayload.Catalog).focusKey }.distinct().size)
        assertEquals(listOf("movie", "series"), items.map { it.metaPreview!!.apiType })
    }
    @Test fun customizationReorderAndUnselectedHideKeepTheActiveRequestAndCompletion() = runTest {
        var calls = 0
        val completion = CompletableDeferred<TmdbEntityRailPageResult>()
        val controller = HomeGenreRailController(this) { _, _, _ -> calls++; completion.await() }
        controller.configure(context()); controller.setVisible(true); runCurrent()
        val ids = HOME_GENRES.map { it.id }
        controller.configure(context(), ids.reversed()); runCurrent()
        controller.configure(context(), ids.reversed().filterNot { it == 35 }); runCurrent()
        assertEquals(1, calls)
        completion.complete(page("kept")); runCurrent()
        assertEquals("kept", controller.state.value.items.single().id)
        assertEquals(28, controller.state.value.genre.id)
    }

    @Test fun customizationHiddenSelectionFallsBackAndAllHiddenStopsLoading() = runTest {
        val calls = mutableListOf<Int>()
        val controller = HomeGenreRailController(this) { genre, _, _ -> calls += genre.id; page("${genre.id}") }
        controller.configure(context()); controller.setVisible(true); runCurrent()
        controller.configure(context(), listOf(35, 80)); runCurrent()
        assertEquals(35, controller.state.value.genre.id)
        controller.configure(context(), emptyList()); controller.select(28); controller.setVisible(true); runCurrent()
        assertTrue(controller.state.value.items.isEmpty())
        assertEquals(listOf(28, 35), calls)
        controller.configure(context(profile = 2), listOf(80, 35)); runCurrent()
        assertEquals(80, controller.state.value.genre.id)
    }

    @Test fun rapidCachedRoundTripDoesNotReplaceTheCurrentGenreCatalog() = runTest {
        val calls = mutableListOf<Int>()
        val controller = HomeGenreRailController(this) { genre, _, _ -> calls += genre.id; page("${genre.id}") }
        controller.configure(context()); controller.setVisible(true); runCurrent()
        controller.select(12); runCurrent(); controller.select(35); runCurrent(); controller.select(28); runCurrent()
        val before = controller.state.value
        controller.focusSelect(12); runCurrent(); advanceTimeBy(150)
        assertEquals(before, controller.state.value)
        controller.focusSelect(35); runCurrent(); advanceTimeBy(150)
        assertEquals(before, controller.state.value)
        controller.focusSelect(28); runCurrent(); advanceTimeBy(500); runCurrent()
        assertEquals(before, controller.state.value)
        assertEquals(listOf(28, 12, 35), calls)
    }

    @Test fun explicitUserSelectionCancelsAnOutstandingBrowseReturnEvenForCurrentGenre() = runTest {
        val controller = HomeGenreRailController(this) { genre, _, _ -> page("${genre.id}") }
        controller.configure(context()); controller.setVisible(true); runCurrent()
        controller.requestReturnFocus()
        assertTrue(controller.state.value.returnFocusRequest > 0L)
        controller.focusSelect(28); runCurrent()
        assertEquals(0L, controller.state.value.returnFocusRequest)
    }


    @Test fun hidingPendingFocusRestartsOnlyTheInterruptedCommittedLoad() = runTest {
        var calls = 0
        val controller = HomeGenreRailController(this) { _, _, _ ->
            calls++
            if (calls == 1) kotlinx.coroutines.awaitCancellation() else page("resumed")
        }
        controller.configure(context()); controller.setVisible(true); runCurrent()
        controller.focusSelect(12); runCurrent()
        controller.configure(context(), listOf(28)); runCurrent()
        assertEquals(28, controller.state.value.genre.id)
        assertEquals("resumed", controller.state.value.items.single().id)
        assertEquals(2, calls)
        advanceTimeBy(500); runCurrent(); assertEquals(2, calls)
    }

    @Test fun hidingPendingFocusKeepsReadyCatalogWithoutRefetch() = runTest {
        var calls = 0
        val controller = HomeGenreRailController(this) { _, _, _ -> calls++; page("committed") }
        controller.configure(context()); controller.setVisible(true); runCurrent()
        val before = controller.state.value
        controller.focusSelect(12); runCurrent()
        controller.configure(context(), listOf(28)); runCurrent()
        advanceTimeBy(500); runCurrent()
        assertEquals(before, controller.state.value)
        assertEquals(1, calls)
    }

}
