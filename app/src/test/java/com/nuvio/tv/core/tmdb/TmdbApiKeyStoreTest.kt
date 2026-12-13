package com.nuvio.tv.core.tmdb

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

class TmdbApiKeyStoreTest {
    @Test fun `save and clear update public state without exposing credentials`() = runTest {
        val storage = MemoryTmdbKeys()
        val store = TmdbApiKeyStore(storage)
        store.ensureLoaded()
        assertFalse(store.state.value.isConfigured)
        store.saveKey(TEST_KEY_A)
        assertTrue(store.state.value.isConfigured)
        assertTrue(store.state.value.hasUserKey)
        assertEquals(1L, store.state.value.revision)
        assertFalse(store.state.value.toString().contains(TEST_KEY_A))
        assertFalse(store.snapshot().toString().contains(TEST_KEY_A))
        store.clearKey()
        assertFalse(store.state.value.isConfigured)
        assertNull(storage.value)
        assertEquals(2L, store.state.value.revision)
    }

    @Test fun `failed persistence retains previous effective key and generation`() = runTest {
        val storage = MemoryTmdbKeys(TEST_KEY_A)
        val store = TmdbApiKeyStore(storage)
        store.ensureLoaded()
        val before = store.snapshot()
        storage.failWrites = true
        val error = runCatching { store.saveKey(TEST_KEY_B) }.exceptionOrNull()
        assertTrue(error is IOException)
        // Coroutine stack-trace recovery may add another copy of the safe public exception.
        val errors = generateSequence(error) { it.cause }.toList()
        assertTrue(errors.all { it.message == "Unable to save TMDB API key" })
        assertTrue(errors.none { it.toString().contains(TEST_KEY_A) || it.toString().contains(TEST_KEY_B) })
        assertTrue(store.isCurrent(before))
        assertTrue(store.snapshot().key == TEST_KEY_A)
        storage.failWrites = false
        store.saveKey(TEST_KEY_B)
        assertFalse(store.isCurrent(before))
        assertTrue(store.snapshot().key == TEST_KEY_B)
    }

    @Test fun `corrupt ciphertext fails closed and is retained until deliberate replacement`() = runTest {
        val storage = MemoryTmdbKeys(TEST_KEY_A).apply { failReads = true }
        val store = TmdbApiKeyStore(storage, TEST_KEY_B)
        store.ensureLoaded()
        assertTrue(store.state.value.storageError)
        assertFalse(store.state.value.isConfigured)
        assertTrue(storage.value == TEST_KEY_A)
        store.saveKey(TEST_KEY_B)
        assertFalse(store.state.value.storageError)
        assertTrue(store.state.value.hasUserKey)
    }

    @Test fun `clearing a user override restores only an explicitly configured fallback`() = runTest {
        val store = TmdbApiKeyStore(MemoryTmdbKeys(TEST_KEY_A), TEST_KEY_B)
        store.ensureLoaded()
        store.clearKey()
        assertTrue(store.state.value.isConfigured)
        assertFalse(store.state.value.hasUserKey)
        assertTrue(store.snapshot().key == TEST_KEY_B)
    }

    @Test fun `invalid input never touches persistence or public state`() = runTest {
        val storage = MemoryTmdbKeys()
        val store = TmdbApiKeyStore(storage)
        store.ensureLoaded()
        val before = store.state.value
        assertTrue(runCatching { store.saveKey("not-a-key") }.exceptionOrNull() is IllegalArgumentException)
        assertEquals(before, store.state.value)
        assertEquals(0, storage.writes)
    }

    @Test fun `key change cancels prior work and late work retains its old cache namespace`() = runTest {
        val store = TmdbApiKeyStore(MemoryTmdbKeys(TEST_KEY_A))
        store.ensureLoaded()
        val started = CompletableDeferred<String>()
        val release = CompletableDeferred<Unit>()
        val oldTask = async {
            store.withConfiguration {
                val oldNamespace = store.cacheKey("network")
                started.complete(oldNamespace)
                // Model a third-party operation which ignores cancellation and completes late.
                withContext(NonCancellable) {
                    release.await()
                    assertEquals(oldNamespace, store.cacheKey("network"))
                }
                "stale result"
            }
        }
        val oldNamespace = started.await()
        store.saveKey(TEST_KEY_B)
        val newNamespace = store.withConfiguration { store.cacheKey("network") }
        assertNotEquals(oldNamespace, newNamespace)
        release.complete(Unit)
        assertTrue(runCatching { oldTask.await() }.exceptionOrNull() is CancellationException)
    }

    @Test fun `same key save is a no op but A B A changes remain distinct`() = runTest {
        val storage = MemoryTmdbKeys(TEST_KEY_A)
        val store = TmdbApiKeyStore(storage)
        store.ensureLoaded()
        val first = store.snapshot()
        store.saveKey(TEST_KEY_A)
        assertEquals(0, storage.writes)
        store.saveKey(TEST_KEY_B)
        store.saveKey(TEST_KEY_A)
        assertFalse(store.isCurrent(first))
        assertEquals(2L, store.state.value.revision)
    }
}

internal const val TEST_KEY_A = "11111111111111111111111111111111"
internal const val TEST_KEY_B = "22222222222222222222222222222222"

internal class MemoryTmdbKeys(var value: String? = null) : TmdbApiKeyPersistence {
    var failReads = false
    var failWrites = false
    var writes = 0
    override fun read(): String? {
        if (failReads) throw IOException("Synthetic read failure")
        return value
    }
    override fun write(value: String?) {
        if (failWrites) throw IOException("Synthetic write failure")
        writes++
        this.value = value
    }
}
