package com.nuvio.tv.data.floppy

import com.nuvio.tv.core.tracking.TrackingExternalIds
import com.nuvio.tv.core.tracking.TrackingHistoryItem
import com.nuvio.tv.core.tracking.TrackingMediaKind
import com.nuvio.tv.core.tracking.TrackingMediaReference
import com.nuvio.tv.core.tracking.TrackingScrobbleAction
import com.nuvio.tv.core.tracking.TrackingScrobbleEvent
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FloppyForkSafetyTest {
    private val movie = TrackingMediaReference(TrackingMediaKind.MOVIE, ids = TrackingExternalIds(tmdb = 603L))

    @Test
    fun `public servers require https even when http is explicitly supplied`() {
        listOf("floppy.example.com", "8.8.8.8", "172.32.0.1", "[2001:db8::1]", "134744072", "0x08080808").forEach { host ->
            assertNull(host, normalizeFloppyServerUrl("http://$host"))
            assertEquals("https://$host", normalizeFloppyServerUrl("https://$host"))
        }
        assertEquals("http://192.168.1.20:8000", normalizeFloppyServerUrl("http://192.168.1.20:8000"))
        assertEquals("http://floppy.local", normalizeFloppyServerUrl("http://floppy.local"))
    }

    @Test
    fun `saved public http credentials cannot bypass the request guard`() {
        val engine = OkHttpFloppyEngine(OkHttpClient(), "test")
        try {
            engine.buildRequest(FloppyHttpRequest("http://floppy.example.com", FloppyHttpMethod.GET, "/api/v1/sync/connections/", "test-token"))
            fail("Unsafe request must not be built")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test
    fun `public http sign in fails before sending a token or registration`() = runTest {
        val h = FloppyTestHarness()
        try {
            h.auth.connectWithToken("http://floppy.example.com", "test-token")
            fail("Expected address validation")
        } catch (error: FloppyAuthException) {
            assertEquals(FloppyAuthError.INVALID_ADDRESS, error.error)
        }
        try {
            h.auth.startDeviceAuthorization("http://floppy.example.com")
            fail("Expected address validation")
        } catch (error: FloppyAuthException) {
            assertEquals(FloppyAuthError.INVALID_ADDRESS, error.error)
        }
        assertTrue(h.engine.requests.isEmpty())
    }

    @Test
    fun `a replacement server or account cannot reuse old server deletion records`() {
        val h = connected()
        h.ledger.record(1, 603L, 1_000L)
        h.ledger.record(2, 603L, 2_000L)
        assertTrue(h.store.authorize(FloppyCredentials("https://other.example.com", "other-account"), h.store.scope()))
        assertTrue(h.ledger.stamps(1, 603L).isEmpty())
        assertEquals(listOf(2_000L), h.ledger.stamps(2, 603L))
        h.ledger.record(1, 603L, 3_000L)
        assertTrue(h.store.authorize(FloppyCredentials("https://other.example.com", "third-account"), h.store.scope()))
        assertTrue(h.ledger.stamps(1, 603L).isEmpty())
    }

    @Test
    fun `token refresh retains records while disconnect and profile deletion clear them`() {
        val h = connected()
        h.ledger.record(1, 603L, 1_000L)
        val previous = requireNotNull(h.store.authorization())
        assertTrue(h.store.refreshCredentials(previous.credentials.copy(accessToken = "refreshed-token"), previous))
        assertEquals(listOf(1_000L), h.ledger.stamps(1, 603L))
        assertTrue(h.store.clearAuth())
        assertTrue(h.ledger.stamps(1, 603L).isEmpty())
        h.ledger.record(1, 603L, 1_000L)
        h.ledger.record(2, 603L, 2_000L)
        h.store.removeProfile(2)
        assertTrue(h.ledger.stamps(2, 603L).isEmpty())
        assertEquals(listOf(1_000L), h.ledger.stamps(1, 603L))
        h.store.clearAllProfiles()
        assertTrue(h.ledger.stamps(1, 603L).isEmpty())
    }

    @Test
    fun `failed ledger cleanup does not publish replacement credentials`() {
        val persistence = FakeFloppyPersistence()
        val ledgerPersistence = object : FloppyAuthPersistence {
            var failWrites = false
            override fun read(profileId: Int): String? = null
            override fun write(profileId: Int, value: String?) {
                if (failWrites) throw IOException("test persistence failure")
            }
            override fun clear() = Unit
        }
        val store = FloppyAuthStore(persistence, ledger = FloppyPlayLedger(ledgerPersistence))
        store.authorize(FloppyCredentials("https://first.example.com", "first-token"), store.scope())
        ledgerPersistence.failWrites = true
        try {
            store.authorize(FloppyCredentials("https://second.example.com", "second-token"), store.scope())
            fail("Expected persistence failure")
        } catch (_: IOException) {
        }
        assertEquals("https://first.example.com", store.state.value.serverUrl)
        assertEquals("first-token", store.authorization()!!.credentials.accessToken)
    }

    @Test
    fun `profile selection and startup readiness gate scrobbles and manual marks`() = runTest {
        val h = connected()
        h.floppyServer()
        val profile = MutableStateFlow(2)
        val ready = MutableStateFlow(true)
        val scrobbler = FloppyTrackingScrobbler(h.store, h.api, h.ledger, profile, ready)
        val writer = FloppyTrackingHistoryWriter(h.store, h.api, h.ledger, profile, ready)
        scrobbler.scrobble(TrackingScrobbleAction.START, TrackingScrobbleEvent(movie, 5.0))
        assertFalse(writer.isConnected.first())
        assertEquals(0, writer.addToHistory(1, listOf(TrackingHistoryItem(movie))).attemptedCount)
        assertTrue(h.engine.requests.isEmpty())

        profile.value = 1
        ready.value = false
        scrobbler.scrobble(TrackingScrobbleAction.START, TrackingScrobbleEvent(movie, 5.0))
        assertFalse(writer.isConnected.first())
        assertEquals(0, writer.removeFromHistory(1, listOf(movie)).attemptedCount)
        assertTrue(h.engine.requests.isEmpty())

        ready.value = true
        assertTrue(writer.isConnected.first())
        scrobbler.scrobble(TrackingScrobbleAction.START, TrackingScrobbleEvent(movie, 5.0))
        assertEquals(1, h.engine.requests.size)
    }

    @Test
    fun `an old account response cannot populate the replacement accounts play ledger`() = runTest {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val ledger = FloppyPlayLedger(FakeFloppyPersistence())
        val store = FloppyAuthStore(FakeFloppyPersistence(), ledger = ledger)
        store.authorize(FloppyCredentials("https://first.example.com", "first-token"), store.scope())
        val engine = FloppyHttpEngine {
            started.complete(Unit)
            finish.await()
            FloppyHttpResponse(201, "{}")
        }
        val auth = FloppyAuthRepository(engine, store, "Fork Test")
        val scrobbler = FloppyTrackingScrobbler(store, FloppyApiClient(engine, auth, store), ledger)
        val result = async { runCatching { scrobbler.scrobble(TrackingScrobbleAction.STOP, TrackingScrobbleEvent(movie, 90.0)) } }
        started.await()
        store.authorize(FloppyCredentials("https://second.example.com", "second-token"), store.scope())
        finish.complete(Unit)
        assertTrue(result.await().exceptionOrNull() is FloppyAccountChangedException)
        assertTrue(ledger.stamps(1, 603L).isEmpty())
        assertEquals("second-token", store.authorization()!!.credentials.accessToken)
    }

    private fun connected() = FloppyTestHarness().also {
        it.store.authorize(FloppyCredentials(FloppyTestHarness.SERVER, "test-token"), it.store.scope())
    }

    @Test
    fun `a queued event from another player profile is not sent to the current account`() = runTest {
        val h = connected()
        h.floppyServer()
        h.store.selectProfile(2)
        h.store.authorize(FloppyCredentials(FloppyTestHarness.SERVER, "profile-two-token"), h.store.scope())
        val scrobbler = FloppyTrackingScrobbler(h.store, h.api, h.ledger, MutableStateFlow(2), MutableStateFlow(true))
        scrobbler.scrobble(TrackingScrobbleAction.STOP, TrackingScrobbleEvent(movie, 90.0, profileId = 1))
        assertTrue(h.engine.requests.isEmpty())
        assertTrue(h.ledger.stamps(2, 603L).isEmpty())
        scrobbler.scrobble(TrackingScrobbleAction.START, TrackingScrobbleEvent(movie, 10.0, profileId = 2))
        assertEquals("profile-two-token", h.engine.requests.single().accessToken)
    }
}
