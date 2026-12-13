package com.nuvio.tv.data.repository

import android.content.Context
import android.util.Log
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.R
import com.nuvio.tv.data.local.TraktAuthDataStore
import com.nuvio.tv.data.local.TraktAuthState
import com.nuvio.tv.data.remote.api.TraktApi
import com.nuvio.tv.data.remote.dto.trakt.TraktDeviceCodeRequestDto
import com.nuvio.tv.data.remote.dto.trakt.TraktDeviceCodeResponseDto
import com.nuvio.tv.data.remote.dto.trakt.TraktDeviceTokenRequestDto
import com.nuvio.tv.data.remote.dto.trakt.TraktRefreshTokenRequestDto
import com.nuvio.tv.data.remote.dto.trakt.TraktRevokeRequestDto
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import retrofit2.Response
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

sealed interface TraktTokenPollResult {
    data object Pending : TraktTokenPollResult
    data object AlreadyUsed : TraktTokenPollResult
    data object Expired : TraktTokenPollResult
    data object Denied : TraktTokenPollResult
    data class SlowDown(val pollIntervalSeconds: Int) : TraktTokenPollResult
    data class Approved(val username: String?) : TraktTokenPollResult
    data class Failed(val reason: String) : TraktTokenPollResult
}

@Singleton
class TraktAuthService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val traktApi: TraktApi,
    private val traktAuthDataStore: TraktAuthDataStore,
) {
    private val refreshLeewaySeconds = 60L
    private val writeRequestMutex = Mutex()
    private val tokenRefreshMutex = Mutex()
    private var lastWriteRequestAtMs = 0L
    private val minWriteIntervalMs = 1_000L
    private val transientRetryStatusCodes = setOf(502, 503, 504, 520, 521, 522)
    private val nonRetryableStatusCodes = setOf(400, 403, 404, 405, 409, 412, 420, 422, 423, 426)

    private data class Circuit(val sessionId: String?, val failures: Int, val retryAt: Long)
    // The anonymous API has no profile. Each signed-in viewer owns a separate cooldown.
    private val circuits = mutableMapOf<Int?, Circuit>()
    private val circuitBaseCooldownMs = 5 * 60_000L
    private val circuitMaxCooldownMs = 60 * 60_000L

    private val rateLimitWindowMs = 5 * 60_000L
    private val rateLimitMaxCalls = 900
    private val getRequestTimestamps = ArrayDeque<Long>()
    private val rateLimitMutex = Mutex()

    @Synchronized
    private fun isCircuitOpen(profileId: Int?, sessionId: String? = null): Boolean =
        circuits[profileId]?.let { it.sessionId == sessionId && System.currentTimeMillis() < it.retryAt } == true

    suspend fun isCircuitClosed(): Boolean {
        val profileId = traktAuthDataStore.activeProfileId
        return !isCircuitOpen(profileId, traktAuthDataStore.getCurrentState(profileId).sessionId)
    }

    @Synchronized
    private fun tripCircuit(profileId: Int?, reason: String, sessionId: String? = null) {
        val failures = (circuits[profileId]?.takeIf { it.sessionId == sessionId }?.failures ?: 0) + 1
        val cooldownMs = (circuitBaseCooldownMs shl (failures - 1).coerceAtMost(4))
            .coerceAtMost(circuitMaxCooldownMs)
        circuits[profileId] = Circuit(sessionId, failures, System.currentTimeMillis() + cooldownMs)
        Log.w("TraktAuthService",
            "Circuit breaker OPEN: $reason (failures=$failures, cooldown=${cooldownMs / 1000}s)")
    }

    @Synchronized
    private fun resetCircuit(profileId: Int?, sessionId: String? = null) {
        if (circuits[profileId]?.sessionId != sessionId) return
        if (circuits.remove(profileId) != null) trace("Circuit breaker reset after successful request")
    }

    private suspend fun acquireGetRateSlot() {
        rateLimitMutex.withLock {
            val now = System.currentTimeMillis()
            val windowStart = now - rateLimitWindowMs
            while (getRequestTimestamps.isNotEmpty() && getRequestTimestamps.first() < windowStart) {
                getRequestTimestamps.removeFirst()
            }
            if (getRequestTimestamps.size >= rateLimitMaxCalls) {
                val oldestInWindow = getRequestTimestamps.first()
                val waitMs = oldestInWindow + rateLimitWindowMs - now + 100L
                if (waitMs > 0) {
                    Log.w("TraktAuthService",
                        "GET rate limit approaching (${getRequestTimestamps.size}/$rateLimitMaxCalls in window), delaying ${waitMs}ms")
                    delay(waitMs)
                }
                val afterDelay = System.currentTimeMillis()
                val newWindowStart = afterDelay - rateLimitWindowMs
                while (getRequestTimestamps.isNotEmpty() && getRequestTimestamps.first() < newWindowStart) {
                    getRequestTimestamps.removeFirst()
                }
            }
            getRequestTimestamps.addLast(System.currentTimeMillis())
        }
    }

    private fun trace(message: String) {
        if (BuildConfig.DEBUG) {
            Log.d("TraktAuthService", message)
        }
    }

    private fun traktRedirectUri(): String {
        return BuildConfig.TRAKT_REDIRECT_URI.ifBlank { "urn:ietf:wg:oauth:2.0:oob" }
    }

    fun hasRequiredCredentials(): Boolean {
        return BuildConfig.TRAKT_CLIENT_ID.isNotBlank()
    }

    suspend fun getCurrentAuthState(): TraktAuthState = traktAuthDataStore.getCurrentState()

    suspend fun startDeviceAuth(profileId: Int = traktAuthDataStore.activeProfileId): Result<TraktDeviceCodeResponseDto> {
        if (!hasRequiredCredentials()) {
            return Result.failure(IllegalStateException(context.getString(R.string.trakt_error_missing_credentials)))
        }

        // Reuse an existing, still-valid device flow if one is already active.
        // This avoids re-hitting /oauth/device/code (which is tightly rate-limited
        // by Trakt) when the user navigates back to the login screen or taps the
        // Connect button twice in a row — see issue #1197.
        val state = traktAuthDataStore.sessionState(profileId)
        val existingExpiresAt = state.expiresAt
        val existingCode = state.deviceCode
        if (
            !existingCode.isNullOrBlank() &&
            existingExpiresAt != null &&
            System.currentTimeMillis() < existingExpiresAt
        ) {
            return Result.success(
                TraktDeviceCodeResponseDto(
                    deviceCode = existingCode,
                    userCode = state.userCode.orEmpty(),
                    verificationUrl = state.verificationUrl.orEmpty(),
                    expiresIn = ((existingExpiresAt - System.currentTimeMillis()) / 1000L)
                        .coerceAtLeast(0L)
                        .toInt(),
                    interval = state.pollInterval ?: 5
                )
            )
        }

        // Issue a request, auto-retrying once on a transient 429 using the
        // Retry-After header when the server supplies a short back-off.
        suspend fun requestOnce(): Response<TraktDeviceCodeResponseDto> =
            traktApi.requestDeviceCode(
                TraktDeviceCodeRequestDto(clientId = BuildConfig.TRAKT_CLIENT_ID)
            )

        var response = try {
            requestOnce()
        } catch (e: IOException) {
            return Result.failure(IllegalStateException(context.getString(R.string.trakt_error_network_retry)))
        }

        if (response.code() == 429) {
            val retryAfterSeconds = response.headers()["Retry-After"]?.toLongOrNull()
            if (retryAfterSeconds != null && retryAfterSeconds in 1L..10L) {
                delay(retryAfterSeconds * 1000L)
                response = try {
                    requestOnce()
                } catch (e: IOException) {
                    return Result.failure(IllegalStateException(context.getString(R.string.trakt_error_network_retry)))
                }
            }
        }

        val body = response.body()
        if (response.isSuccessful && body != null) {
            if (!traktAuthDataStore.saveDeviceFlow(body, state, profileId)) {
                return Result.failure(IllegalStateException(context.getString(R.string.trakt_error_no_active_device_code)))
            }
            return Result.success(body)
        }

        if (response.code() == 429) {
            val retryAfter = response.headers()["Retry-After"]?.toLongOrNull()
            val minutes = ((retryAfter ?: 300L) + 59L) / 60L
            return Result.failure(
                IllegalStateException(context.getString(R.string.trakt_error_rate_limited_minutes, minutes))
            )
        }

        return Result.failure(
            IllegalStateException(context.getString(R.string.trakt_error_failed_start_code, response.code()))
        )
    }

    suspend fun pollDeviceToken(profileId: Int = traktAuthDataStore.activeProfileId): TraktTokenPollResult {
        if (!hasRequiredCredentials()) {
            return TraktTokenPollResult.Failed(context.getString(R.string.trakt_error_missing_credentials))
        }

        val state = traktAuthDataStore.sessionState(profileId)
        val deviceCode = state.deviceCode
        if (deviceCode.isNullOrBlank()) {
            return TraktTokenPollResult.Failed(context.getString(R.string.trakt_error_no_active_device_code))
        }

        val response = try {
            traktApi.requestDeviceToken(
                TraktDeviceTokenRequestDto(
                    code = deviceCode,
                    clientId = BuildConfig.TRAKT_CLIENT_ID,
                    clientSecret = BuildConfig.TRAKT_CLIENT_SECRET.takeIf(String::isNotBlank)
                )
            )
        } catch (e: IOException) {
            return TraktTokenPollResult.Failed(context.getString(R.string.trakt_error_network_will_retry))
        }

        val tokenBody = response.body()
        if (response.isSuccessful && tokenBody != null) {
            val approved = traktAuthDataStore.approveDevice(tokenBody, state, profileId)
                ?: return TraktTokenPollResult.Expired
            resetCircuit(profileId, state.sessionId)
            val user = fetchUserSettings(profileId, approved)
            return TraktTokenPollResult.Approved(user)
        }

        return when (response.code()) {
            400 -> TraktTokenPollResult.Pending
            409 -> {
                traktAuthDataStore.clearDeviceFlow(state, profileId)
                TraktTokenPollResult.AlreadyUsed
            }
            404 -> {
                traktAuthDataStore.clearDeviceFlow(state, profileId)
                TraktTokenPollResult.Failed(context.getString(R.string.trakt_error_invalid_device_code))
            }
            410 -> {
                traktAuthDataStore.clearDeviceFlow(state, profileId)
                TraktTokenPollResult.Expired
            }
            418 -> {
                traktAuthDataStore.clearDeviceFlow(state, profileId)
                TraktTokenPollResult.Denied
            }
            429 -> {
                val nextInterval = ((state.pollInterval ?: 5) + 5).coerceAtMost(60)
                traktAuthDataStore.updatePollInterval(nextInterval, state, profileId)
                TraktTokenPollResult.SlowDown(nextInterval)
            }
            else -> TraktTokenPollResult.Failed(
                context.getString(R.string.trakt_error_token_polling_failed_code, response.code())
            )
        }
    }

    suspend fun refreshTokenIfNeeded(force: Boolean = false, profileId: Int = traktAuthDataStore.activeProfileId): Boolean {
        if (!hasRequiredCredentials()) return false

        val owner = traktAuthDataStore.sessionState(profileId)
        return refreshSession(force, profileId, owner)
    }

    private suspend fun refreshSession(force: Boolean, profileId: Int, owner: TraktAuthState): Boolean =
        tokenRefreshMutex.withLock {
            val state = traktAuthDataStore.getCurrentState(profileId)
            if (owner.sessionId == null || state.sessionId != owner.sessionId) return@withLock false
            val refreshToken = state.refreshToken ?: return@withLock false
            if (!force && !isTokenExpiredOrExpiring(state)) {
                trace("refreshTokenIfNeeded: token still valid, skip refresh")
                return@withLock true
            }

            trace("refreshTokenIfNeeded: refreshing token (force=$force)")
            val response = try {
                traktApi.refreshToken(
                    TraktRefreshTokenRequestDto(
                        refreshToken = refreshToken,
                        clientId = BuildConfig.TRAKT_CLIENT_ID,
                        clientSecret = BuildConfig.TRAKT_CLIENT_SECRET.takeIf(String::isNotBlank),
                        redirectUri = traktRedirectUri()
                    )
                )
            } catch (e: IOException) {
                Log.w("TraktAuthService", "Network error while refreshing token", e)
                return@withLock false
            }

            val tokenBody = response.body()
            if (!response.isSuccessful || tokenBody == null) {
                trace("refreshTokenIfNeeded: failed code=${response.code()}")
                if (response.code() == 400 || response.code() == 401 || response.code() == 403) {
                    invalidateCredentials(profileId, state, response.code())
                }
                return@withLock false
            }

            if (!traktAuthDataStore.rotateToken(tokenBody, state, profileId)) return@withLock false
            resetCircuit(profileId, state.sessionId)
            trace("refreshTokenIfNeeded: success")
            true
        }

    suspend fun revokeAndLogout(profileId: Int = traktAuthDataStore.activeProfileId) {
        val revokedToken = traktAuthDataStore.clearAuth(profileId)
        if (hasRequiredCredentials()) {
            revokedToken?.let { accessToken ->
                runCatching {
                    traktApi.revokeToken(
                        TraktRevokeRequestDto(
                            token = accessToken,
                            clientId = BuildConfig.TRAKT_CLIENT_ID,
                            clientSecret = BuildConfig.TRAKT_CLIENT_SECRET.takeIf(String::isNotBlank)
                        )
                    )
                }
            }
        }
    }

    suspend fun fetchUserSettings(profileId: Int = traktAuthDataStore.activeProfileId): String? =
        fetchUserSettings(profileId, traktAuthDataStore.sessionState(profileId))

    private suspend fun fetchUserSettings(profileId: Int, owner: TraktAuthState): String? {
        val response = executeAuthorizedRequest(profileId, owner) { authHeader ->
            traktApi.getUserSettings(authorization = authHeader)
        } ?: return null

        if (!response.isSuccessful) return null

        val username = response.body()?.user?.username
        val slug = response.body()?.user?.ids?.slug
        return if (traktAuthDataStore.saveUser(username, slug, owner, profileId)) username else null
    }

    suspend fun <T> executeAuthorizedRequest(
        call: suspend (authorizationHeader: String) -> Response<T>
    ): Response<T>? = executeAuthorizedRequest(traktAuthDataStore.activeProfileId, call)

    suspend fun <T> executeAuthorizedRequest(
        profileId: Int,
        call: suspend (authorizationHeader: String) -> Response<T>
    ): Response<T>? = executeAuthorizedRequest(profileId, traktAuthDataStore.sessionState(profileId), call)

    private suspend fun <T> executeAuthorizedRequest(
        profileId: Int,
        owner: TraktAuthState,
        call: suspend (authorizationHeader: String) -> Response<T>
    ): Response<T>? {
        if (isCircuitOpen(profileId, owner.sessionId)) {
            trace("authorized request: circuit breaker is OPEN, skipping request")
            return null
        }

        var token = getValidAccessToken(profileId, owner) ?: return null
        var retriedAuth = false
        var retriedRateLimit = false
        var retriedTransient = false
        var retriedNetwork = false

        while (true) {
            acquireGetRateSlot()

            if (traktAuthDataStore.getCurrentState(profileId).sessionId != owner.sessionId) return null
            val response = try {
                call("Bearer $token")
            } catch (e: IOException) {
                if (!retriedNetwork) {
                    trace("authorized request: network error, retrying once")
                    delay(1_000L)
                    retriedNetwork = true
                    continue
                }
                Log.w("TraktAuthService", "Network error during authorized request", e)
                return null
            }

            if (traktAuthDataStore.getCurrentState(profileId).sessionId != owner.sessionId) return null
            val code = response.code()

            if (response.isSuccessful) {
                resetCircuit(profileId, owner.sessionId)
                return response
            }

            if (code == 403) {
                tripCircuit(profileId, "403 Forbidden (invalid API key or unapproved app) for ${responseTarget(response)}", owner.sessionId)
                return response
            }

            if (code == 423) {
                tripCircuit(profileId, "423 Locked User Account for ${responseTarget(response)}", owner.sessionId)
                return response
            }

            if (code in nonRetryableStatusCodes) {
                trace("authorized request: non-retryable $code for ${responseTarget(response)}")
                return response
            }

            if (code == 401 && !retriedAuth) {
                val refreshed = refreshSession(true, profileId, owner)
                if (refreshed) {
                    trace("authorized request: 401 for ${responseTarget(response)}, retrying after token refresh")
                    token = traktAuthDataStore.getCurrentState(profileId).takeIf { it.sessionId == owner.sessionId }?.accessToken
                        ?: return response
                    retriedAuth = true
                    continue
                }
                tripCircuit(profileId, "401 Unauthorized and token refresh failed for ${responseTarget(response)}", owner.sessionId)
                return response
            }

            if (code == 429 && !retriedRateLimit) {
                val waitSeconds = delayForRetryAfter(response = response, fallbackSeconds = 2L, maxSeconds = 60L)
                trace("authorized request: 429 for ${responseTarget(response)}, retrying in ${waitSeconds}s")
                retriedRateLimit = true
                continue
            }

            if (code in transientRetryStatusCodes && !retriedTransient) {
                val waitSeconds = delayForRetryAfter(response = response, fallbackSeconds = 30L, maxSeconds = 30L)
                trace("authorized request: transient $code for ${responseTarget(response)}, retrying in ${waitSeconds}s")
                retriedTransient = true
                continue
            }

            return response
        }
    }

    suspend fun <T> executePublicRequest(
        call: suspend () -> Response<T>
    ): Response<T>? {
        if (isCircuitOpen(null)) {
            trace("public request: circuit breaker is OPEN, skipping request")
            return null
        }

        var retriedRateLimit = false
        var retriedTransient = false
        var retriedNetwork = false

        while (true) {
            acquireGetRateSlot()

            val response = try {
                call()
            } catch (e: IOException) {
                if (!retriedNetwork) {
                    trace("public request: network error, retrying once")
                    delay(1_000L)
                    retriedNetwork = true
                    continue
                }
                Log.w("TraktAuthService", "Network error during public request", e)
                return null
            }

            val code = response.code()

            if (response.isSuccessful) {
                resetCircuit(null)
                return response
            }

            if (code == 423) {
                tripCircuit(null, "423 Locked User Account for ${responseTarget(response)}")
                return response
            }

            if (code == 401 || code == 403 || code in nonRetryableStatusCodes) {
                trace("public request: non-retryable $code for ${responseTarget(response)}")
                return response
            }

            if (code == 429 && !retriedRateLimit) {
                val waitSeconds = delayForRetryAfter(response = response, fallbackSeconds = 2L, maxSeconds = 60L)
                trace("public request: 429 for ${responseTarget(response)}, retrying in ${waitSeconds}s")
                retriedRateLimit = true
                continue
            }

            if (code in transientRetryStatusCodes && !retriedTransient) {
                val waitSeconds = delayForRetryAfter(response = response, fallbackSeconds = 30L, maxSeconds = 30L)
                trace("public request: transient $code for ${responseTarget(response)}, retrying in ${waitSeconds}s")
                retriedTransient = true
                continue
            }

            return response
        }
    }

    suspend fun <T> executeAuthorizedWriteRequest(
        call: suspend (authorizationHeader: String) -> Response<T>
    ): Response<T>? {
        val profileId = traktAuthDataStore.activeProfileId
        val owner = traktAuthDataStore.sessionState(profileId)
        writeRequestMutex.withLock {
            val now = System.currentTimeMillis()
            val waitMs = (lastWriteRequestAtMs + minWriteIntervalMs - now).coerceAtLeast(0L)
            if (waitMs > 0L) delay(waitMs)
            lastWriteRequestAtMs = System.currentTimeMillis()
        }
        return executeAuthorizedRequest(profileId, owner, call)
    }

    private suspend fun getValidAccessToken(profileId: Int, owner: TraktAuthState): String? {
        if (owner.accessToken.isNullOrBlank() || !hasRequiredCredentials()) return null
        if (!isTokenExpiredOrExpiring(owner)) return owner.accessToken
        if (!refreshSession(false, profileId, owner)) return null
        return traktAuthDataStore.getCurrentState(profileId).takeIf { it.sessionId == owner.sessionId }?.accessToken
    }

    private fun isTokenExpiredOrExpiring(state: TraktAuthState): Boolean {
        val createdAt = state.createdAt ?: return true
        val expiresIn = state.expiresIn ?: return true
        val expiresAt = createdAt + expiresIn
        val nowSeconds = System.currentTimeMillis() / 1000L
        return nowSeconds >= (expiresAt - refreshLeewaySeconds)
    }

    private suspend fun delayForRetryAfter(
        response: Response<*>,
        fallbackSeconds: Long,
        maxSeconds: Long
    ): Long {
        val retryAfterSeconds = response.headers()["Retry-After"]
            ?.toLongOrNull()
            ?.coerceIn(1L, maxSeconds)
            ?: fallbackSeconds
        delay(retryAfterSeconds * 1000L)
        return retryAfterSeconds
    }

    private fun responseTarget(response: Response<*>): String {
        val requestUrl = response.raw().request.url
        return buildString {
            append(requestUrl.encodedPath)
            requestUrl.encodedQuery?.let {
                append('?')
                append(it)
            }
        }
    }

    private suspend fun invalidateCredentials(profileId: Int, state: TraktAuthState, statusCode: Int) {
        if (!traktAuthDataStore.clearAuthIfCurrent(state, profileId)) return
        tripCircuit(profileId, "Token refresh returned $statusCode", state.sessionId)
    }
}
