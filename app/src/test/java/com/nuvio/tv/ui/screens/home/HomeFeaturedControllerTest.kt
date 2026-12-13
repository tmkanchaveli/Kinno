package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.*
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.*
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeFeaturedControllerTest {
    @Test fun requestRequiresBothActiveHomeAndNearVisibility() = runTest {
        val calls = mutableListOf<String>()
        val owner = HomeFeaturedRailController(backgroundScope) { calls += it.folder.id; FeaturedTestData.result(it.folder.id) }
        owner.configure(FeaturedTestData.context(), FeaturedTestData.collection()); runCurrent(); assertTrue(calls.isEmpty())
        owner.setVisible(true); runCurrent(); assertTrue(calls.isEmpty())
        owner.setPageActive(true); runCurrent(); assertEquals(listOf("a"), calls)
        owner.setPageActive(false); owner.setVisible(false); runCurrent(); assertEquals(listOf("a"), calls)
    }

    @Test fun cachedHoverStillWaitsAndRepeatedActivityVisibilityCannotBypassOrRestartSettling() = runTest {
        val calls = mutableListOf<String>()
        val owner = HomeFeaturedRailController(backgroundScope, nowMillis = { testScheduler.currentTime }) {
            calls += it.folder.id; FeaturedTestData.result(it.folder.id)
        }
        owner.configure(FeaturedTestData.context(), FeaturedTestData.collection()); owner.setPageActive(true); owner.setVisible(true); runCurrent()
        val a = owner.state.value.choices[0].tabId; val b = owner.state.value.choices[1].tabId
        owner.select(b); runCurrent(); owner.select(a); runCurrent()
        owner.focusSelect(b); advanceTimeBy(100)
        repeat(3) { owner.setVisible(true); owner.setPageActive(true); owner.focusSelect(b) }
        advanceTimeBy(99); runCurrent(); assertEquals("a", owner.state.value.selected!!.folder.id)
        assertEquals(listOf("a", "b"), calls)
        advanceTimeBy(1); runCurrent(); assertEquals("b", owner.state.value.selected!!.folder.id)
        assertEquals(listOf("a", "b"), calls)
    }

    @Test fun burstFocusFetchesOnlyFinalChoiceAndExplicitDownCommitsImmediately() = runTest {
        val calls = mutableListOf<String>()
        val owner = HomeFeaturedRailController(backgroundScope) { calls += it.folder.id; FeaturedTestData.result(it.folder.id) }
        owner.configure(FeaturedTestData.context(), FeaturedTestData.collection()); owner.setPageActive(true); owner.setVisible(true); runCurrent()
        val choices = owner.state.value.choices
        owner.focusSelect(choices[1].tabId); advanceTimeBy(100); owner.focusSelect(choices[2].tabId)
        advanceTimeBy(199); runCurrent(); assertEquals(listOf("a"), calls)
        owner.select(choices[2].tabId); runCurrent(); assertEquals(listOf("a", "c"), calls)
        advanceTimeBy(500); runCurrent(); assertEquals("c", owner.state.value.selected!!.folder.id); assertEquals(2, calls.size)
    }

    @Test fun reorderAndRemovingPendingChoicePreserveRealFolderSelectionAndPositions() = runTest {
        val owner = HomeFeaturedRailController(backgroundScope) { FeaturedTestData.result(it.folder.id) }
        val collection = FeaturedTestData.collection(); val context = FeaturedTestData.context()
        owner.configure(context, collection); owner.setPageActive(true); owner.setVisible(true); runCurrent()
        val a = owner.state.value.choices[0].tabId; val b = owner.state.value.choices[1].tabId
        owner.select(b); runCurrent(); owner.rememberPosition(1, b, HomeNetworkPosition(2, 4, 3))
        owner.configure(context, collection.copy(folders = collection.folders.reversed())); runCurrent()
        assertEquals("b", owner.state.value.selected!!.folder.id); assertEquals(b, owner.state.value.selected!!.tabId)
        assertEquals(HomeNetworkPosition(2, 4, 3), owner.position(b))
        owner.focusSelect(a)
        owner.configure(context, collection.copy(folders = listOf(collection.folders[1]))); runCurrent()
        advanceTimeBy(500); runCurrent(); assertEquals("b", owner.state.value.selected!!.folder.id)
    }

    @Test fun cancelledOldProfileCompletionCannotPublishOrPopulateTheNewCache() = runTest {
        val gate = CompletableDeferred<Unit>(); val calls = mutableListOf<Int>()
        val owner = HomeFeaturedRailController(backgroundScope) { request ->
            calls += request.context.profileId
            if (request.context.profileId == 1) withContext(NonCancellable) { gate.await() }
            FeaturedTestData.result("profile-${request.context.profileId}")
        }
        owner.configure(FeaturedTestData.context(), FeaturedTestData.collection()); owner.setPageActive(true); owner.setVisible(true); runCurrent()
        val oldTab = owner.state.value.selected!!.tabId
        owner.configure(FeaturedTestData.context(2), FeaturedTestData.collection()); runCurrent()
        assertNotEquals(oldTab, owner.state.value.selected!!.tabId)
        gate.complete(Unit); runCurrent()
        assertEquals(2, owner.state.value.profileId)
        assertTrue(owner.state.value.entries.all { it.preview.id.startsWith("profile-2") })
        assertEquals(listOf(1, 2), calls)
    }

    @Test fun hidingHomeCancelsLoadingAndResumingRequestsCurrentChoiceAgain() = runTest {
        val gate = CompletableDeferred<Unit>(); var calls = 0
        val owner = HomeFeaturedRailController(backgroundScope) {
            calls++; if (calls == 1) gate.await(); FeaturedTestData.result(it.folder.id)
        }
        owner.configure(FeaturedTestData.context(), FeaturedTestData.collection()); owner.setPageActive(true); owner.setVisible(true); runCurrent()
        owner.setPageActive(false); gate.complete(Unit); runCurrent()
        assertTrue(owner.state.value.entries.isEmpty())
        owner.setPageActive(true); runCurrent(); assertEquals(2, calls); assertEquals(HomeNetworkPhase.READY, owner.state.value.phase)
    }

    @Test fun changedLanguageSourceHideFutureAndArtworkConfigurationInvalidateRequestsAndCache() = runTest {
        val requests = mutableListOf<HomeFeaturedRequest>()
        val owner = HomeFeaturedRailController(backgroundScope) { requests += it; FeaturedTestData.result(it.folder.id) }
        var context = FeaturedTestData.context(); var collection = FeaturedTestData.collection()
        owner.configure(context, collection); owner.setPageActive(true); owner.setVisible(true); runCurrent()
        context = context.copy(language = "fr"); owner.configure(context, collection); runCurrent()
        context = context.copy(hideUnreleased = true); owner.configure(context, collection); runCurrent()
        context = context.copy(posterPattern = "new"); owner.configure(context, collection); runCurrent()
        context = context.copy(configurationRevision = 5); owner.configure(context, collection); runCurrent()
        collection = collection.copy(folders = collection.folders.mapIndexed { i, f ->
            if (i == 0) f.copy(sources = listOf(FeaturedTestData.source("New source"))) else f
        }); owner.configure(context, collection); runCurrent()
        assertEquals(6, requests.size); assertEquals("fr", requests.last().context.language)
        assertTrue(requests.last().context.hideUnreleased)
        assertEquals("New source", (requests.last().folder.sources.single() as AddonCatalogCollectionSource).genre)
    }

    @Test fun partialErrorRetainsRealEntriesAndRetryDoesNotUseAFailedCache() = runTest {
        var calls = 0
        val owner = HomeFeaturedRailController(backgroundScope) {
            calls++; FeaturedTestData.result(it.folder.id).copy(failed = calls == 1)
        }
        owner.configure(FeaturedTestData.context(), FeaturedTestData.collection()); owner.setPageActive(true); owner.setVisible(true); runCurrent()
        assertEquals(HomeNetworkPhase.ERROR, owner.state.value.phase); assertEquals(2, owner.state.value.entries.size)
        owner.retry(); runCurrent(); assertEquals(2, calls); assertEquals(HomeNetworkPhase.READY, owner.state.value.phase)
    }

    @Test fun browseNonceExistsOnlyAfterHideResumeAndOnlyItsMatchingConsumptionClearsIt() = runTest {
        val owner = HomeFeaturedRailController(backgroundScope) { FeaturedTestData.result(it.folder.id) }
        owner.configure(FeaturedTestData.context(), FeaturedTestData.collection()); owner.setPageActive(true); owner.setVisible(true); runCurrent()
        val id = owner.state.value.choices[1].tabId; assertEquals("b", owner.prepareBrowse(id)!!.folder.id); runCurrent()
        assertEquals(0L, owner.state.value.returnFocusRequest)
        owner.setPageActive(false); owner.setVisible(false); assertEquals(0L, owner.state.value.returnFocusRequest)
        owner.setPageActive(true); val token = owner.state.value.returnFocusRequest; assertTrue(token > 0)
        owner.consumeReturnFocus(token + 1); assertEquals(token, owner.state.value.returnFocusRequest)
        owner.consumeReturnFocus(token); assertEquals(0L, owner.state.value.returnFocusRequest)
    }

    @Test fun changedSourceOwnerWhileBrowsingCannotReplayAnOldReturnRequest() = runTest {
        val owner = HomeFeaturedRailController(backgroundScope) { FeaturedTestData.result(it.folder.id) }
        owner.configure(FeaturedTestData.context(), FeaturedTestData.collection()); owner.setPageActive(true); owner.setVisible(true); runCurrent()
        owner.prepareBrowse(owner.state.value.selected!!.tabId); owner.setPageActive(false)
        owner.configure(FeaturedTestData.context().copy(language = "fr"), FeaturedTestData.collection())
        owner.setPageActive(true); runCurrent(); assertEquals(0L, owner.state.value.returnFocusRequest)
    }

    @Test fun previewSizeCacheCapacityExpiryAndDayBoundaryAreBounded() = runTest {
        var calls = 0; var clock = 0L; var day = LocalDate.of(2026, 11, 17)
        val owner = HomeFeaturedRailController(backgroundScope, nowMillis = { clock }, today = { day }) {
            calls++; HomeFeaturedLoadResult(List(40) { index -> FeaturedTestData.entry("${it.folder.id}-$index") })
        }
        val collection = FeaturedTestData.collection().copy(folders = List(14) { CollectionFolder("$it", "Folder $it") })
        owner.configure(FeaturedTestData.context(), collection); owner.setPageActive(true); owner.setVisible(true); runCurrent()
        val choices = owner.state.value.choices
        choices.drop(1).forEach { owner.select(it.tabId); runCurrent() }
        assertEquals(20, owner.state.value.entries.size); assertEquals(14, calls)
        owner.select(choices[0].tabId); runCurrent(); assertEquals(15, calls)
        clock = 3_600_001L; owner.select(choices[0].tabId); runCurrent(); assertEquals(16, calls)
        day = day.plusDays(1); owner.select(choices[0].tabId); runCurrent(); assertEquals(17, calls)
    }
}
