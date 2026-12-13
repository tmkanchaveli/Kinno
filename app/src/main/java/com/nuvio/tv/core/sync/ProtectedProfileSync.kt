package com.nuvio.tv.core.sync

import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.ProfileDataStore
import com.nuvio.tv.data.local.ProfileJson
import com.nuvio.tv.data.local.ProfileMutationRequest
import com.nuvio.tv.data.local.ProfileSlotConflict
import com.nuvio.tv.data.local.ProfileSyncSnapshot
import com.nuvio.tv.data.remote.supabase.SupabaseProfilePinVerifyResult
import com.nuvio.tv.domain.model.UserProfile
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.exception.PostgrestRestException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject

/** Available only on servers that installed the migration and explicitly enrolled this account. */
class ProtectedProfileSync @Inject constructor(
    private val store: ProfileDataStore,
    private val rpc: Postgrest,
    private val auth: AuthManager
) {
    private fun requireOwner(owner: String) {
        check(auth.currentUserId == owner) { "Account changed during profile sync" }
    }

    private suspend fun enabled(owner: String, snapshot: ProfileSyncSnapshot): Boolean {
        requireOwner(owner)
        if (snapshot.protectedSync) return true
        val enabled = try {
            rpc.rpc("kinno_profile_sync_v2_enabled").decodeAs<Boolean>()
        } catch (error: PostgrestRestException) {
            if (error.code != "PGRST202") throw error
            false
        }
        requireOwner(owner)
        if (enabled) store.markProtected(owner)
        return enabled
    }

    /** Null means there was no mutation to route. True means legacy writes must be skipped. */
    internal suspend fun flushIfPending(owner: String): Boolean? {
        var snapshot = store.syncSnapshot(owner)
        if (snapshot.inFlight == null && snapshot.pending.isEmpty()) return null
        if (!enabled(owner, snapshot)) return false
        val rejected = mutableSetOf<Int>()
        repeat(ProfileManager.MAX_PROFILES + 1) {
            requireOwner(owner)
            val request = snapshot.inFlight ?: run {
                val blocked = store.knownConflictIds().intersect(snapshot.pending)
                val slot = (snapshot.pending - blocked).minOrNull() ?: run {
                    if (blocked.isNotEmpty() || rejected.isNotEmpty()) throw ProfileSlotConflict(blocked + rejected)
                    return true
                }
                val profile = snapshot.profilesById[slot]
                val kind = when {
                    profile == null -> "delete"
                    slot in snapshot.confirmedRemoteIds || slot == 1 -> "update"
                    else -> "create"
                }
                val next = ProfileMutationRequest(checkNotNull(snapshot.mutations[slot]), slot, kind,
                    snapshot.serverIds[slot], snapshot.revisions[slot], profile?.let(ProfileJson::fromDomain),
                    snapshot.localCreations[slot])
                if (!store.stageProtectedMutation(owner, next)) {
                    snapshot = store.syncSnapshot(owner)
                    return@repeat
                }
                next
            }
            if (request.kind != "create" && (request.expectedId == null || request.expectedRevision == null)) {
                // Offline work migrated from an older client has no trusted write base.
                store.rejectProtectedMutation(owner, request)
                rejected += request.slot
                snapshot = store.syncSnapshot(owner)
                return@repeat
            }
            val params = buildJsonObject {
                put("p_operation_id", request.operationId)
                put("p_kind", request.kind)
                put("p_profile_index", request.slot)
                put("p_expected_id", request.expectedId)
                put("p_expected_revision", request.expectedRevision)
                put("p_profile", request.profile?.toDomain()?.profilePayload() ?: JsonNull)
            }
            requireOwner(owner)
            val result = rpc.rpc("kinno_mutate_profile_v2", params).decodeAs<ProfileMutationResponse>()
            requireOwner(owner)
            check(result.slot == request.slot)
            when (result.status) {
                "applied" -> {
                    if (request.kind != "delete") check(!result.rowId.isNullOrBlank() && !result.updatedAt.isNullOrBlank())
                    store.finishProtectedMutation(owner, request, result.rowId.takeUnless { request.kind == "delete" }, result.updatedAt)
                }
                "conflict", "capacity", "operation_id_conflict" -> {
                    store.rejectProtectedMutation(owner, request)
                    rejected += request.slot
                }
                else -> error("Protected profile mutation unavailable")
            }
            snapshot = store.syncSnapshot(owner)
        }
        if (rejected.isNotEmpty()) throw ProfileSlotConflict(rejected)
        return true
    }

    internal suspend fun pin(owner: String, kind: String, slot: Int, pin: String?, currentPin: String?): SupabaseProfilePinVerifyResult? {
        val snapshot = store.syncSnapshot(owner)
        if (!enabled(owner, snapshot)) return null
        val rowId = snapshot.serverIds[slot] ?: throw ProfileSlotConflict(setOf(slot))
        val params = buildJsonObject {
            put("p_kind", kind)
            put("p_profile_index", slot)
            put("p_expected_id", rowId)
            put("p_pin", pin)
            put("p_current_pin", currentPin)
        }
        requireOwner(owner)
        val response = rpc.rpc("kinno_profile_pin_v2", params).decodeAs<ProfilePinResponse>()
        requireOwner(owner)
        if (response.status == "conflict") throw ProfileSlotConflict(setOf(slot))
        check(response.status == "applied") { "Protected profile PIN unavailable" }
        return SupabaseProfilePinVerifyResult(response.unlocked, response.retryAfterSeconds)
    }
}

internal fun UserProfile.profilePayload() = buildJsonObject {
    put("profile_index", id)
    put("name", name)
    put("avatar_color_hex", avatarColorHex)
    put("uses_primary_addons", usesPrimaryAddons)
    put("uses_primary_plugins", usesPrimaryPlugins)
    put("avatar_id", avatarId.takeIf { avatarUrl.isNullOrBlank() })
    put("avatar_url", avatarUrl?.takeIf { it.isNotBlank() })
    put("profile_background_id", profileBackgroundId)
    put("profile_background_url", profileBackgroundUrl?.takeIf { it.isNotBlank() })
}

@Serializable
private data class ProfileMutationResponse(val status: String, @SerialName("profile_index") val slot: Int,
    @SerialName("profile_id") val rowId: String? = null, @SerialName("updated_at") val updatedAt: String? = null)

@Serializable
private data class ProfilePinResponse(val status: String, val unlocked: Boolean = false,
    @SerialName("retry_after_seconds") val retryAfterSeconds: Int = 0)
