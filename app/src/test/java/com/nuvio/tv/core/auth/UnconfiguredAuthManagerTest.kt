package com.nuvio.tv.core.auth

import com.nuvio.tv.core.di.BACKEND_NOT_CONFIGURED_MESSAGE
import com.nuvio.tv.data.local.AuthSessionNoticeDataStore
import com.nuvio.tv.data.repository.AuthDiagnosticReportRepository
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.domain.model.ServerCapabilities
import com.nuvio.tv.domain.model.ServerConfiguration
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.postgrest.Postgrest
import io.mockk.Called
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnconfiguredAuthManagerTest {
    private val auth = mockk<Auth>()
    private val postgrest = mockk<Postgrest>()
    private val notices = mockk<AuthSessionNoticeDataStore>()
    private val resetService = mockk<AccountLocalDataResetService>()
    private val diagnostics = mockk<AuthDiagnosticReportRepository>()
    private val http = mockk<OkHttpClient>()
    private val manager = AuthManager(
        auth, postgrest, http, http, notices, resetService, diagnostics,
        ServerConfiguration("", "", ServerCapabilities(false, false), isCustom = false)
    )

    @Test
    fun `starts signed out without reading or clearing saved account state`() = runTest {
        assertFalse(manager.isBackendConfigured)
        assertEquals(AuthState.SignedOut, manager.authState.value)
        assertEquals(null, manager.getEffectiveUserId())
        manager.signOut()
        manager.signOut(explicit = false)
        assertTrue(manager.prepareForServerSwitch().isSuccess)
        assertFalse(manager.refreshSessionIfJwtExpired(IllegalStateException("JWT expired")))
        assertNoAccountInteractions()
    }

    @Test
    fun `email and every QR auth entrypoint fail locally without creating requests`() = runTest {
        val results = listOf(
            manager.signInWithEmail("test@example.com", "test-password"),
            manager.signUpWithEmail("test@example.com", "test-password"),
            manager.startDeviceLoginSession("nonce", null, "tv", "", ""),
            manager.startTvLoginSession("nonce", null, ""),
            manager.pollTvLoginSession("code", "nonce"),
            manager.exchangeTvLoginSession("code", "nonce")
        )
        results.forEach { result ->
            assertTrue(result.isFailure)
            assertEquals(BACKEND_NOT_CONFIGURED_MESSAGE, result.exceptionOrNull()?.message)
        }
        assertEquals(AuthState.SignedOut, manager.authState.value)
        assertNoAccountInteractions()
    }

    private fun assertNoAccountInteractions() {
        verify { listOf(auth, postgrest, notices, resetService, diagnostics, http) wasNot Called }
    }
}
