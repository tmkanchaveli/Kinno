package com.nuvio.tv.ui.screens.home

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class HomeDetailPrefetchTest {
    @Test fun keepsTwoRequestsAndOnlyLatestPendingWithoutRestartingSharedWork() = runTest {
        val prefetch = HomeDetailPrefetch(this, StandardTestDispatcher(testScheduler))
        val gate = CompletableDeferred<Unit>()
        val starts = mutableListOf<String>()
        fun request(key: String) = prefetch.request(key) { starts += key; gate.await(); true }
        request("a"); request("b"); request("a"); request("obsolete"); request("latest")
        runCurrent()
        assertEquals(listOf("a", "b"), starts)
        gate.complete(Unit); runCurrent()
        assertEquals(listOf("a", "b", "latest"), starts)
        request("a"); request("latest"); runCurrent()
        assertEquals(3, starts.size)
    }

    @Test fun hideDropsPendingAndBlocksNewStartsWhileSharedWaitersFinish() = runTest {
        val prefetch = HomeDetailPrefetch(this, StandardTestDispatcher(testScheduler))
        val gate = CompletableDeferred<Unit>()
        val starts = mutableListOf<String>()
        fun request(key: String) = prefetch.request(key) { starts += key; gate.await(); true }
        request("a"); request("b"); request("dropped"); runCurrent()
        prefetch.setActive(false); request("hidden"); gate.complete(Unit); runCurrent()
        assertEquals(listOf("a", "b"), starts)
        prefetch.setActive(true); request("a"); request("resumed"); runCurrent()
        assertEquals(listOf("a", "b", "resumed"), starts)
    }

    @Test fun failuresAndExceptionsRemainRetryable() = runTest {
        val prefetch = HomeDetailPrefetch(this, StandardTestDispatcher(testScheduler))
        var starts = 0
        prefetch.request("item") { starts++; false }; runCurrent()
        prefetch.request("item") { starts++; error("Synthetic unavailable provider") }; runCurrent()
        prefetch.request("item") { starts++; true }; runCurrent()
        prefetch.request("item") { starts++; true }; runCurrent()
        assertEquals(3, starts)
    }

    @Test fun clearingOldGenerationCannotCompleteOrDeleteYoungerSameKey() = runTest {
        val prefetch = HomeDetailPrefetch(this, StandardTestDispatcher(testScheduler))
        val oldGate = CompletableDeferred<Unit>()
        val newGate = CompletableDeferred<Unit>()
        var starts = 0
        prefetch.request("same") { starts++; withContext(NonCancellable) { oldGate.await() }; true }
        runCurrent(); prefetch.clear()
        prefetch.request("same") { starts++; newGate.await(); true }; runCurrent()
        oldGate.complete(Unit); runCurrent()
        prefetch.request("same") { starts++; true }; runCurrent()
        assertEquals(2, starts)
        newGate.complete(Unit); runCurrent()
        prefetch.request("same") { starts++; true }; runCurrent()
        assertEquals(2, starts)
    }

    @Test fun completedCacheStaysBoundedAndClearAllowsFreshCatalogRequests() = runTest {
        val prefetch = HomeDetailPrefetch(this, StandardTestDispatcher(testScheduler))
        var starts = 0
        repeat(65) { index -> prefetch.request("$index") { starts++; true }; runCurrent() }
        prefetch.request("0") { starts++; true }; runCurrent()
        assertEquals(66, starts)
        prefetch.clear(); prefetch.request("64") { starts++; true }; runCurrent()
        assertEquals(67, starts)
    }
}
