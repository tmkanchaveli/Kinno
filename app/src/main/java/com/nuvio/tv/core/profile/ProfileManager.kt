package com.nuvio.tv.core.profile

import android.content.Context
import com.nuvio.tv.R
import com.nuvio.tv.data.local.ProfileDataStore
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.data.local.ProfileStorageOwner
import com.nuvio.tv.data.local.StartupProfiles
import com.nuvio.tv.data.local.ProfileSyncSnapshot
import com.nuvio.tv.data.local.ProfileSlotConflict
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.sync.WatchQueueRecovery
import dagger.Lazy
import com.nuvio.tv.domain.model.UserProfile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.withLock
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ProfileManager @Inject constructor(
    private val profileDataStore: ProfileDataStore,
    private val factory: ProfileDataStoreFactory,
    private val credentialStores: Set<@JvmSuppressWildcards ProfileScopedCredentialStore>,
    @ApplicationContext private val context: Context,
    private val watchQueueRecovery: WatchQueueRecovery,
    private val auth: Lazy<AuthManager>
) {
    companion object {
        const val MAX_PROFILES = 6
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    internal val startupProfiles: StateFlow<StartupProfiles?> = profileDataStore.startupProfiles
        .stateIn(scope, SharingStarted.Eagerly, null)

    val activeProfileId: StateFlow<Int> = profileDataStore.activeProfileId
        .stateIn(scope, SharingStarted.Eagerly, 1)

    val activeProfileReady: StateFlow<Boolean> = profileDataStore.activeProfileId
        .map { true }
        .stateIn(scope, SharingStarted.Eagerly, false)

    val hasEverSelectedProfile: StateFlow<Boolean> = profileDataStore.hasEverSelectedProfile
        .stateIn(scope, SharingStarted.Eagerly, false)

    val rememberLastProfileEnabled: StateFlow<Boolean> = profileDataStore.rememberLastProfileEnabled
        .stateIn(scope, SharingStarted.Eagerly, false)

    val startupSplashEnabled: StateFlow<Boolean> = profileDataStore.startupSplashEnabled
        .stateIn(scope, SharingStarted.Eagerly, false)

    val profiles: StateFlow<List<UserProfile>> = startupProfiles.filterNotNull().map { it.profiles }
        .stateIn(scope, SharingStarted.Eagerly, listOf(
            UserProfile(id = 1, name = context.getString(R.string.profile_default_name, 1), avatarColorHex = "#1E88E5")
        ))

    val activeProfile: UserProfile?
        get() = profiles.value.find { it.id == activeProfileId.value }

    val isPrimaryProfileActive: Boolean
        get() = activeProfileId.value == 1

    val canCreateProfile: Boolean
        get() = profiles.value.size < MAX_PROFILES

    /** Finish the local write before deletion/reuse can replace its backing stores. */
    internal suspend fun withActiveStorageOwner(owner: ProfileStorageOwner, write: suspend () -> Unit) {
        profileDataStore.profileChanges.withLock {
            if (activeProfileId.value == owner.profileId && factory.isCurrentStorageOwner(owner)) write()
        }
    }

    /** An in-flight sync may finish for an inactive profile, but never for a reused slot. */
    internal suspend fun <T> withCurrentStorageOwner(owner: ProfileStorageOwner, block: suspend () -> T): T? =
        profileDataStore.profileChanges.withLock {
            if (factory.isCurrentStorageOwner(owner)) block() else null
        }

    internal fun storageOwner(id: Int): ProfileStorageOwner = factory.storageOwner(id)

    internal suspend fun setActiveProfile(owner: ProfileStorageOwner, canEnter: () -> Boolean): Boolean =
        profileDataStore.profileChanges.withLock {
            if (profileDataStore.profilesList.first().none { it.id == owner.profileId } ||
                !factory.isCurrentStorageOwner(owner) || !canEnter()) return@withLock false
            profileDataStore.setActiveProfile(owner.profileId)
            activeProfileId.first { it == owner.profileId }
            canEnter()
        }

    suspend fun setRememberLastProfileEnabled(enabled: Boolean) {
        profileDataStore.setRememberLastProfileEnabled(enabled)
    }

    suspend fun setStartupSplashEnabled(enabled: Boolean) {
        profileDataStore.setStartupSplashEnabled(enabled)
    }

    suspend fun createProfile(
        name: String,
        avatarColorHex: String,
        usesPrimaryAddons: Boolean = false,
        usesPrimaryPlugins: Boolean = false,
        avatarId: String? = null
    ): UserProfile? = profileDataStore.profileChanges.withLock {
        val owner = auth.get().currentUserId
        val current = profileDataStore.profilesList.first()
        if (current.size >= MAX_PROFILES) return@withLock null

        // Reusing a slot before its cloud cleanup succeeds can give the new profile the old one's data.
        val usedIds = current.map { it.id }.toSet() + owner?.let { profileDataStore.syncSnapshot(it).deletedIds }.orEmpty()
        val nextId = (2..MAX_PROFILES).firstOrNull { it !in usedIds } ?: return@withLock null

        val profile = UserProfile(
            id = nextId,
            name = name.trim().ifEmpty { context.getString(R.string.profile_default_name, nextId) },
            avatarColorHex = avatarColorHex,
            usesPrimaryAddons = usesPrimaryAddons,
            usesPrimaryPlugins = usesPrimaryPlugins,
            avatarId = avatarId
        )
        factory.markProfileCreated(nextId)
        profileDataStore.upsertProfile(profile, owner)
        profiles.first { entries -> entries.any { it.id == nextId } }
        profile
    }

    suspend fun deleteProfile(id: Int, canDelete: () -> Boolean = { true }): Boolean = profileDataStore.profileChanges.withLock {
        val owner = auth.get().currentUserId
        if (id == 1 || profileDataStore.profilesList.first().none { it.id == id }) return@withLock false
        if (owner != null) {
            profileDataStore.syncSnapshot(owner)
            requireCurrentAccount(owner)
        }
        if (!canDelete()) return@withLock false
        removeLocalProfileData(id)
        profileDataStore.deleteProfile(id, owner)
        true
    }

    internal suspend fun reconcileProfiles(
        owner: String,
        remote: List<UserProfile>,
        serverIds: Map<Int, String> = emptyMap(),
        revisions: Map<Int, String> = emptyMap()
    ): ProfileSyncSnapshot =
        profileDataStore.profileChanges.withLock {
            requireCurrentAccount(owner)
            val local = profileDataStore.syncSnapshot(owner)
            val remoteIds = remote.mapTo(mutableSetOf()) { it.id }
            val replacements = serverIds.keys.filterTo(mutableSetOf()) { id ->
                id != 1 && local.serverIds[id]?.let { it != serverIds[id] } == true
            }
            // The old row has gone. A queued deletion has no authority over its replacement.
            val supersededDeletes = replacements.intersect(local.deletedIds)
            val retained = local.copy(pending = local.pending - supersededDeletes)
            val missingEdits = if (remote.isEmpty()) emptySet() else retained.pending.filterTo(mutableSetOf()) {
                it != 1 && it in local.confirmedRemoteIds && it in local.profilesById && it !in remoteIds
            }
            val writeConflicts = retained.conflictingSlots(remote) + replacements.intersect(retained.pending) + missingEdits
            val conflicts = profileDataStore.recordConflicts(owner, retained.pending, remoteIds, writeConflicts)
            if (conflicts.isNotEmpty()) throw ProfileSlotConflict(conflicts)
            val merged = retained.mergedWith(remote)
            // Some older servers omit the row UUID. Preserve the last observed UUID while the row exists.
            val observedIds = local.serverIds.filterKeys { it in remoteIds } + serverIds
            // Pending edits retain the revision they started from. Learning a newer revision
            // here would turn the next conditional write into an unconditional overwrite.
            val observedRevisions = local.revisions.filterKeys { it in remoteIds } + revisions.filterKeys { it !in retained.pending }
            val snapshot = retained.copy(profiles = merged, confirmedRemoteIds = remoteIds,
                serverIds = observedIds, revisions = observedRevisions)
            requireCurrentAccount(owner)
            if (remote.isNotEmpty() &&
                (merged != local.profiles || remoteIds != local.confirmedRemoteIds ||
                    observedIds != local.serverIds || observedRevisions != local.revisions)) {
                val retainedIds = merged.mapTo(mutableSetOf()) { it.id }
                val replacedLocal = replacements.intersect(local.profilesById.keys)
                ((local.profilesById.keys - retainedIds) + replacedLocal).forEach { id ->
                    requireCurrentAccount(owner)
                    removeLocalProfileData(id)
                }
                // Keep a removed ID in the durable list until its cleanup succeeds. An interrupted
                // pass then retries before that numeric slot is made available to a new profile.
                requireCurrentAccount(owner)
                profileDataStore.replaceRemoteProfiles(owner, snapshot, replacements, supersededDeletes)
                ((retainedIds - local.profilesById.keys) + replacedLocal).forEach(factory::markProfileCreated)
            }
            requireCurrentAccount(owner)
            val retainedSlots = merged.mapTo(mutableSetOf(), UserProfile::id)
            watchQueueRecovery.restore(owner, serverIds.filterKeys { it in retainedSlots })
            snapshot
        }

    internal suspend fun acknowledgeProfiles(owner: String, sent: ProfileSyncSnapshot) =
        profileDataStore.profileChanges.withLock {
            requireCurrentAccount(owner)
            profileDataStore.acknowledge(owner, sent)
        }

    internal suspend fun isUnconfirmedRemoteSlot(id: Int): Boolean {
        val owner = auth.get().currentUserId ?: return false
        return profileDataStore.isUnconfirmedSlot(id, owner) || auth.get().currentUserId != owner
    }

    internal val conflictingProfileIds get() = profileDataStore.conflictingProfileIds

    internal suspend fun hasKnownSlotConflict(id: Int): Boolean = id in profileDataStore.knownConflictIds()

    private fun requireCurrentAccount(owner: String) {
        check(auth.get().currentUserId == owner) { "The profile account has changed" }
    }

    private suspend fun removeLocalProfileData(id: Int) {
        if (id == 1) return
        credentialStores.forEach { store -> store.removeProfile(id) }
        deleteProfileDataAsync(id)
    }

    suspend fun updateProfile(profile: UserProfile): Boolean = profileDataStore.profileChanges.withLock {
        val owner = auth.get().currentUserId
        if (profileDataStore.profilesList.first().none { it.id == profile.id }) return@withLock false
        profileDataStore.upsertProfile(profile, owner)
        true
    }

    private suspend fun deleteProfileDataAsync(profileId: Int) = withContext(Dispatchers.IO) {
        if (profileId == 1) return@withContext

        factory.clearProfile(profileId)

        val suffixWithExtension = "_p${profileId}.preferences_pb"
        val dataStoreDir = File(context.filesDir, "datastore")
        if (dataStoreDir.exists()) {
            dataStoreDir.listFiles()?.forEach { file ->
                // Shadow copies too: a store that fails to parse is restored from its .bak.
                if (file.name.endsWith(suffixWithExtension) || file.name.endsWith("$suffixWithExtension.bak")) {
                    check(file.delete() || !file.exists()) { "Unable to remove profile preferences" }
                }
            }
        }

        val pluginCodeDir = File(context.filesDir, "plugin_code_p${profileId}")
        if (pluginCodeDir.exists()) {
            check(pluginCodeDir.deleteRecursively() || !pluginCodeDir.exists()) { "Unable to remove profile plugins" }
        }

        // Continue Watching cache that Home shows before its pipeline has run.
        File(context.filesDir, "cw_enrichment").listFiles()?.forEach { file ->
            if (file.name == "inprogress_$profileId.json" || file.name == "nextup_$profileId.json") {
                check(file.delete() || !file.exists()) { "Unable to remove profile artwork cache" }
            }
        }
    }
}
