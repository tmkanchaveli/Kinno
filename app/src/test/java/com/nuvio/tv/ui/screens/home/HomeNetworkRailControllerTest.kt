package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.core.tmdb.TmdbEntityRailPageResult
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class HomeNetworkRailControllerTest {
    private fun context(profile: Int = 1, revision: Long = 1, configured: Boolean = true, language: String = "en-US") =
        HomeNetworkContext(profile, language, revision, ready = true, configured = configured)
    private fun item(id: String) = MetaPreview(id, ContentType.SERIES, name = id, poster = null,
        posterShape = PosterShape.POSTER, background = null, logo = null, description = null,
        releaseInfo = null, imdbRating = null, genres = emptyList(), released = "2020-01-01")
    private fun page(id: String) = TmdbEntityRailPageResult(listOf(item(id)), false)

    @Test fun successfulSelectionExpiresAfterOneHourAndCanRefreshOnReentry() = runTest {
        var clock = 1_000L
        var calls = 0
        val controller = HomeNetworkRailController(this, nowMillis = { clock }) { _, _ -> page("call-${++calls}") }
        controller.configure(context()); controller.activate(); runCurrent()
        clock += 3_599_999
        controller.activate(); runCurrent()
        assertEquals(1, calls)
        clock++
        controller.activate(); runCurrent()
        assertEquals(2, calls)
        assertEquals("call-2", controller.state.value.items.single().id)
    }

    @Test fun verifiedProgressSurvivesIncompleteResultAndLateProgressCannotReplaceTerminalState() = runTest {
        val result = CompletableDeferred<TmdbEntityRailPageResult>()
        lateinit var publish: (List<MetaPreview>) -> Unit
        val controller = HomeNetworkRailController(this,
            progressiveFetch = { _, _, callback -> publish = callback; result.await() }) { _, _ -> error("not used") }
        controller.configure(context()); controller.activate(); runCurrent()
        publish(listOf(item("verified"))); runCurrent()
        assertEquals(HomeNetworkPhase.LOADING, controller.state.value.phase)
        assertEquals("verified", controller.state.value.items.single().id)
        result.complete(TmdbEntityRailPageResult(listOf(item("verified")), false, failed = true)); runCurrent()
        assertEquals(HomeNetworkPhase.ERROR, controller.state.value.phase)
        assertEquals("verified", controller.state.value.items.single().id)
        publish(listOf(item("late"))); runCurrent()
        assertEquals("verified", controller.state.value.items.single().id)
    }

    @Test fun progressiveCallbacksFromOldTabCannotPublishIntoNewSelection() = runTest {
        val callbacks = mutableMapOf<Int, (List<MetaPreview>) -> Unit>()
        val results = mutableMapOf<Int, CompletableDeferred<TmdbEntityRailPageResult>>()
        val controller = HomeNetworkRailController(this,
            progressiveFetch = { id, _, callback ->
                callbacks[id] = callback
                results.getOrPut(id) { CompletableDeferred() }.await()
            }) { _, _ -> error("not used") }
        controller.configure(context()); controller.activate(); runCurrent()
        controller.select(2739); runCurrent()
        callbacks.getValue(213)(listOf(item("wrong-network"))); runCurrent()
        assertTrue(controller.state.value.items.isEmpty())
        callbacks.getValue(2739)(listOf(item("disney"))); runCurrent()
        assertEquals("disney", controller.state.value.items.single().id)
        results.getValue(2739).complete(page("disney")); runCurrent()
    }

    @Test fun noRequestUntilVisibleAndConfigured() = runTest {
        var requests = 0
        val controller = HomeNetworkRailController(this) { _, _ -> requests++; page("a") }
        controller.configure(context(configured = false)); controller.activate(); runCurrent()
        assertEquals(HomeNetworkPhase.SETUP, controller.state.value.phase)
        assertEquals(0, requests)
        controller.configure(context(revision = 2)); runCurrent()
        assertEquals(1, requests)
        assertEquals(HomeNetworkPhase.READY, controller.state.value.phase)
    }

    @Test fun configuredRailRemainsLazy() = runTest {
        var requests = 0
        val controller = HomeNetworkRailController(this) { _, _ -> requests++; page("a") }
        controller.configure(context()); runCurrent()
        assertEquals(0, requests)
        controller.activate(); controller.activate(); runCurrent()
        assertEquals(1, requests)
    }

    @Test fun switchingTabsRejectsLateNonCooperativeResponse() = runTest {
        val a = CompletableDeferred<TmdbEntityRailPageResult>()
        val b = CompletableDeferred<TmdbEntityRailPageResult>()
        val controller = HomeNetworkRailController(this) { id, _ ->
            withContext(NonCancellable) { if (id == 213) a.await() else b.await() }
        }
        controller.configure(context()); controller.activate(); runCurrent()
        controller.select(2739); runCurrent()
        b.complete(page("disney")); runCurrent()
        a.complete(page("netflix")); runCurrent()
        assertEquals(2739, controller.state.value.network.id)
        assertEquals("disney", controller.state.value.items.single().id)
    }

    @Test fun abaSwitchRejectsFirstRequestAndCachesOnlyLatest() = runTest {
        val first = CompletableDeferred<TmdbEntityRailPageResult>()
        var netflixCalls = 0
        val controller = HomeNetworkRailController(this) { id, _ ->
            if (id == 213 && ++netflixCalls == 1) withContext(NonCancellable) { first.await() }
            else page("latest-$id")
        }
        controller.configure(context()); controller.activate(); runCurrent()
        controller.select(2739); runCurrent(); controller.select(213); runCurrent()
        first.complete(page("stale")); runCurrent()
        assertEquals("latest-213", controller.state.value.items.single().id)
        controller.select(2739); runCurrent(); controller.select(213); runCurrent()
        assertEquals(2, netflixCalls)
    }

    @Test fun emptySuccessIsCachedWhileFailureCanRetry() = runTest {
        var calls = 0
        val controller = HomeNetworkRailController(this) { id, _ ->
            calls++
            if (id == 213) TmdbEntityRailPageResult(emptyList(), false)
            else TmdbEntityRailPageResult(emptyList(), false, failed = calls == 2)
        }
        controller.configure(context()); controller.activate(); runCurrent()
        assertEquals(HomeNetworkPhase.EMPTY, controller.state.value.phase)
        controller.select(2739); runCurrent()
        assertEquals(HomeNetworkPhase.ERROR, controller.state.value.phase)
        controller.retry(); runCurrent()
        assertEquals(HomeNetworkPhase.EMPTY, controller.state.value.phase)
        controller.select(213); runCurrent()
        assertEquals(3, calls)
    }

    @Test fun keyClearCancelsInflightAndRejectsLateResults() = runTest {
        val old = CompletableDeferred<TmdbEntityRailPageResult>()
        val controller = HomeNetworkRailController(this) { _, _ -> withContext(NonCancellable) { old.await() } }
        controller.configure(context()); controller.activate(); runCurrent()
        controller.configure(context(revision = 2, configured = false))
        old.complete(page("stale")); runCurrent()
        assertEquals(HomeNetworkPhase.SETUP, controller.state.value.phase)
        assertTrue(controller.state.value.items.isEmpty())
    }

    @Test fun profileAndLanguageAndKeyRevisionDoNotReuseWrongResults() = runTest {
        var calls = 0
        val controller = HomeNetworkRailController(this) { _, language -> calls++; page(language) }
        controller.configure(context()); controller.activate(); runCurrent()
        controller.configure(context(profile = 2)); runCurrent()
        controller.configure(context(profile = 2, language = "fr-FR")); runCurrent()
        controller.configure(context(profile = 2, revision = 2, language = "fr-FR")); runCurrent()
        assertEquals(4, calls)
        assertEquals("fr-FR", controller.state.value.items.single().id)
    }

    @Test fun selectionsAndPositionsAreIsolatedByProfileAndNetwork() = runTest {
        val controller = HomeNetworkRailController(this) { _, _ -> page("a") }
        controller.configure(context()); controller.select(2739)
        val position = HomeNetworkPosition(4, 12, 5)
        controller.rememberPosition(1, 2739, position)
        controller.configure(context(profile = 2))
        controller.rememberPosition(1, 2739, HomeNetworkPosition(9)) // a stale old UI callback
        assertEquals(213, controller.state.value.network.id)
        assertEquals(HomeNetworkPosition(), controller.position(2739))
        controller.configure(context())
        assertEquals(2739, controller.state.value.network.id)
        assertEquals(position, controller.position(2739))
    }

    @Test fun unknownNetworkCannotCauseRequestAndResultsAreBounded() = runTest {
        var calls = 0
        val controller = HomeNetworkRailController(this) { _, _ ->
            calls++; TmdbEntityRailPageResult((1..40).map { item("$it") }, true)
        }
        controller.configure(context()); controller.activate(); runCurrent()
        controller.select(-1); runCurrent()
        assertEquals(1, calls)
        assertEquals(20, controller.state.value.items.size)
        assertEquals(15, HOME_NETWORKS.map { it.id }.distinct().size)
        assertEquals("Nickelodeon", HOME_NETWORKS.first { it.id == 13 }.label)
    }

    @Test fun fastFocusKeepsCommittedResultsUntilTheLastTabSettles() = runTest {
        val calls = mutableListOf<Int>()
        val controller = HomeNetworkRailController(this) { id, _ -> calls += id; page("$id") }
        controller.configure(context()); controller.activate(); runCurrent()
        controller.focusSelect(2739); runCurrent(); advanceTimeBy(40)
        controller.focusSelect(453); runCurrent(); advanceTimeBy(40)
        controller.focusSelect(49); runCurrent()
        assertEquals(213, controller.state.value.network.id)
        assertEquals("213", controller.state.value.items.single().id)
        assertEquals(HomeNetworkPhase.READY, controller.state.value.phase)
        advanceTimeBy(199); runCurrent(); assertEquals(listOf(213), calls)
        advanceTimeBy(1); runCurrent()
        assertEquals(listOf(213, 49), calls)
        assertEquals(49, controller.state.value.network.id)
        assertEquals("49", controller.state.value.items.single().id)
    }

    @Test fun cachedFocusAlsoWaitsBeforeReplacingTheCurrentCatalog() = runTest {
        val calls = mutableListOf<Int>()
        val controller = HomeNetworkRailController(this) { id, _ -> calls += id; page("$id") }
        controller.configure(context()); controller.activate(); runCurrent()
        controller.select(2739); runCurrent(); controller.select(213); runCurrent()
        controller.focusSelect(2739); runCurrent()
        assertEquals(213, controller.state.value.network.id)
        assertEquals("213", controller.state.value.items.single().id)
        advanceTimeBy(199); runCurrent(); assertEquals(213, controller.state.value.network.id)
        advanceTimeBy(1); runCurrent()
        assertEquals(HomeNetworkPhase.READY, controller.state.value.phase)
        assertEquals("2739", controller.state.value.items.single().id)
        assertEquals(listOf(213, 2739), calls)
    }

    @Test fun explicitSelectionBypassesPendingFocusDelayOnlyOnce() = runTest {
        val calls = mutableListOf<Int>()
        val controller = HomeNetworkRailController(this) { id, _ -> calls += id; page("$id") }
        controller.configure(context()); controller.activate(); runCurrent()
        controller.focusSelect(453); runCurrent(); advanceTimeBy(40)
        controller.select(453); runCurrent()
        assertEquals(listOf(213, 453), calls)
        assertEquals(HomeNetworkPhase.READY, controller.state.value.phase)
        controller.select(453); controller.focusSelect(453)
        advanceTimeBy(200); runCurrent()
        assertEquals(listOf(213, 453), calls)
    }

    @Test fun repeatedSameTabFocusDoesNotRestartItsDelayOrCompletedState() = runTest {
        val calls = mutableListOf<Int>()
        val controller = HomeNetworkRailController(this) { id, _ -> calls += id; page("$id") }
        controller.configure(context()); controller.activate(); runCurrent()
        controller.focusSelect(453); runCurrent(); advanceTimeBy(100)
        controller.focusSelect(453); runCurrent(); advanceTimeBy(99); runCurrent()
        assertEquals(listOf(213), calls)
        advanceTimeBy(1); runCurrent(); assertEquals(listOf(213, 453), calls)
        val ready = controller.state.value
        repeat(5) { controller.focusSelect(453); controller.select(453) }
        runCurrent()
        assertSame(ready, controller.state.value)
        assertEquals(listOf(213, 453), calls)
    }

    @Test fun oldProgressCannotAppearDuringAnotherTabsFocusDelay() = runTest {
        val oldResult = CompletableDeferred<TmdbEntityRailPageResult>()
        lateinit var oldProgress: (List<MetaPreview>) -> Unit
        val controller = HomeNetworkRailController(this,
            progressiveFetch = { id, _, publish ->
                if (id == 213) { oldProgress = publish; withContext(NonCancellable) { oldResult.await() } }
                else page("new")
            }) { _, _ -> error("not used") }
        controller.configure(context()); controller.activate(); runCurrent()
        controller.focusSelect(453)
        oldProgress(listOf(item("old"))); runCurrent()
        assertEquals(213, controller.state.value.network.id)
        assertTrue(controller.state.value.items.isEmpty())
        oldResult.complete(page("late")); runCurrent()
        assertTrue(controller.state.value.items.isEmpty())
        advanceTimeBy(200); runCurrent()
        assertEquals(453, controller.state.value.network.id)
        assertEquals("new", controller.state.value.items.single().id)
    }

    @Test fun profileChangeDropsUncommittedFocusAndRestoresCommittedSelection() = runTest {
        val calls = mutableListOf<Int>()
        val controller = HomeNetworkRailController(this) { id, _ -> calls += id; page("$id") }
        controller.configure(context()); controller.activate(); runCurrent()
        controller.focusSelect(453); runCurrent(); advanceTimeBy(40)
        controller.configure(context(profile = 2)); runCurrent()
        advanceTimeBy(300); runCurrent()
        assertEquals(listOf(213, 213), calls)
        assertEquals(2, controller.state.value.profileId)
        assertEquals(213, controller.state.value.network.id)
        controller.configure(context()); runCurrent()
        assertEquals(213, controller.state.value.network.id)
        assertEquals(listOf(213, 213), calls)
    }

    @Test fun hidingCancelsRailWaiterAndPopularFillButPreservesSharedWeeklyLoad() = runTest {
        val weeklyResult = CompletableDeferred<TmdbEntityRailPageResult>()
        val sharedWeekly = backgroundScope.async { weeklyResult.await() }
        var popularCalls = 0
        val controller = HomeNetworkRailController(this,
            progressiveFetch = { id, language, progress ->
                fetchHomeNetworkShows(id, language, progress,
                    fetchWeekly = { _, _, _ -> sharedWeekly.await() },
                    fetchPopular = { _, _ -> popularCalls++; page("popular") })
            }) { _, _ -> error("not used") }
        controller.configure(context()); controller.activate(); runCurrent()
        controller.deactivate(); runCurrent()
        assertTrue("Cancelling the page waiter must not cancel shared public cache work", sharedWeekly.isActive)
        weeklyResult.complete(page("weekly")); runCurrent()
        assertTrue(sharedWeekly.isCompleted)
        assertEquals("An invisible rail must not start its popular fill", 0, popularCalls)
        assertTrue(controller.state.value.items.isEmpty())
        controller.activate(); runCurrent()
        assertEquals(1, popularCalls)
        assertEquals(listOf("weekly", "popular"), controller.state.value.items.map { it.id })
    }

    @Test fun hiddenRailRejectsLateProgressAndResultsAfterReactivation() = runTest {
        val oldResult = CompletableDeferred<TmdbEntityRailPageResult>()
        lateinit var oldProgress: (List<MetaPreview>) -> Unit
        var calls = 0
        val controller = HomeNetworkRailController(this,
            progressiveFetch = { _, _, progress ->
                if (++calls == 1) {
                    oldProgress = progress
                    withContext(NonCancellable) { oldResult.await() }
                } else page("current")
            }) { _, _ -> error("not used") }
        controller.configure(context()); controller.activate(); runCurrent()
        oldProgress(listOf(item("verified"))); runCurrent()
        controller.deactivate()
        val hiddenState = controller.state.value
        oldProgress(listOf(item("late-hidden"))); runCurrent()
        assertEquals(hiddenState, controller.state.value)
        controller.activate(); runCurrent()
        oldProgress(listOf(item("late-resumed")))
        oldResult.complete(page("obsolete")); runCurrent()
        assertEquals("current", controller.state.value.items.single().id)
        controller.deactivate(); controller.activate(); runCurrent()
        assertEquals("Only the successful resumed result may enter the cache", 2, calls)
        assertEquals("current", controller.state.value.items.single().id)
    }

    @Test fun hidingCancelsUncommittedFocusAndResumesCommittedTab() = runTest {
        val calls = mutableListOf<Int>()
        val controller = HomeNetworkRailController(this) { id, _ -> calls += id; page("$id") }
        controller.configure(context()); controller.activate(); runCurrent()
        controller.focusSelect(453); runCurrent(); advanceTimeBy(40)
        controller.deactivate(); advanceTimeBy(500); runCurrent()
        assertEquals(listOf(213), calls)
        assertEquals(213, controller.state.value.network.id)
        controller.activate(); runCurrent()
        assertEquals(listOf(213), calls)
        assertEquals("213", controller.state.value.items.single().id)
    }

    @Test fun hiddenContextChangesStayLazyAndCachedSelectionAndPositionRestoreImmediately() = runTest {
        var calls = 0
        val controller = HomeNetworkRailController(this) { id, _ -> calls++; page("$id") }
        controller.configure(context()); controller.activate(); runCurrent()
        controller.select(2739); runCurrent()
        val position = HomeNetworkPosition(3, 8, 4)
        controller.rememberPosition(1, 2739, position)
        controller.deactivate()
        controller.configure(context(profile = 2, language = "fr-FR")); runCurrent()
        assertEquals(2, calls)
        controller.configure(context()); runCurrent()
        assertEquals(2, calls)
        controller.activate()
        assertEquals(HomeNetworkPhase.READY, controller.state.value.phase)
        assertEquals(2739, controller.state.value.network.id)
        assertEquals("2739", controller.state.value.items.single().id)
        assertEquals(position, controller.position(2739))
        runCurrent()
        assertEquals(2, calls)
    }
    @Test fun customizationReorderAndUnselectedHideKeepTheActiveRequestAndCompletion() = runTest {
        var calls = 0
        val completion = CompletableDeferred<TmdbEntityRailPageResult>()
        val controller = HomeNetworkRailController(this) { _, _ -> calls++; completion.await() }
        controller.configure(context()); controller.activate(); runCurrent()
        val ids = HOME_NETWORKS.map { it.id }
        controller.configure(context(), ids.reversed()); runCurrent()
        controller.configure(context(), ids.reversed().filterNot { it == 2739 }); runCurrent()
        assertEquals(1, calls)
        completion.complete(page("kept")); runCurrent()
        assertEquals("kept", controller.state.value.items.single().id)
        assertEquals(213, controller.state.value.network.id)
    }

    @Test fun customizationHiddenSelectionFallsBackAndAllHiddenStopsLoading() = runTest {
        val calls = mutableListOf<Int>()
        val controller = HomeNetworkRailController(this) { id, _ -> calls += id; page("$id") }
        controller.configure(context()); controller.activate(); runCurrent()
        controller.configure(context(), listOf(2739, 49)); runCurrent()
        assertEquals(2739, controller.state.value.network.id)
        controller.configure(context(), emptyList()); controller.select(213); controller.activate(); runCurrent()
        assertTrue(controller.state.value.items.isEmpty())
        assertEquals(listOf(213, 2739), calls)
        controller.configure(context(profile = 2), listOf(49, 2739)); runCurrent()
        assertEquals(49, controller.state.value.network.id)
    }

    @Test fun rapidCachedRoundTripPublishesNoIntermediateCatalogAndDoesNotRefetch() = runTest {
        val calls = mutableListOf<Int>()
        val controller = HomeNetworkRailController(this) { id, _ -> calls += id; page("$id") }
        controller.configure(context()); controller.activate(); runCurrent()
        controller.select(2739); runCurrent(); controller.select(453); runCurrent(); controller.select(213); runCurrent()
        val before = controller.state.value
        controller.focusSelect(2739); runCurrent(); advanceTimeBy(150)
        assertEquals(before, controller.state.value)
        controller.focusSelect(453); runCurrent(); advanceTimeBy(150)
        assertEquals(before, controller.state.value)
        controller.focusSelect(213); runCurrent(); advanceTimeBy(500); runCurrent()
        assertEquals(before, controller.state.value)
        assertEquals(listOf(213, 2739, 453), calls)
    }

    @Test fun explicitCurrentTabCancelsAnotherPendingFocusWithoutChangingItsData() = runTest {
        val controller = HomeNetworkRailController(this) { id, _ -> page("$id") }
        controller.configure(context()); controller.activate(); runCurrent()
        val before = controller.state.value
        controller.focusSelect(453); runCurrent(); advanceTimeBy(100)
        controller.select(213); runCurrent(); advanceTimeBy(500); runCurrent()
        assertEquals(before, controller.state.value)
    }


    @Test fun hidingPendingFocusRestartsOnlyTheInterruptedCommittedLoad() = runTest {
        var calls = 0
        val controller = HomeNetworkRailController(this) { _, _ ->
            calls++
            if (calls == 1) kotlinx.coroutines.awaitCancellation() else page("resumed")
        }
        controller.configure(context()); controller.activate(); runCurrent()
        controller.focusSelect(2739); runCurrent()
        controller.configure(context(), listOf(213)); runCurrent()
        assertEquals(213, controller.state.value.network.id)
        assertEquals("resumed", controller.state.value.items.single().id)
        assertEquals(2, calls)
        advanceTimeBy(500); runCurrent(); assertEquals(2, calls)
    }

    @Test fun hidingPendingFocusKeepsReadyCatalogWithoutRefetch() = runTest {
        var calls = 0
        val controller = HomeNetworkRailController(this) { _, _ -> calls++; page("committed") }
        controller.configure(context()); controller.activate(); runCurrent()
        val before = controller.state.value
        controller.focusSelect(2739); runCurrent()
        controller.configure(context(), listOf(213)); runCurrent()
        advanceTimeBy(500); runCurrent()
        assertEquals(before, controller.state.value)
        assertEquals(1, calls)
    }

}
