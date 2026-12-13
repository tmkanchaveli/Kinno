package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.core.homecatalogs.HOME_CATALOGS
import com.nuvio.tv.core.homecatalogs.HomeCatalogShelfResult
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class HomeCuratedRowsControllerTest {
    private fun context(profile: Int = 1, language: String = "en-US", revision: Long = 0, ready: Boolean = true,
        hide: Boolean = false) = HomeCuratedContext(profile, language, revision, ready, hide)
    private fun item(id: String) = MetaPreview(id, ContentType.MOVIE, name = id,
        poster = null, posterShape = PosterShape.POSTER, background = null, logo = null,
        description = null, releaseInfo = null, imdbRating = null, genres = emptyList())
    private fun result(id: String) = HomeCatalogShelfResult(listOf(item(id)), failed = false)
    private val first = HOME_CATALOGS.first().id

    @Test fun readinessStartsOnlyFirstShelfAndOtherRowsStayLazyUntilActivated() = runTest {
        val calls = mutableListOf<String>()
        val controller = HomeCuratedRowsController(this) { id, _, _, _ -> calls += id; result(id) }
        controller.configure(context(ready = false)); runCurrent()
        assertTrue(calls.isEmpty())
        assertEquals(9, controller.state.value.shelves.size)
        controller.configure(context()); runCurrent()
        assertEquals(listOf(first), calls)
        assertEquals(HomeCuratedPhase.READY, controller.state.value.shelves.getValue(first).phase)
        assertTrue(controller.state.value.shelves.filterKeys { it != first }.values.all { it.phase == HomeCuratedPhase.IDLE })
        controller.activate("kdramas"); runCurrent()
        assertEquals(listOf(first, "kdramas"), calls)
        controller.activate("not-a-source"); controller.retry("https://outside.invalid"); runCurrent()
        assertEquals(2, calls.size)
    }

    @Test fun allVisibleShelfActivationStillRunsAtMostTwoFetchesConcurrently() = runTest {
        val gates = HOME_CATALOGS.associate { it.id to CompletableDeferred<Unit>() }
        val calls = mutableListOf<String>()
        var active = 0
        var peak = 0
        val controller = HomeCuratedRowsController(this) { id, _, _, _ ->
            calls += id; active++; peak = maxOf(peak, active)
            try { gates.getValue(id).await(); result(id) } finally { active-- }
        }
        controller.configure(context())
        HOME_CATALOGS.forEach { controller.activate(it.id) }
        runCurrent()
        assertEquals(2, calls.size)
        assertEquals(2, active)
        gates.values.forEach { it.complete(Unit) }
        runCurrent()
        assertEquals(9, calls.size)
        assertEquals(9, calls.distinct().size)
        assertEquals(2, peak)
        assertTrue(controller.state.value.shelves.values.all { it.phase == HomeCuratedPhase.READY })
    }

    @Test fun progressPublishesWhileLoadingButCannotReplaceTerminalResult() = runTest {
        lateinit var progress: (List<MetaPreview>) -> Unit
        val terminal = CompletableDeferred<HomeCatalogShelfResult>()
        val controller = HomeCuratedRowsController(this) { _, _, _, callback -> progress = callback; terminal.await() }
        controller.configure(context()); runCurrent()
        progress(listOf(item("source"))); runCurrent()
        assertEquals(HomeCuratedPhase.LOADING, controller.state.value.shelves.getValue(first).phase)
        assertEquals("source", controller.state.value.shelves.getValue(first).items.single().id)
        terminal.complete(result("final").copy(metadataIncomplete = true)); runCurrent()
        progress(listOf(item("late"))); runCurrent()
        val state = controller.state.value.shelves.getValue(first)
        assertEquals(HomeCuratedPhase.READY, state.phase)
        assertEquals("final", state.items.single().id)
        assertTrue(state.metadataIncomplete)
    }

    @Test fun profileSwitchRejectsOldNonCancellableResultAndQueuedProgress() = runTest {
        val gates = mutableListOf<CompletableDeferred<HomeCatalogShelfResult>>()
        val callbacks = mutableListOf<(List<MetaPreview>) -> Unit>()
        val controller = HomeCuratedRowsController(this) { _, _, _, progress ->
            callbacks += progress
            val gate = CompletableDeferred<HomeCatalogShelfResult>().also { gates += it }
            withContext(NonCancellable) { gate.await() }
        }
        controller.configure(context(profile = 1)); runCurrent()
        controller.configure(context(profile = 2)); runCurrent()
        callbacks.first()(listOf(item("old-progress"))); runCurrent()
        assertEquals(2, controller.state.value.profileId)
        assertTrue(controller.state.value.shelves.getValue(first).items.isEmpty())
        gates.first().complete(result("old-terminal")); runCurrent()
        gates.last().complete(result("new-profile")); runCurrent()
        assertEquals("new-profile", controller.state.value.shelves.getValue(first).items.single().id)
    }

    @Test fun languageKeyAndUnreleasedPolicyChangesInvalidateCompletedShelfContext() = runTest {
        val calls = mutableListOf<Pair<String, Boolean>>()
        val controller = HomeCuratedRowsController(this) { _, language, hide, _ ->
            calls += language to hide
            result("$language:$hide:${calls.size}")
        }
        controller.configure(context()); runCurrent()
        controller.configure(context()); runCurrent()
        assertEquals(1, calls.size)
        controller.configure(context(language = "ka-GE")); runCurrent()
        controller.configure(context(language = "ka-GE", revision = 1)); runCurrent()
        controller.configure(context(language = "ka-GE", revision = 1, hide = true)); runCurrent()
        assertEquals(listOf("en-US" to false, "ka-GE" to false, "ka-GE" to false, "ka-GE" to true), calls)
        assertEquals("ka-GE:true:4", controller.state.value.shelves.getValue(first).items.single().id)
    }

    @Test fun forcedRetryRejectsPreviousRequestEvenWithinSameProfileAndConfiguration() = runTest {
        val gates = mutableListOf<CompletableDeferred<HomeCatalogShelfResult>>()
        val callbacks = mutableListOf<(List<MetaPreview>) -> Unit>()
        val controller = HomeCuratedRowsController(this) { _, _, _, progress ->
            callbacks += progress
            val gate = CompletableDeferred<HomeCatalogShelfResult>().also { gates += it }
            withContext(NonCancellable) { gate.await() }
        }
        controller.configure(context()); runCurrent()
        controller.retry(first); runCurrent()
        callbacks.first()(listOf(item("obsolete"))); runCurrent()
        assertTrue(controller.state.value.shelves.getValue(first).items.isEmpty())
        callbacks.last()(listOf(item("current-progress"))); runCurrent()
        assertEquals("current-progress", controller.state.value.shelves.getValue(first).items.single().id)
        gates.first().complete(result("obsolete-terminal")); runCurrent()
        gates.last().complete(result("current-terminal")); runCurrent()
        assertEquals("current-terminal", controller.state.value.shelves.getValue(first).items.single().id)
    }

    @Test fun successfulCacheExpiresAtOneHourFailureRetainsItemsAndOnlyExplicitRetryRunsAgain() = runTest {
        var clock = 1000L
        var calls = 0
        var fail = false
        val controller = HomeCuratedRowsController(this, nowMillis = { clock }) { _, _, _, _ ->
            calls++
            if (fail) HomeCatalogShelfResult(emptyList(), failed = true) else result("success-$calls")
        }
        controller.configure(context()); runCurrent()
        clock += 3_599_999
        controller.activate(first); controller.refreshActive(); runCurrent()
        assertEquals(1, calls)
        clock++; fail = true
        controller.refreshActive(); runCurrent()
        val failed = controller.state.value.shelves.getValue(first)
        assertEquals(HomeCuratedPhase.ERROR, failed.phase)
        assertEquals("success-1", failed.items.single().id)
        controller.activate(first); controller.refreshActive(); runCurrent()
        assertEquals(2, calls)
        fail = false
        controller.retry(first); runCurrent()
        assertEquals(3, calls)
        assertEquals("success-3", controller.state.value.shelves.getValue(first).items.single().id)
        clock = 0
        controller.activate(first); runCurrent()
        assertEquals("Future-clock cache time must not suppress refresh", 4, calls)
    }

    @Test fun repeatedActivationDuringLoadingDoesNotDuplicateRequestAndEmptyIsSuccessful() = runTest {
        var calls = 0
        val gate = CompletableDeferred<Unit>()
        val controller = HomeCuratedRowsController(this) { _, _, _, _ ->
            calls++; gate.await(); HomeCatalogShelfResult(emptyList(), failed = false)
        }
        controller.configure(context()); runCurrent()
        repeat(5) { controller.activate(first); controller.refreshActive() }
        runCurrent()
        assertEquals(1, calls)
        gate.complete(Unit); runCurrent()
        assertEquals(HomeCuratedPhase.EMPTY, controller.state.value.shelves.getValue(first).phase)
        controller.activate(first); runCurrent()
        assertEquals(1, calls)
    }

    @Test fun lateProgressAndResultsAfterKeyLanguageOrPolicyChangesAreRejected() = runTest {
        for (changed in listOf(context(revision = 1), context(language = "ka-GE"), context(hide = true))) {
            val gates = mutableListOf<CompletableDeferred<HomeCatalogShelfResult>>()
            val callbacks = mutableListOf<(List<MetaPreview>) -> Unit>()
            val controller = HomeCuratedRowsController(this) { _, _, _, progress ->
                callbacks += progress
                val gate = CompletableDeferred<HomeCatalogShelfResult>().also { gates += it }
                withContext(NonCancellable) { gate.await() }
            }
            controller.configure(context()); runCurrent()
            controller.configure(changed); runCurrent()
            callbacks.first()(listOf(item("obsolete"))); runCurrent()
            assertTrue(controller.state.value.shelves.getValue(first).items.isEmpty())
            gates.first().complete(result("obsolete-terminal")); runCurrent()
            gates.last().complete(result("current")); runCurrent()
            assertEquals("current", controller.state.value.shelves.getValue(first).items.single().id)
        }
    }

    @Test fun hidingAndResumingRejectsOldProgressAndNonCooperativeResults() = runTest {
        val oldResult = CompletableDeferred<HomeCatalogShelfResult>()
        lateinit var oldProgress: (List<MetaPreview>) -> Unit
        var calls = 0
        val controller = HomeCuratedRowsController(this) { _, _, _, progress ->
            if (++calls == 1) {
                oldProgress = progress
                withContext(NonCancellable) { oldResult.await() }
            } else result("resumed")
        }
        controller.configure(context()); runCurrent()
        oldProgress(listOf(item("verified-prefix"))); runCurrent()
        controller.setPageVisible(false)
        val hidden = controller.state.value.shelves.getValue(first)
        assertEquals(HomeCuratedPhase.IDLE, hidden.phase)
        assertEquals("verified-prefix", hidden.items.single().id)
        oldProgress(listOf(item("late-hidden"))); runCurrent()
        assertEquals(hidden, controller.state.value.shelves.getValue(first))
        controller.setPageVisible(true); runCurrent()
        oldProgress(listOf(item("late-resumed")))
        oldResult.complete(result("obsolete")); runCurrent()
        assertEquals(HomeCuratedPhase.READY, controller.state.value.shelves.getValue(first).phase)
        assertEquals("resumed", controller.state.value.shelves.getValue(first).items.single().id)
        controller.setPageVisible(false); controller.setPageVisible(true); runCurrent()
        assertEquals("Successful current data must survive route re-entry without a fetch", 2, calls)
    }

    @Test fun hiddenConfigurationChangesRemainLazyAndResumeOnlyCurrentViewportContext() = runTest {
        val calls = mutableListOf<Triple<String, String, Boolean>>()
        val controller = HomeCuratedRowsController(this) { id, language, hide, _ ->
            calls += Triple(id, language, hide)
            result(id)
        }
        controller.setPageVisible(false)
        controller.configure(context()); runCurrent()
        controller.configure(context(profile = 2, language = "ka-GE", revision = 2, hide = true))
        controller.setVisibleIds(setOf("kdramas", "coming_soon", "not-a-source"))
        controller.refreshActive(); runCurrent()
        assertTrue(calls.isEmpty())
        assertEquals(2, controller.state.value.profileId)
        controller.setPageVisible(true); runCurrent()
        assertEquals(listOf(Triple("kdramas", "ka-GE", true), Triple("coming_soon", "ka-GE", true)), calls)
        assertEquals(HomeCuratedPhase.IDLE, controller.state.value.shelves.getValue(first).phase)
    }

    @Test fun providedExactSourceSkipsAnonymousFetchUntilSourceIsRemoved() = runTest {
        val calls = mutableListOf<String>()
        val controller = HomeCuratedRowsController(this) { id, _, _, _ -> calls += id; result(id) }
        controller.setProvidedIds(setOf(first, "not-a-source"))
        controller.configure(context()); runCurrent()
        controller.activate(first); controller.retry(first); controller.refreshActive(); runCurrent()
        assertTrue("A host-provided exact source must suppress every anonymous fetch entry point", calls.isEmpty())
        controller.setVisibleIds(setOf(first, "kdramas")); runCurrent()
        assertEquals(listOf("kdramas"), calls)
        controller.setProvidedIds(emptySet()); runCurrent()
        assertEquals(listOf("kdramas", first), calls)
        controller.setProvidedIds(setOf(first)); controller.setProvidedIds(emptySet()); runCurrent()
        assertEquals("A successful shelf still uses its cache after provided-source changes", 2, calls.size)
        controller.setProvidedIds(setOf(first))
        controller.configure(context(profile = 2)); runCurrent()
        assertEquals("Another profile must not inherit the old profile's provided-source suppression", 3, calls.size)
        assertEquals(first, calls.last())
    }

    @Test fun movingViewportCancelsRunningAndQueuedShelvesButKeepsCompletedRows() = runTest {
        val waiting = CompletableDeferred<Unit>()
        val calls = mutableListOf<String>()
        val cancelled = mutableSetOf<String>()
        val controller = HomeCuratedRowsController(this) { id, _, _, _ ->
            calls += id
            if (id != first) try { waiting.await() } finally { cancelled += id }
            result(id)
        }
        controller.configure(context()); runCurrent()
        val completed = controller.state.value.shelves.getValue(first)
        controller.setVisibleIds(linkedSetOf("kdramas", "coming_soon", "top_movies_week")); runCurrent()
        assertEquals(listOf(first, "kdramas", "coming_soon"), calls)
        controller.setVisibleIds(setOf(first)); runCurrent()
        assertEquals(setOf("kdramas", "coming_soon"), cancelled)
        assertEquals("The queued off-window shelf must never call the loader", listOf(first, "kdramas", "coming_soon"), calls)
        assertSame(completed, controller.state.value.shelves.getValue(first))
        assertTrue(listOf("kdramas", "coming_soon", "top_movies_week").all {
            controller.state.value.shelves.getValue(it).phase == HomeCuratedPhase.IDLE
        })
        controller.setPageVisible(false); controller.setPageVisible(true); runCurrent()
        assertSame(completed, controller.state.value.shelves.getValue(first))
        assertEquals(3, calls.size)
    }
    @Test fun customizationStartsFirstEnabledShelfAndNeverLoadsHiddenRows() = runTest {
        val calls = mutableListOf<String>()
        val controller = HomeCuratedRowsController(this) { id, _, _, _ -> calls += id; result(id) }
        controller.configure(context(), listOf("kdramas", "top10_movies")); runCurrent()
        assertEquals(listOf("kdramas"), calls)
        controller.activate(first); controller.retry(first); controller.setVisibleIds(setOf(first, "top10_movies")); runCurrent()
        assertEquals(listOf("kdramas", "top10_movies"), calls)
        controller.configure(context(), emptyList()); controller.setVisibleIds(HOME_CATALOGS.mapTo(mutableSetOf()) { it.id }); runCurrent()
        assertEquals(2, calls.size)
    }

}
