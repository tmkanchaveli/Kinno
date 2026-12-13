package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.remote.dto.trakt.TraktDeviceCodeResponseDto
import com.nuvio.tv.data.remote.dto.trakt.TraktTokenResponseDto
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

private const val TRAKT_LEGACY_FORCED_TOKEN_LIFETIME_SECONDS = 86_400
private const val TRAKT_DOCUMENTED_TOKEN_LIFETIME_SECONDS = 604_800

internal fun normalizeTraktTokenLifetimeSeconds(expiresIn: Int): Int {
    return if (expiresIn == TRAKT_LEGACY_FORCED_TOKEN_LIFETIME_SECONDS) {
        TRAKT_DOCUMENTED_TOKEN_LIFETIME_SECONDS
    } else {
        expiresIn
    }
}

data class TraktAuthState(
    val accessToken: String? = null,
    val refreshToken: String? = null,
    val tokenType: String? = null,
    val createdAt: Long? = null,
    val expiresIn: Int? = null,
    val username: String? = null,
    val userSlug: String? = null,
    val deviceCode: String? = null,
    val userCode: String? = null,
    val verificationUrl: String? = null,
    val expiresAt: Long? = null,
    val pollInterval: Int? = null,
    val sessionId: String? = null
) {
    val isAuthenticated: Boolean
        get() = !accessToken.isNullOrBlank() && !refreshToken.isNullOrBlank()
}

@Singleton
@OptIn(ExperimentalCoroutinesApi::class)
class TraktAuthDataStore @Inject constructor(
    private val factory: ProfileDataStoreFactory,
    private val profileManager: ProfileManager
) {
    companion object {
        private const val FEATURE = "trakt_auth_store"
        internal val SESSION_KEY = stringPreferencesKey("credential_session")
    }

    private val accessTokenKey = stringPreferencesKey("access_token")
    private val refreshTokenKey = stringPreferencesKey("refresh_token")
    private val tokenTypeKey = stringPreferencesKey("token_type")
    private val createdAtKey = longPreferencesKey("created_at")
    private val expiresInKey = intPreferencesKey("expires_in")

    private val usernameKey = stringPreferencesKey("username")
    private val userSlugKey = stringPreferencesKey("user_slug")

    private val deviceCodeKey = stringPreferencesKey("device_code")
    private val userCodeKey = stringPreferencesKey("user_code")
    private val verificationUrlKey = stringPreferencesKey("verification_url")
    private val expiresAtKey = longPreferencesKey("expires_at")
    private val pollIntervalKey = intPreferencesKey("poll_interval")

    val activeProfileId: Int get() = profileManager.activeProfileId.value

    private fun store(profileId: Int) =
        factory.get(profileId, FEATURE)

    val stateByProfile: Flow<Pair<Int, TraktAuthState>> = profileManager.activeProfileId.flatMapLatest { profileId ->
        store(profileId).data.map { profileId to readState(it) }
    }
    val state: Flow<TraktAuthState> = stateByProfile.map { it.second }

    val isAuthenticated: Flow<Boolean> = state.map { it.isAuthenticated }

    val isEffectivelyAuthenticated: Flow<Boolean> = isAuthenticated

    suspend fun getCurrentState(): TraktAuthState {
        return getCurrentState(profileManager.activeProfileId.value)
    }

    suspend fun getCurrentState(profileId: Int): TraktAuthState {
        return readState(store(profileId).data.first())
    }

    private fun readState(prefs: Preferences): TraktAuthState {
        return TraktAuthState(
            accessToken = prefs[accessTokenKey],
            refreshToken = prefs[refreshTokenKey],
            tokenType = prefs[tokenTypeKey],
            createdAt = prefs[createdAtKey],
            expiresIn = prefs[expiresInKey]?.let(::normalizeTraktTokenLifetimeSeconds),
            username = prefs[usernameKey],
            userSlug = prefs[userSlugKey],
            deviceCode = prefs[deviceCodeKey],
            userCode = prefs[userCodeKey],
            verificationUrl = prefs[verificationUrlKey],
            expiresAt = prefs[expiresAtKey],
            pollInterval = prefs[pollIntervalKey],
            sessionId = prefs[SESSION_KEY]
        )
    }

    /** Old installations get an opaque session ID on first use. Logout and store deletion retire it. */
    suspend fun sessionState(profileId: Int): TraktAuthState {
        val owner = store(profileId)
        val existing = readState(owner.data.first())
        if (existing.sessionId != null) return existing
        return readState(owner.edit { prefs ->
            if (prefs[SESSION_KEY] == null) prefs[SESSION_KEY] = UUID.randomUUID().toString()
        })
    }

    private suspend fun editSession(
        profileId: Int,
        expected: TraktAuthState,
        condition: (MutablePreferences) -> Boolean,
        change: (MutablePreferences) -> Unit
    ): Boolean {
        val expectedId = expected.sessionId ?: return false
        var applied = false
        store(profileId).edit { prefs ->
            if (prefs[SESSION_KEY] == expectedId && condition(prefs)) {
                change(prefs)
                applied = true
            }
        }
        return applied
    }

    private fun MutablePreferences.writeToken(token: TraktTokenResponseDto) {
        this[accessTokenKey] = token.accessToken
        this[refreshTokenKey] = token.refreshToken
        this[tokenTypeKey] = token.tokenType
        this[createdAtKey] = token.createdAt
        this[expiresInKey] = normalizeTraktTokenLifetimeSeconds(token.expiresIn)
    }

    suspend fun rotateToken(token: TraktTokenResponseDto, expected: TraktAuthState, profileId: Int): Boolean =
        editSession(profileId, expected, { !expected.refreshToken.isNullOrBlank() && it[refreshTokenKey] == expected.refreshToken }) { prefs ->
            prefs.writeToken(token)
            prefs.remove(AuthSessionNoticeDataStore.PENDING_TRAKT_NOTICE)
        }

    suspend fun approveDevice(token: TraktTokenResponseDto, expected: TraktAuthState, profileId: Int): TraktAuthState? {
        var approved: TraktAuthState? = null
        editSession(profileId, expected, { !expected.deviceCode.isNullOrBlank() && it[deviceCodeKey] == expected.deviceCode }) { prefs ->
            prefs.clear()
            prefs[SESSION_KEY] = UUID.randomUUID().toString()
            prefs.writeToken(token)
            approved = readState(prefs)
        }
        return approved
    }

    suspend fun saveUser(username: String?, userSlug: String?, expected: TraktAuthState, profileId: Int): Boolean =
        editSession(profileId, expected, { true }) { prefs ->
            if (username.isNullOrBlank()) prefs.remove(usernameKey) else prefs[usernameKey] = username
            if (userSlug.isNullOrBlank()) prefs.remove(userSlugKey) else prefs[userSlugKey] = userSlug
        }

    suspend fun saveDeviceFlow(data: TraktDeviceCodeResponseDto, expected: TraktAuthState, profileId: Int): Boolean =
        editSession(profileId, expected, { it[deviceCodeKey] == expected.deviceCode }) { prefs ->
            prefs[deviceCodeKey] = data.deviceCode
            prefs[userCodeKey] = data.userCode
            prefs[verificationUrlKey] = data.verificationUrl
            prefs[expiresAtKey] = System.currentTimeMillis() + data.expiresIn * 1000L
            prefs[pollIntervalKey] = data.interval
        }

    suspend fun updatePollInterval(seconds: Int, expected: TraktAuthState, profileId: Int): Boolean =
        editSession(profileId, expected, { it[deviceCodeKey] == expected.deviceCode }) { it[pollIntervalKey] = seconds }

    private fun MutablePreferences.clearDeviceFields() {
        remove(deviceCodeKey)
        remove(userCodeKey)
        remove(verificationUrlKey)
        remove(expiresAtKey)
        remove(pollIntervalKey)
    }

    suspend fun clearDeviceFlow(expected: TraktAuthState, profileId: Int): Boolean =
        editSession(profileId, expected, { it[deviceCodeKey] == expected.deviceCode }) { it.clearDeviceFields() }

    suspend fun cancelDeviceFlow(profileId: Int) {
        store(profileId).edit { prefs ->
            prefs.clearDeviceFields()
            // A request for a new device code may not yet have returned.
            if (prefs[accessTokenKey] == null) prefs.remove(SESSION_KEY)
        }
    }

    suspend fun clearAuthIfCurrent(expected: TraktAuthState, profileId: Int): Boolean =
        editSession(profileId, expected, { !expected.refreshToken.isNullOrBlank() && it[refreshTokenKey] == expected.refreshToken }) {
            it.clear()
            // Keep the failed session's cooldown while the user is disconnected.
            it[SESSION_KEY] = requireNotNull(expected.sessionId)
            it[AuthSessionNoticeDataStore.PENDING_TRAKT_NOTICE] = true
        }

    /** Atomically detach the local session before attempting to revoke its token over the network. */
    suspend fun clearAuth(profileId: Int): String? {
        var token: String? = null
        store(profileId).edit { prefs ->
            token = prefs[accessTokenKey]
            prefs.clear()
        }
        return token
    }
}
