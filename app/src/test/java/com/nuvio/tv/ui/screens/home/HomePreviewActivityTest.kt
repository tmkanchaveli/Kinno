package com.nuvio.tv.ui.screens.home

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class HomePreviewActivityTest {
    @Test fun cancelledSameItemCleanupCannotEraseResumedOwnershipOrMarkFailure() = runTest {
        val activity = HomePreviewActivity()
        val cleanupGate = CompletableDeferred<Unit>()
        val oldGeneration = activity.generation
        var pendingId: String? = "same-item"
        var failed = false
        val old = launch {
            try { awaitCancellation() } finally {
                withContext(NonCancellable) { cleanupGate.await() }
                if (activity.owns(oldGeneration)) { pendingId = null; failed = true }
            }
        }
        runCurrent()
        assertTrue(activity.setActive(false))
        pendingId = null
        old.cancel()
        runCurrent()
        assertTrue(activity.setActive(true))
        val resumedGeneration = activity.generation
        pendingId = "same-item"
        cleanupGate.complete(Unit)
        old.join()
        assertEquals("same-item", pendingId)
        assertFalse(failed)
        assertFalse(activity.owns(oldGeneration))
        assertTrue(activity.owns(resumedGeneration))
    }

    @Test fun repeatedActivitySignalDoesNotInvalidateCurrentPreview() {
        val activity = HomePreviewActivity()
        val generation = activity.generation
        assertFalse(activity.setActive(true))
        assertTrue(activity.owns(generation))
        activity.setActive(false)
        val hiddenGeneration = activity.generation
        assertFalse(activity.setActive(false))
        assertEquals(hiddenGeneration, activity.generation)
        assertFalse(activity.owns(hiddenGeneration))
    }
}
