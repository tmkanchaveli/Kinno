package com.nuvio.tv.core.tracking

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ForkTrackerDispatchTest {
    private val movie = TrackingScrobbleEvent(
        TrackingMediaReference(TrackingMediaKind.MOVIE, ids = TrackingExternalIds(tmdb = 603L)), 42.0
    )

    @Test
    fun `live channel type and live content id are excluded from every dispatch path`() = runTest {
        for (catalog in listOf(TrackingCatalogReference("provider:channel", "CHANNEL"), TrackingCatalogReference("livetv:abc", "movie"))) {
            val live = movie.copy(media = movie.media.copy(catalog = catalog))
            val providers = TrackingProviderId.entries.map { Recorder(it, restart = true, stopPaused = true) }
            var restartRead = false
            TrackingScrobbleAction.entries.forEach { action ->
                assertTrue(dispatchTrackingScrobble(providers, action, live).isEmpty())
                assertTrue(dispatchTrackingSeekScrobble(providers, action, live).isEmpty())
            }
            assertTrue(dispatchTrackingStopWhenLeftPaused(providers, live).isEmpty())
            assertTrue(dispatchTrackingSeekRestart(providers, live) { restartRead = true; movie }.isEmpty())
            assertTrue(providers.all { it.calls.isEmpty() })
            assertTrue(!restartRead)
        }
    }

    @Test
    fun `leaving paused sends a stop only to Floppy and respects provider exclusions`() = runTest {
        val providers = TrackingProviderId.entries.map { Recorder(it, stopPaused = it == TrackingProviderId.FLOPPY) }
        dispatchTrackingStopWhenLeftPaused(providers, movie)
        providers.forEach { provider ->
            assertEquals(
                if (provider.providerId == TrackingProviderId.FLOPPY) listOf(TrackingScrobbleAction.STOP) else emptyList(),
                provider.calls.map { it.first }
            )
            provider.calls.clear()
        }
        dispatchTrackingStopWhenLeftPaused(providers, movie.copy(skippedProviders = setOf(TrackingProviderId.FLOPPY)))
        assertTrue(providers.all { it.calls.isEmpty() })
    }

    @Test
    fun `seek restart waits for each providers stop without waiting for slower providers`() = runTest {
        val slowStopped = CompletableDeferred<Unit>()
        val releaseSlow = CompletableDeferred<Unit>()
        val fastStarted = CompletableDeferred<Unit>()
        val slow = Recorder(TrackingProviderId.FLOPPY, restart = true) { action ->
            if (action == TrackingScrobbleAction.STOP) {
                slowStopped.complete(Unit)
                releaseSlow.await()
            }
        }
        val fast = Recorder(TrackingProviderId.TRAKT, restart = true) { action ->
            if (action == TrackingScrobbleAction.START) fastStarted.complete(Unit)
        }
        val unrelated = Recorder(TrackingProviderId.WETRAKR)
        val result = async { dispatchTrackingSeekRestart(listOf(slow, fast, unrelated), movie) { movie.copy(progressPercent = 61.0) } }
        slowStopped.await()
        fastStarted.await()
        assertEquals(listOf(TrackingScrobbleAction.STOP), slow.calls.map { it.first })
        assertEquals(listOf(TrackingScrobbleAction.STOP, TrackingScrobbleAction.START), fast.calls.map { it.first })
        assertTrue(unrelated.calls.isEmpty())
        releaseSlow.complete(Unit)
        assertTrue(result.await().isEmpty())
        assertEquals(listOf(TrackingScrobbleAction.STOP, TrackingScrobbleAction.START), slow.calls.map { it.first })
        assertEquals(61.0, slow.calls.last().second.progressPercent, 0.0)
    }

    @Test
    fun `seek restart does not start after playback becomes live or stops`() = runTest {
        val provider = Recorder(TrackingProviderId.FLOPPY, restart = true)
        val live = movie.copy(media = movie.media.copy(catalog = TrackingCatalogReference("livetv:abc", "channel")))
        dispatchTrackingSeekRestart(listOf(provider), movie) { live }
        dispatchTrackingSeekRestart(listOf(provider), movie) { null }
        assertEquals(listOf(TrackingScrobbleAction.STOP, TrackingScrobbleAction.STOP), provider.calls.map { it.first })
    }

    @Test
    fun `excluded providers receive neither regular events nor seek stop and restart`() = runTest {
        val skipped = Recorder(TrackingProviderId.FLOPPY, restart = true)
        val active = Recorder(TrackingProviderId.TRAKT, restart = true)
        val event = movie.copy(skippedProviders = setOf(TrackingProviderId.FLOPPY))
        dispatchTrackingScrobble(listOf(skipped, active), TrackingScrobbleAction.PAUSE, event)
        dispatchTrackingSeekRestart(listOf(skipped, active), event) { movie }
        assertTrue(skipped.calls.isEmpty())
        assertEquals(listOf(TrackingScrobbleAction.PAUSE, TrackingScrobbleAction.STOP, TrackingScrobbleAction.START), active.calls.map { it.first })
    }

    private class Recorder(
        override val providerId: TrackingProviderId,
        restart: Boolean = false,
        stopPaused: Boolean = false,
        private val onCall: suspend (TrackingScrobbleAction) -> Unit = {}
    ) : TrackingScrobbler {
        override val seekScrobblePolicy = if (restart) TrackingSeekScrobblePolicy.STOP_AND_RESTART else TrackingSeekScrobblePolicy.NONE
        val calls = mutableListOf<Pair<TrackingScrobbleAction, TrackingScrobbleEvent>>()
        override val stopsWhenLeftPaused = stopPaused
        override suspend fun scrobble(action: TrackingScrobbleAction, event: TrackingScrobbleEvent) {
            calls += action to event
            onCall(action)
        }
    }
}
