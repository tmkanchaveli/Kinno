package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.player.PlaybackProgressWrites
import com.nuvio.tv.domain.model.WatchProgress
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackProgressWritesTest {
    private val complete = WatchProgress(
        contentId = "movie", contentType = "movie", name = "Test", videoId = "movie", poster = null,
        backdrop = null, logo = null, season = null, episode = null, episodeTitle = null,
        position = 10_000, duration = 10_000, lastWatched = 1
    )
    private val partial = complete.copy(position = 2_000)

    @Test
    fun retriesFinalIoFailureEvenWhenNoFurtherPlayerEventArrives() = runTest {
        val writes = PlaybackProgressWrites()
        var attempts = 0
        val saved = writes.save(complete) {
            if (++attempts == 1) throw IOException()
        }
        assertEquals(complete, saved)
        assertEquals(2, attempts)
        assertNull(writes.save(partial) { error("Stale sample overwrote the completion") })
    }

    @Test
    fun failedCompletionIsRetriedUsingTheOriginalPosition() = runTest {
        val writes = PlaybackProgressWrites()
        assertTrue(runCatching { writes.save(complete) { throw IOException() } }.isFailure)
        assertEquals(complete, writes.save(partial) { assertEquals(complete, it) })
    }

    @Test
    fun overlappingFinalEventsWriteOnlyOnce() = runTest {
        val writes = PlaybackProgressWrites()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val first = launch { writes.save(complete) { entered.complete(Unit); release.await() } }
        entered.await()
        val second = launch { assertNull(writes.save(complete) { error("Duplicate completion") }) }
        release.complete(Unit)
        first.join()
        second.join()
    }
}
