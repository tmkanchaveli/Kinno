package com.nuvio.tv.data.repository

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.TestPreferencesStore
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.data.local.AuthSessionNoticeDataStore
import com.nuvio.tv.data.local.TraktAuthDataStore
import com.nuvio.tv.data.local.TraktAuthState
import com.nuvio.tv.data.remote.api.TraktApi
import com.nuvio.tv.data.remote.dto.trakt.TraktDeviceCodeResponseDto
import com.nuvio.tv.data.remote.dto.trakt.TraktTokenResponseDto
import com.nuvio.tv.data.remote.dto.trakt.TraktUserDto
import com.nuvio.tv.data.remote.dto.trakt.TraktUserSettingsResponseDto
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response

class TraktAuthServiceTest {
    @Test
    fun `refresh token 400 clears credentials and prevents another refresh`() = runTest {
        val traktApi = mockk<TraktApi>()
        val traktAuthDataStore = mockk<TraktAuthDataStore> { every { activeProfileId } returns 1 }
        var authState = authenticatedState()

        coEvery { traktAuthDataStore.sessionState(1) } answers { authState }
        coEvery { traktAuthDataStore.getCurrentState(1) } answers { authState }
        coEvery { traktAuthDataStore.clearAuthIfCurrent(any(), 1) } answers {
            authState = TraktAuthState()
            true
        }
        coEvery { traktApi.refreshToken(any()) } returns Response.error(400, "invalid_grant".toResponseBody())

        val service = service(
            context = mockk<Context>(relaxed = true),
            traktApi = traktApi,
            traktAuthDataStore = traktAuthDataStore
        )

        assertFalse(service.refreshTokenIfNeeded(force = true))
        assertFalse(service.refreshTokenIfNeeded(force = true))

        coVerify(exactly = 1) { traktApi.refreshToken(any()) }
        coVerify(exactly = 1) { traktAuthDataStore.clearAuthIfCurrent(any(), 1) }
        assertFalse(authState.isAuthenticated)
    }

    @Test
    fun `refresh token server error keeps credentials and allows a later retry`() = runTest {
        val api = mockk<TraktApi>()
        val store = mockk<TraktAuthDataStore> { every { activeProfileId } returns 1 }
        val state = authenticatedState()
        coEvery { store.sessionState(1) } returns state
        coEvery { store.getCurrentState(1) } returns state
        coEvery { api.refreshToken(any()) } returns Response.error(503, "unavailable".toResponseBody())
        val service = service(traktApi = api, traktAuthDataStore = store)

        assertFalse(service.refreshTokenIfNeeded(force = true))
        assertFalse(service.refreshTokenIfNeeded(force = true))

        coVerify(exactly = 2) { api.refreshToken(any()) }
        coVerify(exactly = 0) { store.clearAuthIfCurrent(any(), 1) }
        assertEquals(state, store.sessionState(1))
    }

    @Test
    fun `missing client configuration makes no refresh request and preserves stored credentials`() = runTest {
        val api = mockk<TraktApi>()
        val store = mockk<TraktAuthDataStore> { every { activeProfileId } returns 1 }
        val service = service(traktApi = api, traktAuthDataStore = store, configured = false)

        assertFalse(service.refreshTokenIfNeeded(force = true))
        coVerify(exactly = 0) { api.refreshToken(any()) }
        coVerify(exactly = 0) { store.sessionState(1) }
        coVerify(exactly = 0) { store.getCurrentState(1) }
        coVerify(exactly = 0) { store.clearAuthIfCurrent(any(), 1) }
    }

    @Test
    fun `successful refresh saves rotated tokens and a valid token skips another refresh`() = runTest {
        val api = mockk<TraktApi>()
        val store = mockk<TraktAuthDataStore> { every { activeProfileId } returns 1 }
        var state = authenticatedState()
        val token = TraktTokenResponseDto("fixture-new-access", "bearer", 3600,
            "fixture-new-refresh", createdAt = 9_000_000_000L)
        coEvery { store.sessionState(1) } answers { state }
        coEvery { store.getCurrentState(1) } answers { state }
        coEvery { api.refreshToken(any()) } returns Response.success(token)
        coEvery { store.rotateToken(token, any(), 1) } answers {
            state = TraktAuthState(accessToken = token.accessToken, refreshToken = token.refreshToken,
                tokenType = token.tokenType, createdAt = token.createdAt, expiresIn = token.expiresIn, sessionId = state.sessionId)
            true
        }
        val service = service(traktApi = api, traktAuthDataStore = store)

        assertTrue(service.refreshTokenIfNeeded(force = true))
        assertTrue(service.refreshTokenIfNeeded())

        assertEquals("fixture-new-access", state.accessToken)
        assertEquals("fixture-new-refresh", state.refreshToken)
        coVerify(exactly = 1) { api.refreshToken(match { it.refreshToken == "refresh-token" }) }
        coVerify(exactly = 1) { store.rotateToken(token, any(), 1) }
        coVerify(exactly = 0) { store.clearAuthIfCurrent(any(), 1) }
    }

    @Test
    fun `rotated credentials go to the profile that started refresh`() = runTest {
        val profiles = TwoProfiles()
        profiles.seed()
        val api = mockk<TraktApi>()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val rotated = profiles.token("rotated")
        coEvery { api.refreshToken(match { it.refreshToken == profiles.first.refreshToken }) } coAnswers {
            started.complete(Unit)
            release.await()
            Response.success(rotated)
        }
        val service = service(traktApi = api, traktAuthDataStore = profiles.store)

        val refresh = async { service.refreshTokenIfNeeded(force = true) }
        started.await()
        profiles.active.value = 2
        release.complete(Unit)
        assertTrue(refresh.await())

        assertEquals(rotated.refreshToken, profiles.store.getCurrentState(1).refreshToken)
        assertEquals(profiles.second.refreshToken, profiles.store.getCurrentState(2).refreshToken)
        assertFalse(profiles.hasPendingNotice(1))
        assertFalse(profiles.hasPendingNotice(2))
    }

    @Test
    fun `invalid grant clears only the initiating profile and its circuit`() = runTest {
        val profiles = TwoProfiles()
        profiles.seed()
        val api = mockk<TraktApi>()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        coEvery { api.refreshToken(match { it.refreshToken == profiles.first.refreshToken }) } coAnswers {
            started.complete(Unit)
            release.await()
            Response.error(400, "invalid_grant".toResponseBody())
        }
        val service = service(traktApi = api, traktAuthDataStore = profiles.store)

        val refresh = async { service.refreshTokenIfNeeded(force = true) }
        started.await()
        profiles.active.value = 2
        release.complete(Unit)
        assertFalse(refresh.await())

        assertFalse(profiles.store.getCurrentState(1).isAuthenticated)
        assertEquals(profiles.second.refreshToken, profiles.store.getCurrentState(2).refreshToken)
        assertTrue(profiles.hasPendingNotice(1))
        assertFalse(profiles.hasPendingNotice(2))
        assertTrue(service.isCircuitClosed())
        profiles.active.value = 1
        assertFalse(service.isCircuitClosed())
        profiles.store.seedToken(profiles.first, 1)
        assertFalse(profiles.hasPendingNotice(1))
    }

    @Test
    fun `a lookup started by A uses A credentials when the HTTP request starts on B`() = runTest {
        val profiles = TwoProfiles()
        profiles.seed()
        val service = service(traktApi = mockk(), traktAuthDataStore = profiles.store)
        val lookupOwner = profiles.active.value
        profiles.active.value = 2

        val result = service.executeAuthorizedRequest(lookupOwner) { header -> Response.success(header) }

        assertEquals("Bearer " + profiles.first.accessToken, result?.body())
    }

    @Test
    fun `401 retry uses the original profile after switching while response is pending`() = runTest {
        val profiles = TwoProfiles()
        profiles.seed()
        val api = mockk<TraktApi>()
        val rotated = profiles.token("rotated")
        coEvery { api.refreshToken(match { it.refreshToken == profiles.first.refreshToken }) } returns Response.success(rotated)
        val service = service(traktApi = api, traktAuthDataStore = profiles.store)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val headers = mutableListOf<String>()

        val request = async {
            service.executeAuthorizedRequest { header ->
                headers.add(header)
                if (headers.size == 1) {
                    started.complete(Unit)
                    release.await()
                    Response.error<String>(401, "expired".toResponseBody())
                } else {
                    Response.success("ok")
                }
            }
        }
        started.await()
        profiles.active.value = 2
        release.complete(Unit)
        assertEquals("ok", request.await()?.body())

        assertEquals(listOf("Bearer " + profiles.first.accessToken, "Bearer " + rotated.accessToken), headers)
        assertEquals(profiles.second.refreshToken, profiles.store.getCurrentState(2).refreshToken)
    }

    @Test
    fun `refresh success after logout cannot restore the removed session`() = runTest {
        val profiles = TwoProfiles()
        profiles.seed()
        val api = mockk<TraktApi>()
        val started = CompletableDeferred<Unit>()
        val response = CompletableDeferred<Response<TraktTokenResponseDto>>()
        coEvery { api.refreshToken(any()) } coAnswers {
            started.complete(Unit)
            response.await()
        }
        val service = service(traktApi = api, traktAuthDataStore = profiles.store)

        val refresh = async { service.refreshTokenIfNeeded(force = true) }
        started.await()
        profiles.store.clearAuth(1)
        response.complete(Response.success(profiles.token("stale-refresh")))

        assertFalse(refresh.await())
        assertFalse(profiles.store.getCurrentState(1).isAuthenticated)
    }

    @Test
    fun `stale invalid grant cannot clear a new login even when the provider reuses tokens`() = runTest {
        val profiles = TwoProfiles()
        profiles.seed()
        val api = mockk<TraktApi>()
        val started = CompletableDeferred<Unit>()
        val response = CompletableDeferred<Response<TraktTokenResponseDto>>()
        coEvery { api.refreshToken(any()) } coAnswers {
            started.complete(Unit)
            response.await()
        }
        val service = service(traktApi = api, traktAuthDataStore = profiles.store)

        val previousSession = profiles.store.sessionState(1).sessionId
        val refresh = async { service.refreshTokenIfNeeded(force = true) }
        started.await()
        profiles.store.clearAuth(1)
        profiles.store.seedToken(profiles.first, 1)
        val newLogin = profiles.store.sessionState(1)
        assertTrue(newLogin.sessionId != null && previousSession != newLogin.sessionId)
        response.complete(Response.error(400, "invalid_grant".toResponseBody()))

        assertFalse(refresh.await())
        assertEquals(newLogin, profiles.store.getCurrentState(1))
        assertFalse(profiles.hasPendingNotice(1))
        assertTrue(service.isCircuitClosed())
    }

    @Test
    fun `401 from an old login cannot retry as the new account in the same profile`() = runTest {
        val profiles = TwoProfiles()
        profiles.seed()
        val api = mockk<TraktApi>()
        val service = service(traktApi = api, traktAuthDataStore = profiles.store)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val headers = mutableListOf<String>()
        val request = async {
            service.executeAuthorizedRequest { header ->
                headers.add(header)
                started.complete(Unit)
                release.await()
                Response.error<String>(401, "expired".toResponseBody())
            }
        }
        started.await()
        profiles.store.clearAuth(1)
        profiles.store.seedToken(profiles.token("new-account"), 1)
        val newLogin = profiles.store.getCurrentState(1)
        release.complete(Unit)

        assertFalse(request.await()?.isSuccessful == true)
        assertEquals(listOf("Bearer " + profiles.first.accessToken), headers)
        assertEquals(newLogin, profiles.store.getCurrentState(1))
        coVerify(exactly = 0) { api.refreshToken(any()) }
        assertTrue(service.isCircuitClosed())
    }

    @Test
    fun `approval for a cancelled device flow cannot overwrite a replacement login`() = runTest {
        val profiles = TwoProfiles()
        val store = profiles.store
        assertTrue(store.saveDeviceFlow(testDeviceCode("old-device"), store.sessionState(1), 1))
        val api = mockk<TraktApi>()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        coEvery { api.requestDeviceToken(match { it.code == "old-device" }) } coAnswers {
            started.complete(Unit)
            release.await()
            Response.success(profiles.first)
        }
        val service = service(traktApi = api, traktAuthDataStore = store)

        val approval = async { service.pollDeviceToken() }
        started.await()
        store.cancelDeviceFlow(1)
        store.seedToken(profiles.second, 1)
        val replacement = store.getCurrentState(1)
        release.complete(Unit)

        assertEquals(TraktTokenPollResult.Expired, approval.await())
        assertEquals(replacement, store.getCurrentState(1))
        coVerify(exactly = 0) { api.getUserSettings(any()) }
    }

    @Test
    fun `late settings response cannot change the new account name`() = runTest {
        val profiles = TwoProfiles()
        profiles.seed()
        val store = profiles.store
        val api = mockk<TraktApi>()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        coEvery { api.getUserSettings("Bearer " + profiles.first.accessToken) } coAnswers {
            started.complete(Unit)
            release.await()
            Response.success(TraktUserSettingsResponseDto(TraktUserDto(username = "Old name")))
        }
        val service = service(traktApi = api, traktAuthDataStore = store)

        val settings = async { service.fetchUserSettings() }
        started.await()
        store.clearAuth(1)
        store.seedToken(profiles.token("replacement"), 1)
        assertTrue(store.saveUser("New name", "new-name", store.getCurrentState(1), 1))
        release.complete(Unit)

        assertEquals(null, settings.await())
        val replacement = store.getCurrentState(1)
        assertEquals("New name", replacement.username)
        assertEquals("new-name", replacement.userSlug)
    }

    @Test
    fun `cancelled pending device code request cannot reinstate the flow`() = runTest {
        val profiles = TwoProfiles()
        val api = mockk<TraktApi>()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        coEvery { api.requestDeviceCode(any()) } coAnswers {
            started.complete(Unit)
            release.await()
            Response.success(testDeviceCode("cancelled"))
        }
        val service = service(traktApi = api, traktAuthDataStore = profiles.store)

        val code = async { service.startDeviceAuth() }
        started.await()
        profiles.store.cancelDeviceFlow(1)
        release.complete(Unit)

        assertTrue(code.await().isFailure)
        assertEquals(null, profiles.store.getCurrentState(1).deviceCode)
    }

    @Test
    fun `device login reuses the code then stores the approved account and its username`() = runTest {
        val profiles = TwoProfiles()
        val api = mockk<TraktApi>()
        val code = testDeviceCode("regular-login")
        coEvery { api.requestDeviceCode(any()) } returns Response.success(code)
        coEvery { api.requestDeviceToken(match { it.code == code.deviceCode }) } returnsMany listOf(
            Response.error(400, "pending".toResponseBody()), Response.success(profiles.first)
        )
        coEvery { api.getUserSettings("Bearer " + profiles.first.accessToken) } returns
            Response.success(TraktUserSettingsResponseDto(TraktUserDto(username = "Fixture viewer")))
        val service = service(traktApi = api, traktAuthDataStore = profiles.store)

        assertEquals(code.deviceCode, service.startDeviceAuth().getOrThrow().deviceCode)
        assertEquals(code.deviceCode, service.startDeviceAuth().getOrThrow().deviceCode)
        coVerify(exactly = 1) { api.requestDeviceCode(any()) }
        assertEquals(TraktTokenPollResult.Pending, service.pollDeviceToken())
        assertEquals(TraktTokenPollResult.Approved("Fixture viewer"), service.pollDeviceToken())
        val approved = profiles.store.getCurrentState(1)
        assertEquals("Fixture viewer", approved.username)
        assertEquals(profiles.first.refreshToken, approved.refreshToken)
        assertEquals(null, approved.deviceCode)
    }

    @Test
    fun `existing expired device code can be cleared after upgrading`() = runTest {
        val profiles = TwoProfiles()
        profiles.firstPrefs.edit { prefs ->
            prefs[stringPreferencesKey("device_code")] = "expired-legacy-code"
            prefs[longPreferencesKey("expires_at")] = 1
        }
        val legacy = profiles.store.sessionState(1)
        assertEquals("expired-legacy-code", legacy.deviceCode)
        assertTrue(legacy.sessionId != null)
        assertTrue(profiles.store.clearDeviceFlow(legacy, 1))
        assertEquals(null, profiles.store.getCurrentState(1).deviceCode)
    }

    private class TwoProfiles {
        val active = MutableStateFlow(1)
        val first = token("first")
        val second = token("second")
        private val profileManager = mockk<ProfileManager> { every { activeProfileId } returns active }
        val firstPrefs = TestPreferencesStore()
        private val secondPrefs = TestPreferencesStore()
        private val factory = mockk<ProfileDataStoreFactory> {
            every { get(1, "trakt_auth_store") } returns firstPrefs
            every { get(2, "trakt_auth_store") } returns secondPrefs
        }
        val store = TraktAuthDataStore(factory, profileManager)

        suspend fun hasPendingNotice(profileId: Int): Boolean {
            val preferences = if (profileId == 1) firstPrefs else secondPrefs
            return preferences.data.first()[AuthSessionNoticeDataStore.PENDING_TRAKT_NOTICE] == true
        }

        fun token(name: String) = TraktTokenResponseDto("access-" + name, "bearer", 3600,
            "refresh-" + name, createdAt = 9_000_000_000L)

        suspend fun seed() {
            store.seedToken(first, 1)
            store.seedToken(second, 2)
        }
    }

    private fun service(
        context: Context = mockk(relaxed = true),
        traktApi: TraktApi,
        traktAuthDataStore: TraktAuthDataStore,
        configured: Boolean = true,
    ): TraktAuthService = spyk(TraktAuthService(context, traktApi, traktAuthDataStore)).also {
        // The refresh tests model a configured client without depending on a developer's
        // ignored build properties or bundling real OAuth credentials in test fixtures.
        every { it.hasRequiredCredentials() } returns configured
    }

    private fun authenticatedState(): TraktAuthState {
        return TraktAuthState(
            accessToken = "access-token",
            refreshToken = "refresh-token",
            tokenType = "bearer",
            createdAt = 1L,
            expiresIn = 3600,
            sessionId = "fixture-session"
        )
    }
}

private suspend fun TraktAuthDataStore.seedToken(token: TraktTokenResponseDto, profileId: Int) {
    val state = sessionState(profileId)
    check(!state.isAuthenticated)
    check(saveDeviceFlow(testDeviceCode("seed"), state, profileId))
    checkNotNull(approveDevice(token, getCurrentState(profileId), profileId))
}

private fun testDeviceCode(code: String) = TraktDeviceCodeResponseDto(
    deviceCode = code, userCode = "fixture-user-code", verificationUrl = "https://example.invalid/activate",
    expiresIn = 600, interval = 5
)
