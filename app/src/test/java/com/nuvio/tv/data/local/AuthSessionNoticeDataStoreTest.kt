package com.nuvio.tv.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class AuthSessionNoticeDataStoreTest {
    private class Store : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            transform(data.value).also { data.value = it }
    }

    @Test fun interruptedLogoutKeepsCleanupPendingAcrossNoticeDismissalAndStoreRecreation() = runTest {
        val account = Store()
        val profiles = mockk<ProfileDataStore>()
        every { profiles.activeProfileId } returns MutableStateFlow(1)
        fun notices() = AuthSessionNoticeDataStore(account, mockk(), profiles)
        notices().markNuvioAuthenticated("owner", "namespace")
        assertTrue(notices().markUnexpectedNuvioLogoutIfNeeded())
        notices().consumeNotice(StartupAuthNotice.NUVIO)
        assertTrue(notices().needsAccountReset())
        assertEquals(WatchQueueDisposition("owner", "namespace", preserve = true), notices().pendingWatchDisposition())
        notices().finishWatchDisposition()
        assertTrue(notices().needsAccountReset())
        notices().finishAccountReset()
        assertFalse(notices().needsAccountReset())

        notices().markNuvioAuthenticated("owner", "namespace")
        notices().markNuvioExplicitLogout()
        assertTrue(notices().needsExplicitSessionClear())
        assertEquals(WatchQueueDisposition("owner", "namespace", preserve = false), notices().pendingWatchDisposition())
    }

    @Test fun preUpgradeProfileOwnerTriggersPreservationWithoutClaimingABackendIdentity() = runTest {
        val profiles = mockk<ProfileDataStore>()
        every { profiles.activeProfileId } returns MutableStateFlow(1)
        val notices = AuthSessionNoticeDataStore(Store(), mockk(), profiles)
        assertTrue(notices.markUnexpectedNuvioLogoutIfNeeded(hadStoredAccount = true))
        assertEquals(WatchQueueDisposition(null, null, preserve = true), notices.pendingWatchDisposition())
        notices.finishAccountReset()
        notices.markResetIfAccountChanged("account-b", "backend-b", legacyOwner = "account-a")
        assertEquals(WatchQueueDisposition(null, null, preserve = true), notices.pendingWatchDisposition())
    }

    @Test fun reconnectAndDismissFollowTheOwningProfile() = runTest {
        val account = Store()
        val active = MutableStateFlow(1)
        val profiles = mockk<ProfileDataStore>()
        every { profiles.activeProfileId } returns active
        val factory = mockk<ProfileDataStoreFactory>()
        val first = Store()
        val second = Store()
        every { factory.get(1, "trakt_auth_store") } returns first
        every { factory.get(2, "trakt_auth_store") } returns second
        val notices = AuthSessionNoticeDataStore(account, factory, profiles)

        account.edit { it[booleanPreferencesKey("pending_trakt_notice")] = true }
        assertNull("An old device-wide Trakt flag has no known owner", notices.pendingNotice.first())

        first.edit { it[AuthSessionNoticeDataStore.PENDING_TRAKT_NOTICE] = true }
        assertNull("A flag without a credential session has no known owner", notices.pendingNotice.first())
        first.edit { it[TraktAuthDataStore.SESSION_KEY] = "first-session" }
        val firstNotice = requireNotNull(notices.pendingNotice.first())
        assertEquals(StartupAuthNotice.Trakt(1, "first-session"), firstNotice)
        active.value = 2
        assertNull(notices.pendingNotice.first())
        second.edit {
            it[TraktAuthDataStore.SESSION_KEY] = "second-session"
            it[AuthSessionNoticeDataStore.PENDING_TRAKT_NOTICE] = true
        }
        notices.consumeNotice(firstNotice)
        val secondNotice = StartupAuthNotice.Trakt(2, "second-session")
        assertEquals(secondNotice, notices.pendingNotice.first())

        account.edit { it[booleanPreferencesKey("pending_nuvio_notice")] = true }
        assertEquals(StartupAuthNotice.NUVIO, notices.pendingNotice.first())
        notices.consumeNotice(StartupAuthNotice.NUVIO)
        assertEquals(secondNotice, notices.pendingNotice.first())
        second.edit {
            it[TraktAuthDataStore.SESSION_KEY] = "replacement-session"
            it[AuthSessionNoticeDataStore.PENDING_TRAKT_NOTICE] = true
        }
        notices.consumeNotice(secondNotice)
        assertEquals(StartupAuthNotice.Trakt(2, "replacement-session"), notices.pendingNotice.first())
        active.value = 1
        assertNull(notices.pendingNotice.first())
    }
}
