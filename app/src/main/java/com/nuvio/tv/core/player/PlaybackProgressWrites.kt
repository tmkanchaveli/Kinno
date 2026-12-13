package com.nuvio.tv.core.player

import com.nuvio.tv.domain.model.WatchProgress
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One playback instance. A late position sample retries a pending completion after a write failure. */
internal class PlaybackProgressWrites {
    private val mutex = Mutex()
    private var pendingCompletion: WatchProgress? = null
    private var completed = false

    suspend fun save(sample: WatchProgress, persist: suspend (WatchProgress) -> Unit): WatchProgress? =
        mutex.withLock {
            if (completed) return@withLock null
            if (sample.isCompleted()) pendingCompletion = sample
            val target = pendingCompletion ?: sample
            persistWithCompletionRetry(pendingCompletion != null) { persist(target) }
            if (pendingCompletion != null) {
                completed = true
                pendingCompletion = null
            }
            target
        }
}

internal suspend inline fun persistWithCompletionRetry(completed: Boolean, persist: () -> Unit) {
    try {
        persist()
    } catch (failure: IOException) {
        if (!completed) throw failure
        // The final event may be the last write before the player closes.
        delay(250L)
        persist()
    }
}
