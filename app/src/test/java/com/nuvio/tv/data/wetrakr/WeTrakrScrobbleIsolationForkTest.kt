package com.nuvio.tv.data.wetrakr

import com.nuvio.tv.core.tracking.TrackingExternalIds
import com.nuvio.tv.core.tracking.TrackingMediaKind
import com.nuvio.tv.core.tracking.TrackingMediaReference
import com.nuvio.tv.core.tracking.TrackingScrobbleAction
import com.nuvio.tv.core.tracking.TrackingScrobbleEvent
import io.mockk.coEvery
import io.mockk.Called
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.Test

class WeTrakrScrobbleIsolationForkTest {
    private val movie = TrackingMediaReference(TrackingMediaKind.MOVIE, ids = TrackingExternalIds(tmdb = 603L))

    @Test
    fun `a queued player event cannot write to another current profile`() = runTest {
        val h = WeTrakrHarness()
        h.store.selectProfile(2)
        h.signIn()
        val sync = mockk<WeTrakrSyncRepository>()
        val service = mockk<WeTrakrScrobbleService>()
        WeTrakrTrackingScrobbler(h.store, sync, service).scrobble(
            TrackingScrobbleAction.STOP, TrackingScrobbleEvent(movie, 95.0, profileId = 1)
        )
        verify { service wasNot Called }
        verify { sync wasNot Called }
    }

    @Test
    fun `changing account during sync loading discards the pending player event`() = runTest {
        val h = WeTrakrHarness()
        h.signIn()
        val sync = mockk<WeTrakrSyncRepository>()
        val service = mockk<WeTrakrScrobbleService>()
        coEvery { sync.ensureLoaded() } coAnswers {
            h.signIn(WeTrakrUser(84, "replacement"))
            null
        }
        every { sync.currentScope() } answers { h.store.scope() }
        WeTrakrTrackingScrobbler(h.store, sync, service).scrobble(
            TrackingScrobbleAction.STOP, TrackingScrobbleEvent(movie, 95.0, profileId = 1)
        )
        verify { service wasNot Called }
    }
}
