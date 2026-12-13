package com.nuvio.tv.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.UserProfile
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

private val Context.profileDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "profile_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { ex ->
        android.util.Log.e("ProfileDataStore", "DataStore corrupted: ${ex.message} — resetting to empty")
        emptyPreferences()
    }
)

internal data class StartupProfiles(
    val activeId: Int, val profiles: List<UserProfile>, val useRemembered: Boolean, val splashEnabled: Boolean
) {
    fun canEnterAutomatically(manualSwitch: Boolean): Boolean = !manualSwitch &&
        (profiles.size == 1 || useRemembered) && profiles.any { it.id == activeId }
}

@Singleton
class ProfileDataStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val moshi: Moshi
) {
    private val dataStore = context.profileDataStore
    internal val profileChanges = Mutex()

    private val profilesJsonKey = stringPreferencesKey("profiles_json")
    private val syncAccountKey = stringPreferencesKey("profile_sync_account")
    private val remoteIdsKey = stringSetPreferencesKey("confirmed_remote_profile_ids")
    private val conflictingIdsKey = stringSetPreferencesKey("conflicting_remote_profile_ids")
    private val protectedSyncKey = booleanPreferencesKey("protected_profile_sync")
    private val inFlightKey = stringPreferencesKey("in_flight_profile_mutation")
    private val mutationAdapter = moshi.adapter(ProfileMutationRequest::class.java)
    private val activeProfileIdKey = intPreferencesKey("active_profile_id")
    private val hasEverSelectedProfileKey = booleanPreferencesKey("profile_has_ever_selected")
    private val rememberLastProfileEnabledKey = booleanPreferencesKey("remember_last_profile_enabled")
    private val startupSplashEnabledKey = booleanPreferencesKey("startup_splash_enabled")

    private val profileListType = Types.newParameterizedType(List::class.java, ProfileJson::class.java)

    val profilesList: Flow<List<UserProfile>> = dataStore.data.map { parseProfiles(it[profilesJsonKey]) }

    // Admission needs a single persisted snapshot; independent StateFlow defaults can briefly
    // describe a first-time user or a different slot during cold launch.
    internal val startupProfiles: Flow<StartupProfiles> = dataStore.data.map { prefs ->
        StartupProfiles(
            activeId = prefs[activeProfileIdKey] ?: 1,
            profiles = parseProfiles(prefs[profilesJsonKey]),
            useRemembered = prefs[rememberLastProfileEnabledKey] == true && prefs[hasEverSelectedProfileKey] == true,
            splashEnabled = prefs[startupSplashEnabledKey] ?: true
        )
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    val activeProfileId: Flow<Int> = dataStore.data.map { prefs ->
        prefs[activeProfileIdKey] ?: 1
    }

    val hasEverSelectedProfile: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[hasEverSelectedProfileKey] ?: false
    }

    val rememberLastProfileEnabled: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[rememberLastProfileEnabledKey] ?: false
    }

    val startupSplashEnabled: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[startupSplashEnabledKey] ?: true
    }

    suspend fun setActiveProfile(id: Int) {
        dataStore.edit { prefs ->
            prefs[activeProfileIdKey] = id
            prefs[hasEverSelectedProfileKey] = true
        }
    }

    suspend fun setRememberLastProfileEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[rememberLastProfileEnabledKey] = enabled
        }
    }

    suspend fun setStartupSplashEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[startupSplashEnabledKey] = enabled
        }
    }

    private fun pendingKey(owner: String) = stringSetPreferencesKey("pending_profile_ids_$owner")
    private fun mutationKey(id: Int) = stringPreferencesKey("pending_profile_mutation_$id")
    private fun creationKey(id: Int) = stringPreferencesKey("local_profile_creation_$id")
    private fun serverIdKey(id: Int) = stringPreferencesKey("server_profile_row_id_$id")
    private fun revisionKey(id: Int) = stringPreferencesKey("server_profile_revision_$id")

    private fun MutablePreferences.markPending(id: Int, owner: String?) {
        if (owner != null) {
            bindAccount(owner)
            val key = pendingKey(owner)
            this[key] = this[key].orEmpty() + id.toString()
            this[mutationKey(id)] = UUID.randomUUID().toString()
        }
    }

    private fun MutablePreferences.bindAccount(owner: String) {
        check(this[syncAccountKey] == null || this[syncAccountKey] == owner) { "Profile data belongs to another account" }
        this[syncAccountKey] = owner
    }

    internal suspend fun syncSnapshot(owner: String): ProfileSyncSnapshot {
        val current = dataStore.data.first()
        val key = pendingKey(owner)
        val needsTokens = current[key].orEmpty().mapNotNull { it.toIntOrNull() }.any { current[mutationKey(it)] == null }
        val prefs = if (current[syncAccountKey] == owner && !needsTokens) current else dataStore.edit {
            it.bindAccount(owner)
            for (id in it[key].orEmpty().mapNotNull(String::toIntOrNull)) {
                if (it[mutationKey(id)] == null) it[mutationKey(id)] = UUID.randomUUID().toString()
            }
        }
        val pending = prefs[key].orEmpty().mapNotNull { it.toIntOrNull() }.toSet()
        val confirmed = prefs[remoteIdsKey].orEmpty().mapNotNull { it.toIntOrNull() }.toSet()
        return ProfileSyncSnapshot(
            parseProfiles(prefs[profilesJsonKey]), pending, confirmed,
            pending.associateWith { checkNotNull(prefs[mutationKey(it)]) },
            pending.mapNotNull { id -> prefs[creationKey(id)]?.let { id to it } }.toMap(),
            confirmed.mapNotNull { id -> prefs[serverIdKey(id)]?.let { id to it } }.toMap(),
            confirmed.mapNotNull { id -> prefs[revisionKey(id)]?.let { id to it } }.toMap(),
            prefs[protectedSyncKey] == true,
            prefs[inFlightKey]?.let { checkNotNull(mutationAdapter.fromJson(it)) }
        )
    }

    internal suspend fun registeredCloudAccount(): String? = dataStore.data.first()[syncAccountKey]

    internal suspend fun confirmedWatchRows(owner: String): Map<Int, String> {
        val prefs = dataStore.data.first()
        if (prefs[syncAccountKey] != owner) return emptyMap()
        return prefs[remoteIdsKey].orEmpty().mapNotNull { raw ->
            val id = raw.toIntOrNull() ?: return@mapNotNull null
            prefs[serverIdKey(id)]?.let { id to it }
        }.toMap()
    }

    internal suspend fun markProtected(owner: String) {
        dataStore.edit { it.bindAccount(owner); it[protectedSyncKey] = true }
    }

    internal suspend fun stageProtectedMutation(owner: String, request: ProfileMutationRequest): Boolean {
        val prefs = dataStore.edit {
            it.bindAccount(owner)
            if (it[inFlightKey] == null && it[mutationKey(request.slot)] == request.operationId) {
                it[inFlightKey] = mutationAdapter.toJson(request)
            }
        }
        return prefs[inFlightKey]?.let { mutationAdapter.fromJson(it) } == request
    }

    internal suspend fun finishProtectedMutation(owner: String, request: ProfileMutationRequest, rowId: String?, revision: String?) {
        dataStore.edit { prefs ->
            prefs.bindAccount(owner)
            if (prefs[inFlightKey]?.let { mutationAdapter.fromJson(it) } != request) return@edit
            val slot = request.slot
            val key = pendingKey(owner)
            val known = prefs[remoteIdsKey].orEmpty()
            val sameCreation = request.localCreation == prefs[creationKey(slot)]
            if (rowId != null && sameCreation) {
                prefs[remoteIdsKey] = known + slot.toString()
                prefs[serverIdKey(slot)] = rowId
                prefs[revisionKey(slot)] = checkNotNull(revision)
            } else {
                prefs[remoteIdsKey] = known - slot.toString()
                prefs.remove(serverIdKey(slot))
                prefs.remove(revisionKey(slot))
            }
            if (sameCreation && prefs[mutationKey(slot)] == request.operationId) {
                prefs[key] = prefs[key].orEmpty() - slot.toString()
                prefs.remove(mutationKey(slot))
            } else if (rowId != null && sameCreation && parseProfiles(prefs[profilesJsonKey]).none { it.id == slot }) {
                // The viewer removed an unconfirmed creation while its request was in flight.
                prefs.markPending(slot, owner)
            }
            prefs.remove(inFlightKey)
        }
    }

    internal suspend fun rejectProtectedMutation(owner: String, request: ProfileMutationRequest) {
        dataStore.edit { prefs ->
            prefs.bindAccount(owner)
            if (prefs[inFlightKey]?.let { mutationAdapter.fromJson(it) } != request) return@edit
            prefs.remove(inFlightKey)
            if (prefs[mutationKey(request.slot)] != request.operationId) return@edit
            // An explicitly rejected delete has no local profile left to manage. Restore the
            // authoritative row on the next pull so the viewer can review it and choose again.
            if (request.kind == "delete") {
                val key = pendingKey(owner)
                prefs[key] = prefs[key].orEmpty() - request.slot.toString()
                prefs.remove(mutationKey(request.slot))
                return@edit
            }
            prefs[conflictingIdsKey] = prefs[conflictingIdsKey].orEmpty() + request.slot.toString()
            if (prefs[activeProfileIdKey] == request.slot && request.slot != 1) prefs[activeProfileIdKey] = 1
        }
    }

    internal suspend fun isUnconfirmedSlot(id: Int, owner: String): Boolean {
        val prefs = dataStore.data.first()
        val registeredOwner = prefs[syncAccountKey]
        return (registeredOwner != null && registeredOwner != owner) ||
            id.toString() in prefs[conflictingIdsKey].orEmpty() ||
            (id.toString() in prefs[pendingKey(owner)].orEmpty() && id.toString() !in prefs[remoteIdsKey].orEmpty())
    }

    internal val conflictingProfileIds: Flow<Set<Int>> = dataStore.data.map { prefs ->
        prefs[conflictingIdsKey].orEmpty().mapNotNull { it.toIntOrNull() }.toSet()
    }

    internal suspend fun knownConflictIds(): Set<Int> = conflictingProfileIds.first()

    internal suspend fun recordConflicts(owner: String, pending: Set<Int>, remoteIds: Set<Int>, newlyConflicted: Set<Int>): Set<Int> {
        val prefs = dataStore.edit { current ->
            current.bindAccount(owner)
            val previous = current[conflictingIdsKey].orEmpty().mapNotNull { it.toIntOrNull() }
            // Renaming a local profile to the same name as the remote one does not establish ownership.
            val unresolved = previous.filter { it in remoteIds && it in pending } + newlyConflicted
            if (unresolved.isEmpty()) current.remove(conflictingIdsKey)
            else {
                val blocked = unresolved.map { it.toString() }.toSet()
                current[conflictingIdsKey] = blocked
                val occupiedConflicts = unresolved.filter { it in remoteIds }.map(Int::toString)
                current[remoteIdsKey] = current[remoteIdsKey].orEmpty() - occupiedConflicts.toSet()
                if ((current[activeProfileIdKey] ?: 1) in unresolved) current[activeProfileIdKey] = 1
            }
        }
        return prefs[conflictingIdsKey].orEmpty().mapNotNull { it.toIntOrNull() }.toSet()
    }

    internal suspend fun acknowledge(owner: String, sent: ProfileSyncSnapshot) {
        dataStore.edit { prefs ->
            prefs.bindAccount(owner)
            val key = pendingKey(owner)
            val current = parseProfiles(prefs[profilesJsonKey]).associateBy { it.id }
            val sameCreation = sent.pending.filterTo(mutableSetOf()) { prefs[creationKey(it)] == sent.localCreations[it] }
            val accepted = sameCreation.filter {
                prefs[mutationKey(it)] == sent.mutations[it] && current[it] == sent.profilesById[it]
            }
            // A newly created profile may be removed locally while its first upload is in
            // flight. This acknowledgement establishes ownership of the slot we just wrote.
            val removedDuringUpload = sameCreation.filter { it in sent.profilesById && it !in current }
            for (id in accepted) prefs.remove(mutationKey(id))
            for (id in removedDuringUpload) {
                if (prefs[mutationKey(id)] == null) prefs[mutationKey(id)] = UUID.randomUUID().toString()
            }
            prefs[key] = prefs[key].orEmpty() - accepted.map { it.toString() }.toSet() +
                removedDuringUpload.map { it.toString() }
            val skippedCreations = sent.pending - sameCreation
            for (id in sent.pending) {
                if (id !in sent.profilesById || id in skippedCreations || id.toString() !in prefs[remoteIdsKey].orEmpty()) {
                    prefs.remove(serverIdKey(id))
                }
            }
            prefs[remoteIdsKey] = (sent.profilesById.keys - skippedCreations).map { it.toString() }.toSet()
        }
    }

    suspend fun upsertProfile(profile: UserProfile, owner: String?) {
        dataStore.edit { prefs ->
            val current = parseProfiles(prefs[profilesJsonKey]).toMutableList()
            val index = current.indexOfFirst { it.id == profile.id }
            if (index >= 0) {
                current[index] = profile
            } else {
                current.add(profile)
                if (owner != null) prefs[creationKey(profile.id)] = UUID.randomUUID().toString()
            }
            prefs[profilesJsonKey] = serializeProfiles(current)
            prefs.markPending(profile.id, owner)
        }
    }

    suspend fun deleteProfile(id: Int, owner: String?) {
        if (id == 1) return
        dataStore.edit { prefs ->
            val current = parseProfiles(prefs[profilesJsonKey]).toMutableList()
            current.removeAll { it.id == id }
            prefs[profilesJsonKey] = serializeProfiles(current)
            if (owner != null) {
                prefs.bindAccount(owner)
                if (id.toString() in prefs[remoteIdsKey].orEmpty() && id.toString() !in prefs[conflictingIdsKey].orEmpty()) {
                    prefs.markPending(id, owner)
                } else {
                    // Removing an unconfirmed local slot grants no authority to delete another
                    // device's independently created profile or cloud setup at that index.
                    val key = pendingKey(owner)
                    prefs[key] = prefs[key].orEmpty() - id.toString()
                    prefs.remove(mutationKey(id))
                    prefs[conflictingIdsKey] = prefs[conflictingIdsKey].orEmpty() - id.toString()
                }
            }
            if ((prefs[activeProfileIdKey] ?: 1) == id) {
                prefs[activeProfileIdKey] = 1
            }
        }
    }

    internal suspend fun replaceRemoteProfiles(
        owner: String,
        snapshot: ProfileSyncSnapshot,
        replacedSlots: Set<Int>,
        supersededDeletes: Set<Int>
    ) {
        dataStore.edit { prefs ->
            prefs.bindAccount(owner)
            val oldIds = prefs[remoteIdsKey].orEmpty().mapNotNull(String::toIntOrNull)
            for (id in oldIds) {
                if (id !in snapshot.serverIds) prefs.remove(serverIdKey(id))
                if (id !in snapshot.revisions) prefs.remove(revisionKey(id))
            }
            for ((id, rowId) in snapshot.serverIds) prefs[serverIdKey(id)] = rowId
            for ((id, revision) in snapshot.revisions) prefs[revisionKey(id)] = revision
            prefs[remoteIdsKey] = snapshot.confirmedRemoteIds.map { it.toString() }.toSet()
            val normalizedProfiles = normalizeProfiles(snapshot.profiles)
            prefs[profilesJsonKey] = serializeProfiles(normalizedProfiles)
            for (id in replacedSlots) prefs.remove(creationKey(id))
            if (supersededDeletes.isNotEmpty()) {
                val key = pendingKey(owner)
                prefs[key] = prefs[key].orEmpty() - supersededDeletes.map(Int::toString).toSet()
                for (id in supersededDeletes) prefs.remove(mutationKey(id))
            }
            val activeId = prefs[activeProfileIdKey] ?: 1
            if (activeId in replacedSlots || normalizedProfiles.none { it.id == activeId }) {
                prefs[activeProfileIdKey] = 1
            }
        }
    }

    suspend fun clearAll() {
        dataStore.edit { prefs ->
            prefs.clear()
        }
    }

    private fun defaultPrimaryProfile() = UserProfile(
        id = 1,
        name = context.getString(R.string.profile_default_name, 1),
        avatarColorHex = "#1E88E5"
    )

    private fun parseProfiles(json: String?): List<UserProfile> {
        if (json.isNullOrBlank()) return listOf(defaultPrimaryProfile())
        return try {
            val adapter = moshi.adapter<List<ProfileJson>>(profileListType)
            val parsed = adapter.fromJson(json) ?: return listOf(defaultPrimaryProfile())
            normalizeProfiles(parsed.map { it.toDomain() })
        } catch (e: Exception) {
            listOf(defaultPrimaryProfile())
        }
    }

    private fun normalizeProfiles(profiles: List<UserProfile>): List<UserProfile> {
        val nonEmpty = profiles.ifEmpty { listOf(defaultPrimaryProfile()) }
        if (nonEmpty.any { it.id == 1 }) return nonEmpty
        return listOf(defaultPrimaryProfile()) + nonEmpty
    }

    private fun serializeProfiles(profiles: List<UserProfile>): String {
        val adapter = moshi.adapter<List<ProfileJson>>(profileListType)
        return adapter.toJson(profiles.map { ProfileJson.fromDomain(it) })
    }
}

internal data class ProfileSyncSnapshot(
    val profiles: List<UserProfile>,
    val pending: Set<Int>,
    val confirmedRemoteIds: Set<Int>,
    val mutations: Map<Int, String> = emptyMap(),
    val localCreations: Map<Int, String> = emptyMap(),
    val serverIds: Map<Int, String> = emptyMap(),
    val revisions: Map<Int, String> = emptyMap(),
    val protectedSync: Boolean = false,
    val inFlight: ProfileMutationRequest? = null
) {
    val profilesById = profiles.associateBy { it.id }
    val deletedIds get() = pending - profilesById.keys

    fun conflictingSlots(remote: List<UserProfile>): Set<Int> =
        remote.filter { incoming ->
            incoming.id != 1 && incoming.id in pending && incoming.id !in confirmedRemoteIds &&
                incoming.id in profilesById
        }.mapTo(mutableSetOf()) { it.id }

    fun mergedWith(remote: List<UserProfile>): List<UserProfile> {
        if (remote.isEmpty()) return profiles
        val remoteIds = remote.mapTo(mutableSetOf()) { it.id }
        // Before this feature shipped, a locally created profile could be missing on the
        // server without leaving a journal entry. Absence alone does not prove deletion.
        val locallyRetained = profiles.filter {
            it.id in pending || (it.id !in remoteIds && it.id !in confirmedRemoteIds)
        }
        return (remote.filterNot { it.id in pending } + locallyRetained).sortedBy { it.id }
    }
}

@com.squareup.moshi.JsonClass(generateAdapter = true)
internal data class ProfileMutationRequest(
    val operationId: String,
    val slot: Int,
    val kind: String,
    val expectedId: String?,
    val expectedRevision: String?,
    val profile: ProfileJson?,
    val localCreation: String?
)

internal class ProfileSlotConflict(val ids: Set<Int>) : IllegalStateException("Different profiles occupy the same cloud slot")

@com.squareup.moshi.JsonClass(generateAdapter = true)
internal data class ProfileJson(
    val id: Int,
    val name: String,
    val avatarColorHex: String,
    val usesPrimaryAddons: Boolean = false,
    val usesPrimaryPlugins: Boolean = false,
    val avatarId: String? = null,
    val avatarUrl: String? = null,
    val profileBackgroundId: String? = null,
    val profileBackgroundUrl: String? = null
) {
    fun toDomain() = UserProfile(
        id = id,
        name = name,
        avatarColorHex = avatarColorHex,
        usesPrimaryAddons = usesPrimaryAddons,
        usesPrimaryPlugins = usesPrimaryPlugins,
        avatarId = avatarId,
        avatarUrl = avatarUrl,
        profileBackgroundId = profileBackgroundId,
        profileBackgroundUrl = profileBackgroundUrl
    )

    companion object {
        fun fromDomain(profile: UserProfile) = ProfileJson(
            id = profile.id,
            name = profile.name,
            avatarColorHex = profile.avatarColorHex,
            usesPrimaryAddons = profile.usesPrimaryAddons,
            usesPrimaryPlugins = profile.usesPrimaryPlugins,
            avatarId = profile.avatarId,
            avatarUrl = profile.avatarUrl,
            profileBackgroundId = profile.profileBackgroundId,
            profileBackgroundUrl = profile.profileBackgroundUrl
        )
    }
}
