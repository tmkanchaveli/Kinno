package com.nuvio.tv.core.sync

import android.os.SystemClock
import android.util.Log
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.remote.supabase.SupabaseProfileLockState
import com.nuvio.tv.data.remote.supabase.SupabaseProfile
import com.nuvio.tv.data.remote.supabase.SupabaseProfilePinVerifyResult
import com.nuvio.tv.data.local.ProfileSlotConflict
import com.nuvio.tv.domain.model.UserProfile
import io.github.jan.supabase.postgrest.Postgrest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "ProfileSyncService"
private const val PROFILE_PULL_MIN_INTERVAL_MS = 10_000L

internal data class ProfilePullFreshness(
    val userId: String? = null,
    val pulledAtMs: Long = 0L,
    val storageGeneration: Long = 0L
) {
    fun isRecent(candidateUserId: String, nowMs: Long, generation: Long = 0L): Boolean {
        return userId == candidateUserId && storageGeneration == generation &&
            pulledAtMs > 0L &&
            nowMs >= pulledAtMs &&
            nowMs - pulledAtMs < PROFILE_PULL_MIN_INTERVAL_MS
    }
}

sealed class SetProfilePinResult {
    object Success : SetProfilePinResult()
    object CurrentPinRequired : SetProfilePinResult()
    data class Failure(val throwable: Throwable) : SetProfilePinResult()
}

@Singleton
class ProfileSyncService @Inject constructor(
    private val authManager: AuthManager,
    private val postgrest: Postgrest,
    private val profileManager: ProfileManager,
    private val syncClientIdentity: SyncClientIdentity,
    private val protectedProfiles: ProtectedProfileSync
) {
    private val pullMutex = Mutex()
    private var pullFreshness = ProfilePullFreshness()
    private var lastPulledProfiles = emptyList<UserProfile>()

    private suspend fun <T> withJwtRefreshRetry(block: suspend () -> T): T {
        return try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!authManager.refreshSessionIfJwtExpired(e)) throw e
            block()
        }
    }

    // Older backends replace the whole client-visible list. Merge the fresh rows before
    // an upsert, and let the dedicated delete RPC handle a deletion on its own.
    suspend fun pushToRemote(): Result<Unit> {
        if (authManager.currentUserId == null) return Result.success(Unit)
        return pullFromRemote(force = true).map { Unit }
    }

    private suspend fun pushProfiles(owner: String, profiles: List<UserProfile>) {
        val params = buildJsonObject {
            put("p_client_max_profiles", ProfileManager.MAX_PROFILES)
            put("p_profiles", buildJsonArray {
                profiles.forEach { add(it.profilePayload()) }
            })
            putSyncOriginClientId(syncClientIdentity)
        }
        withJwtRefreshRetry {
            requireCurrentAccount(owner)
            postgrest.rpc("sync_push_profiles", params)
        }
    }

    suspend fun pullFromRemote(force: Boolean = false): Result<List<UserProfile>> {
        val owner = authManager.currentUserId ?: return Result.failure(IllegalStateException("No signed-in profile account"))
        return withContext(Dispatchers.IO) {
            pullMutex.withLock {
                if (authManager.currentUserId != owner) return@withLock Result.failure(IllegalStateException("Account changed before profile sync"))
                val now = SystemClock.elapsedRealtime()
                val generation = profileManager.storageOwner(1).accountGeneration
                if (!force && pullFreshness.isRecent(owner, now, generation)) {
                    return@withLock Result.success(lastPulledProfiles)
                }
                try {
                    // A failure must leave the next startup/realtime pull eligible to retry.
                    pullFreshness = ProfilePullFreshness()
                    var mutationConflict: ProfileSlotConflict? = null
                    val protected = try {
                        withJwtRefreshRetry { protectedProfiles.flushIfPending(owner) }
                    } catch (conflict: ProfileSlotConflict) {
                        mutationConflict = conflict
                        true
                    }
                    val response = withJwtRefreshRetry {
                        requireCurrentAccount(owner)
                        postgrest.rpc("sync_pull_profiles")
                    }
                    val remote = response.decodeList<SupabaseProfile>()

                    Log.d(TAG, "pullFromRemote: fetched ${remote.size} profiles from Supabase")

                    val profiles = remote.map { entry ->
                        UserProfile(
                            id = entry.profileIndex,
                            name = entry.name,
                            avatarColorHex = entry.avatarColorHex,
                            usesPrimaryAddons = entry.usesPrimaryAddons,
                            usesPrimaryPlugins = entry.usesPrimaryPlugins,
                            avatarId = entry.avatarId,
                            avatarUrl = entry.avatarUrl,
                            profileBackgroundId = entry.profileBackgroundId,
                            profileBackgroundUrl = entry.profileBackgroundUrl
                        )
                    }

                    val serverIds = remote.mapNotNull { entry ->
                        entry.id?.takeIf { it.isNotBlank() }?.let { entry.profileIndex to it }
                    }.toMap()
                    val revisions = remote.mapNotNull { entry ->
                        entry.updatedAt?.takeIf { it.isNotBlank() }?.let { entry.profileIndex to it }
                    }.toMap()
                    val merged = profileManager.reconcileProfiles(owner, profiles, serverIds, revisions)
                    mutationConflict?.let { throw it }
                    if (merged.pending.isNotEmpty() &&
                        (protected ?: withJwtRefreshRetry { protectedProfiles.flushIfPending(owner) }) != true) {
                        // A previous cleanup can commit and then lose the response. A fresh pull
                        // that no longer contains this slot already confirms the requested absence.
                        val presentDeletes = merged.deletedIds.intersect(merged.confirmedRemoteIds)
                        for (id in presentDeletes) deleteProfileData(owner, id)
                        val toUpload = merged.profiles.filter {
                            it.id == 1 || it.id in merged.confirmedRemoteIds || it.id in merged.pending
                        }
                        if (merged.pending != merged.deletedIds) {
                            pushProfiles(owner, toUpload)
                        }
                        requireCurrentAccount(owner)
                        profileManager.acknowledgeProfiles(owner, merged.copy(profiles = toUpload))
                    }
                    requireCurrentAccount(owner)
                    lastPulledProfiles = merged.profiles
                    pullFreshness = ProfilePullFreshness(owner, SystemClock.elapsedRealtime(), generation)
                    Result.success(merged.profiles)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to pull profiles from remote", e)
                    Result.failure(e)
                }
            }
        }
    }

    private fun requireCurrentAccount(owner: String) {
        check(authManager.currentUserId == owner) { "Account changed during profile sync" }
    }

    private suspend fun <T> withProfileLockAccount(profileId: Int? = null, request: suspend (String) -> T): T {
        val owner = checkNotNull(authManager.currentUserId) { "No signed-in profile account" }
        val result = withJwtRefreshRetry {
            requireCurrentAccount(owner)
            if (profileId != null) {
                check(!profileManager.isUnconfirmedRemoteSlot(profileId)) { "Profile slot is pending confirmation" }
                requireCurrentAccount(owner)
            }
            request(owner)
        }
        requireCurrentAccount(owner)
        return result
    }

    private suspend fun deleteProfileData(owner: String, profileId: Int) {
        val params = buildJsonObject {
            put("p_profile_id", profileId)
            putSyncOriginClientId(syncClientIdentity)
        }
        withJwtRefreshRetry {
            requireCurrentAccount(owner)
            postgrest.rpc("sync_delete_profile_data", params)
        }
    }

    suspend fun pullProfileLockStates(): Result<Map<Int, Boolean>> = withContext(Dispatchers.IO) {
        try {
            val response = withProfileLockAccount {
                postgrest.rpc("sync_pull_profile_locks")
            }
            val remote = response.decodeList<SupabaseProfileLockState>()
            val result = remote.associate { it.profileIndex to it.pinEnabled }
            check(result.size == remote.size) { "Duplicate profile PIN states" }
            Result.success(result)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to pull profile lock states", e)
            Result.failure(e)
        }
    }

    suspend fun setProfilePin(profileId: Int, pin: String, currentPin: String? = null): SetProfilePinResult = withContext(Dispatchers.IO) {
        try {
            val params = buildJsonObject {
                put("p_profile_id", profileId)
                put("p_pin", pin)
                if (!currentPin.isNullOrBlank()) {
                    put("p_current_pin", currentPin)
                }
            }
            withProfileLockAccount(profileId) { owner ->
                if (protectedProfiles.pin(owner, "set", profileId, pin, currentPin) == null) {
                    postgrest.rpc("set_profile_pin", params)
                }
            }
            SetProfilePinResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to set profile PIN", e)
            if (isCurrentPinRequiredError(e)) {
                SetProfilePinResult.CurrentPinRequired
            } else {
                SetProfilePinResult.Failure(e)
            }
        }
    }

    private fun isCurrentPinRequiredError(e: Throwable): Boolean =
        e.message?.contains("Current PIN is required", ignoreCase = true) == true

    suspend fun clearProfilePin(profileId: Int, currentPin: String? = null): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val params = buildJsonObject {
                put("p_profile_id", profileId)
                if (!currentPin.isNullOrBlank()) {
                    put("p_current_pin", currentPin)
                }
            }
            withProfileLockAccount(profileId) { owner ->
                if (protectedProfiles.pin(owner, "clear", profileId, null, currentPin) == null) {
                    postgrest.rpc("clear_profile_pin", params)
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to clear profile PIN", e)
            Result.failure(e)
        }
    }

    suspend fun verifyProfilePin(profileId: Int, pin: String): Result<SupabaseProfilePinVerifyResult> = withContext(Dispatchers.IO) {
        try {
            val params = buildJsonObject {
                put("p_profile_id", profileId)
                put("p_pin", pin)
            }
            val decoded = withProfileLockAccount(profileId) { owner ->
                protectedProfiles.pin(owner, "verify", profileId, pin, null)
                    ?: postgrest.rpc("verify_profile_pin", params).decodeList<SupabaseProfilePinVerifyResult>().firstOrNull()
                    ?: SupabaseProfilePinVerifyResult(unlocked = false, retryAfterSeconds = 0)
            }
            Result.success(decoded)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to verify profile PIN", e)
            Result.failure(e)
        }
    }
}
