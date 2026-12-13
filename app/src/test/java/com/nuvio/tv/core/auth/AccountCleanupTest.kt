package com.nuvio.tv.core.auth

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class AccountCleanupTest {
    @Test fun aBrokenCredentialStoreDoesNotSkipOtherStoresAndTheResetCanRetry() = runTest {
        var fail = true
        val visited = mutableListOf<String>()
        val failure = IllegalStateException("credential write failed")
        val steps = listOf<suspend () -> Unit>(
            { visited.add("first") },
            { visited.add("broken"); if (fail) throw failure },
            { visited.add("last") }
        )
        assertSame(failure, runCatching { runAccountCleanupSteps(steps) }.exceptionOrNull())
        assertEquals(listOf("first", "broken", "last"), visited)
        fail = false
        visited.clear()
        runAccountCleanupSteps(steps)
        assertEquals(listOf("first", "broken", "last"), visited)
    }

    @Test fun cancellationLeavesResetPending() = runTest {
        val cancellation = CancellationException()
        val steps = listOf<suspend () -> Unit>({ throw cancellation }, { error("cancelled reset continued") })
        assertSame(cancellation, runCatching { runAccountCleanupSteps(steps) }.exceptionOrNull())
    }
}
