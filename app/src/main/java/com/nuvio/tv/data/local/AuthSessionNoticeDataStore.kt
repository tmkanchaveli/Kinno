package com.nuvio.tv.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import javax.inject.Inject
import javax.inject.Singleton

private val Context.authSessionNoticeDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "auth_session_notice_store",
    corruptionHandler = androidx.datastore.core.handlers.ReplaceFileCorruptionHandler { androidx.datastore.preferences.core.emptyPreferences() }
)

sealed interface StartupAuthNotice {
    data object NUVIO : StartupAuthNotice
    data class Trakt(val profileId: Int, val sessionId: String) : StartupAuthNotice
}

internal data class WatchQueueDisposition(val account: String?, val namespace: String?, val preserve: Boolean)

@Singleton
class AuthSessionNoticeDataStore internal constructor(
    private val accountNotices: DataStore<Preferences>,
    private val factory: ProfileDataStoreFactory,
    profiles: ProfileDataStore
) {
    @Inject constructor(
        @ApplicationContext context: Context,
        factory: ProfileDataStoreFactory,
        profiles: ProfileDataStore
    ) : this(context.authSessionNoticeDataStore, factory, profiles)

    private val hadNuvioAuthKey = booleanPreferencesKey("had_nuvio_auth")
    private val nuvioExplicitLogoutKey = booleanPreferencesKey("nuvio_explicit_logout")
    private val pendingNuvioNoticeKey = booleanPreferencesKey("pending_nuvio_notice")
    private val pendingAccountResetKey = booleanPreferencesKey("pending_account_reset")
    private val lastAccountKey = stringPreferencesKey("last_authenticated_account")
    private val watchNamespaceKey = stringPreferencesKey("last_watch_namespace")
    private val watchDispositionKey = booleanPreferencesKey("preserve_watch_queue")

    suspend fun needsAccountReset(): Boolean = accountNotices.data.first()[pendingAccountResetKey] == true

    internal suspend fun needsExplicitSessionClear(): Boolean = accountNotices.data.first().let {
        it[pendingAccountResetKey] == true && it[nuvioExplicitLogoutKey] == true
    }

    suspend fun finishAccountReset() {
        accountNotices.edit {
            it.remove(pendingAccountResetKey)
            it.remove(lastAccountKey)
            it.remove(watchNamespaceKey)
            it.remove(watchDispositionKey)
        }
    }

    internal suspend fun pendingWatchDisposition(): WatchQueueDisposition? {
        val prefs = accountNotices.data.first()
        return WatchQueueDisposition(prefs[lastAccountKey], prefs[watchNamespaceKey],
            prefs[watchDispositionKey] ?: return null)
    }

    internal suspend fun finishWatchDisposition() {
        accountNotices.edit { it.remove(watchDispositionKey) }
    }

    internal suspend fun markResetIfAccountChanged(account: String, namespace: String, legacyOwner: String?) {
        accountNotices.edit {
            val oldAccount = it[lastAccountKey] ?: legacyOwner
            val oldNamespace = it[watchNamespaceKey]
            if (it[pendingAccountResetKey] != true && oldAccount != null &&
                (oldAccount != account || oldNamespace != null && oldNamespace != namespace)) {
                it[pendingAccountResetKey] = true
                it[watchDispositionKey] = true
            }
        }
    }

    companion object {
        internal val PENDING_TRAKT_NOTICE = booleanPreferencesKey("pending_trakt_notice")
    }

    // Older global Trakt flags had no owner. Only newly profile-scoped flags can identify a viewer.
    private fun traktStore(profileId: Int) = factory.get(profileId, "trakt_auth_store")

    @OptIn(ExperimentalCoroutinesApi::class)
    val pendingNotice: Flow<StartupAuthNotice?> = profiles.activeProfileId.distinctUntilChanged().flatMapLatest { id ->
        combine(accountNotices.data, traktStore(id).data) { account, profile ->
            when {
                account[pendingNuvioNoticeKey] == true -> StartupAuthNotice.NUVIO
                profile[PENDING_TRAKT_NOTICE] == true ->
                    profile[TraktAuthDataStore.SESSION_KEY]?.let { sessionId -> StartupAuthNotice.Trakt(id, sessionId) }
                else -> null
            }
        }
    }.distinctUntilChanged()

    suspend fun markNuvioAuthenticated(account: String, namespace: String) {
        accountNotices.edit { preferences ->
            preferences[lastAccountKey] = account
            preferences[watchNamespaceKey] = namespace
            preferences[hadNuvioAuthKey] = true
            preferences[nuvioExplicitLogoutKey] = false
            preferences[pendingNuvioNoticeKey] = false
        }
    }

    suspend fun markNuvioExplicitLogout() {
        accountNotices.edit { preferences ->
            preferences[pendingAccountResetKey] = true
            preferences[watchDispositionKey] = false
            preferences[hadNuvioAuthKey] = false
            preferences[nuvioExplicitLogoutKey] = true
            preferences[pendingNuvioNoticeKey] = false
        }
    }

    suspend fun markUnexpectedNuvioLogoutIfNeeded(hadStoredAccount: Boolean = false): Boolean {
        var marked = false
        accountNotices.edit { preferences ->
            val hadAuth = preferences[hadNuvioAuthKey] == true
            val explicitLogout = preferences[nuvioExplicitLogoutKey] == true
            if ((hadAuth || hadStoredAccount) && !explicitLogout && preferences[pendingAccountResetKey] != true) {
                preferences[pendingAccountResetKey] = true
                preferences[watchDispositionKey] = true
                preferences[pendingNuvioNoticeKey] = true
                marked = true
            }
            preferences[hadNuvioAuthKey] = false
            preferences[nuvioExplicitLogoutKey] = false
        }
        return marked
    }

    suspend fun consumeNotice(notice: StartupAuthNotice) {
        when (notice) {
            StartupAuthNotice.NUVIO -> accountNotices.edit {
                it[pendingNuvioNoticeKey] = false
            }
            is StartupAuthNotice.Trakt -> traktStore(notice.profileId).edit {
                if (it[TraktAuthDataStore.SESSION_KEY] == notice.sessionId) {
                    it.remove(PENDING_TRAKT_NOTICE)
                }
            }
        }
    }
}
