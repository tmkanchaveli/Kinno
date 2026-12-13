package com.nuvio.tv.data.local

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import com.nuvio.tv.domain.model.DiscoverLocation
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.Buffer
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import java.io.File

/** Identifies the lifetime of this numeric slot within the current process. */
data class ProfileStorageOwner internal constructor(
    val profileId: Int,
    internal val accountGeneration: Long,
    internal val slotGeneration: Long
)

private class ScopedDataStore(
    val store: DataStore<Preferences>,
    val scope: CoroutineScope,
    val job: Job
)

internal val discoverLocationMigration = object : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        legacySearchDiscoverEnabledKey in currentData

    override suspend fun migrate(currentData: Preferences): Preferences {
        val mutable = currentData.toMutablePreferences()
        val legacy = mutable[legacySearchDiscoverEnabledKey]
        if (legacy != null && mutable[discoverLocationKey] == null) {
            val rememberedLocation = mutable[lastNonOffDiscoverLocationKey]?.let {
                runCatching { DiscoverLocation.valueOf(it) }.getOrNull()
            }?.takeIf { it != DiscoverLocation.OFF }
            val resolved = if (legacy && rememberedLocation != null) {
                rememberedLocation
            } else {
                DiscoverLocation.fromLegacySearchDiscoverEnabled(legacy)
            }
            mutable[discoverLocationKey] = resolved.name
        }
        mutable.remove(legacySearchDiscoverEnabledKey)
        return mutable.toPreferences()
    }

    override suspend fun cleanUp() = Unit
}

@Singleton
class ProfileDataStoreFactory @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val cache = ConcurrentHashMap<String, ScopedDataStore>()
    private val deletedProfileIds = ConcurrentHashMap.newKeySet<Int>()
    private val lock = Any()
    private val backupLock = Any()
    @Volatile private var backupGeneration = 0L
    private val slotGenerations = ConcurrentHashMap<Int, Long>()
    @Volatile private var resettingBackups = false
    private val retainedStandaloneDataStoreNames = setOf(
        "app_onboarding",
        "auth_session_notice_store",
        "debug_settings",
        "device_local_player_prefs",
        "profile_lock_state",
        "profile_settings",
        "sentry_settings",
        "torrent_settings",
        "tv_channel_prefs"
    )

    /** Set of DataStore file names that were reset due to corruption during this session. */
    val corruptedFileNames: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun get(profileId: Int, featureName: String): DataStore<Preferences> {
        val fileName = if (profileId == 1) featureName else "${featureName}_p$profileId"
        synchronized(lock) {
            cache[fileName]?.let { return it.store }
            return createAndCache(fileName).store
        }
    }

    suspend fun clearProfile(profileId: Int) {
        if (profileId == 1) return
        synchronized(backupLock) {
            deletedProfileIds.add(profileId)
            slotGenerations[profileId] = (slotGenerations[profileId] ?: 0L) + 1L
        }
        val suffix = "_p$profileId"
        val keysToRemove = synchronized(lock) {
            cache.keys.filter { it.endsWith(suffix) }
        }
        for (key in keysToRemove) {
            val scoped = synchronized(lock) { cache.remove(key) } ?: continue
            runCatching { scoped.store.edit { it.clear() } }
            // Cancel the scope so DataStore releases the file from its active-files
            // registry. Wait for completion before any subsequent get() can create
            // a fresh DataStore for the same path.
            scoped.job.cancel()
            scoped.job.join()
        }
    }

    suspend fun clearProfileScopedData() = withContext(Dispatchers.IO) {
        synchronized(backupLock) {
            backupGeneration++
            resettingBackups = true
        }
        try {
            clearAccountStores()
        } finally {
            synchronized(backupLock) {
                backupGeneration++
                resettingBackups = false
            }
        }
    }

    private suspend fun clearAccountStores() {
        val cachedStores = synchronized(lock) { cache.filterKeys { name -> name !in retainedStandaloneDataStoreNames } }
        cachedStores.values.forEach { scoped ->
            scoped.store.edit { it.clear() }
        }
        synchronized(backupLock) {
            deletedProfileIds.clear()
            slotGenerations.clear()
        }
        corruptedFileNames.clear()

        val cachedFileNames = cachedStores.keys.mapTo(mutableSetOf()) { "$it.preferences_pb" }
        val dataStoreDir = File(context.filesDir, "datastore")
        if (!dataStoreDir.exists()) return
        checkNotNull(dataStoreDir.listFiles()) { "Could not list profile stores" }.forEach { file ->
            if (file.name !in cachedFileNames && isProfileScopedDataStoreFile(file.name)) {
                check(file.delete() || !file.exists()) { "Could not remove profile store" }
            }
        }
    }

    fun isProfileDeleted(profileId: Int): Boolean = profileId in deletedProfileIds

    fun markProfileCreated(profileId: Int) {
        synchronized(backupLock) {
            if (deletedProfileIds.remove(profileId)) {
                slotGenerations[profileId] = (slotGenerations[profileId] ?: 0L) + 1L
            }
        }
    }

    internal fun storageOwner(profileId: Int): ProfileStorageOwner =
        ProfileStorageOwner(profileId, backupGeneration, slotGenerations[profileId] ?: 0L)

    internal fun isCurrentStorageOwner(owner: ProfileStorageOwner): Boolean =
        !resettingBackups && owner.accountGeneration == backupGeneration &&
            owner.profileId !in deletedProfileIds && owner.slotGeneration == (slotGenerations[owner.profileId] ?: 0L)

    /** Make a short file commit indivisible with respect to deletion or account reset. */
    internal fun withCurrentStorageOwner(owner: ProfileStorageOwner, commit: () -> Unit): Boolean = synchronized(backupLock) {
        if (!isCurrentStorageOwner(owner)) return@synchronized false
        commit()
        true
    }

    private fun isProfileScopedDataStoreFile(fileName: String): Boolean {
        val primaryName = fileName.removeSuffix(".bak")
        if (!primaryName.endsWith(".preferences_pb")) return false
        val dataStoreName = primaryName.removeSuffix(".preferences_pb")
        return dataStoreName !in retainedStandaloneDataStoreNames
    }

    private fun createAndCache(fileName: String): ScopedDataStore {
        val job = SupervisorJob()
        val scope = CoroutineScope(Dispatchers.IO + job)
        val migrations = if (fileName == "layout_settings" || fileName.startsWith("layout_settings_p")) {
            listOf(discoverLocationMigration)
        } else {
            emptyList()
        }
        // Ensure the datastore directory exists — prevents ENOENT on first read
        // when a profile-scoped file hasn't been created yet.
        val dataStoreDir = File(context.filesDir, "datastore")
        if (!dataStoreDir.exists()) {
            dataStoreDir.mkdirs()
        }
        // DataStore 1.1.x (okio-based) can throw FileNotFoundException if the file
        // doesn't exist yet and a race condition occurs. Pre-create an empty file
        // to avoid this edge case (DataStore will overwrite on first write).
        val targetFile = File(dataStoreDir, "$fileName.preferences_pb")
        if (!targetFile.exists()) {
            try { targetFile.createNewFile() } catch (_: Exception) { }
        }
        val store = PreferenceDataStoreFactory.create(
            corruptionHandler = androidx.datastore.core.handlers.ReplaceFileCorruptionHandler { ex ->
                Log.e("ProfileDataStoreFactory", "DataStore corrupted ($fileName): ${ex.message} — attempting shadow copy recovery")
                val recovered = recoverFromShadowCopy(fileName)
                if (recovered != null) {
                    Log.i("ProfileDataStoreFactory", "DataStore recovered from shadow copy ($fileName)")
                    recovered
                } else {
                    Log.e("ProfileDataStoreFactory", "DataStore shadow copy unavailable ($fileName) — resetting to empty preferences")
                    corruptedFileNames.add(fileName)
                    emptyPreferences()
                }
            },
            scope = scope,
            migrations = migrations,
            produceFile = { context.preferencesDataStoreFile(fileName) }
        )

        val wrappedStore = ShadowCopyDataStore(store, fileName, scope, this)

        val scoped = ScopedDataStore(wrappedStore, scope, job)
        cache[fileName] = scoped
        return scoped
    }

    internal fun backupGeneration(): Long = backupGeneration

    internal fun writeShadowCopy(fileName: String, generation: Long, bytes: ByteArray): Boolean = synchronized(backupLock) {
        if (resettingBackups || generation != backupGeneration) return@synchronized false
        val backupFile = File(File(context.filesDir, "datastore"), "$fileName.preferences_pb.bak")
        try {
            if (bytes.isEmpty()) {
                !backupFile.exists() || backupFile.delete()
            } else {
                backupFile.writeBytes(bytes)
                true
            }
        } catch (e: Exception) {
            Log.w("ProfileDataStoreFactory", "Failed to write shadow copy for $fileName: ${e.message}")
            false
        }
    }

    private fun recoverFromShadowCopy(fileName: String): Preferences? = synchronized(backupLock) {
        if (resettingBackups) return@synchronized null
        val backupFile = File(File(context.filesDir, "datastore"), "$fileName.preferences_pb.bak")
        if (!backupFile.exists() || backupFile.length() == 0L) return@synchronized null
        try {
            val source = backupFile.inputStream().use { input ->
                Buffer().apply { readFrom(input) }
            }
            val preferences = kotlinx.coroutines.runBlocking {
                PreferencesSerializer.readFrom(source)
            }
            Log.i("ProfileDataStoreFactory", "Parsed shadow copy for $fileName (${preferences.asMap().size} keys)")
            preferences
        } catch (e: Exception) {
            Log.w("ProfileDataStoreFactory", "Shadow copy recovery failed for $fileName: ${e.message}")
            null
        }
    }
}


/** Back up committed preferences without opening the live file while DataStore replaces it. */
internal class ShadowCopyDataStore(
    private val delegate: DataStore<Preferences>,
    private val fileName: String,
    private val scope: CoroutineScope,
    private val factory: ProfileDataStoreFactory
) : DataStore<Preferences> {
    private val shadowWriter = Mutex()
    @Volatile private var shadowWritten = false

    override val data: kotlinx.coroutines.flow.Flow<Preferences>
        get() = delegate.data.also {
            if (!shadowWritten) scheduleShadowCopy(factory.backupGeneration(), initialRead = true)
        }

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
        val generation = factory.backupGeneration()
        val result = delegate.updateData(transform)
        scheduleShadowCopy(generation, initialRead = false)
        return result
    }

    private fun scheduleShadowCopy(generation: Long, initialRead: Boolean) {
        scope.launch(Dispatchers.IO) {
            try {
                shadowWriter.withLock {
                    if (initialRead && shadowWritten) return@withLock
                    // A later commit may overtake its scheduled backup. Read the latest immutable
                    // snapshot inside the writer's turn so an older task cannot restore stale data.
                    val current = delegate.data.first()
                    if (initialRead && current.asMap().isEmpty()) return@withLock
                    val encoded = Buffer()
                    PreferencesSerializer.writeTo(current, encoded)
                    if (factory.writeShadowCopy(fileName, generation, encoded.readByteArray())) shadowWritten = true
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                Log.w("ProfileDataStoreFactory", "Failed to prepare shadow copy for $fileName: ${e.message}")
            }
        }
    }
}
