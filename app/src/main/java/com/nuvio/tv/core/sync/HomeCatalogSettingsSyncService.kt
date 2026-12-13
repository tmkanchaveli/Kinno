package com.nuvio.tv.core.sync

import android.util.Log
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.CollectionsDataStore
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.remote.supabase.SupabaseHomeCatalogSettingsBlob
import com.nuvio.tv.data.local.AddonPreferences
import com.nuvio.tv.data.repository.AddonRepositoryImpl
import com.nuvio.tv.domain.model.Collection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "HomeCatalogSettingsSyncService"
private const val HOME_CATALOG_SHARED_SYNC_PLATFORM = "home_catalog_shared"
private const val HIDE_UNRELEASED_CONTENT_KEY = "hide_unreleased_content"

@Serializable
data class SyncCatalogItem(
    @SerialName("addon_id") val addonId: String,
    val type: String,
    @SerialName("catalog_id") val catalogId: String,
    val enabled: Boolean = true,
    val order: Int = 0,
    @SerialName("custom_title") val customTitle: String = "",
    @SerialName("is_collection") val isCollection: Boolean = false,
    @SerialName("collection_id") val collectionId: String = "",
)

@Serializable
data class SyncHomeCatalogPayload(
    @SerialName("hide_unreleased_content") val hideUnreleasedContent: Boolean = false,
    val items: List<SyncCatalogItem> = emptyList(),
)

internal fun mergeHomeCatalogSettingsJson(
    remoteJson: JsonObject?,
    localJson: JsonObject
): JsonObject = buildJsonObject {
    remoteJson?.forEach { (key, value) -> put(key, value) }
    localJson.forEach { (key, value) -> put(key, value) }
}

@Singleton
class HomeCatalogSettingsSyncService @Inject constructor(
    private val addonPreferences: AddonPreferences,
    private val authManager: AuthManager,
    private val layoutPreferenceDataStore: LayoutPreferenceDataStore,
    private val profileManager: ProfileManager,
    private val addonRepository: AddonRepositoryImpl,
    private val collectionsDataStore: CollectionsDataStore,
    private val syncClientIdentity: SyncClientIdentity
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val access = ProfileSurfaceAccess(authManager, profileManager)
    private val locks = ConcurrentHashMap<Int, Mutex>()
    private val timers = mutableMapOf<ProfileSurfaceOwner, Job>()

    internal fun captureOwner() = access.capture()

    internal suspend fun editLocal(owner: ProfileSurfaceOwner, edit: suspend LayoutPreferenceDataStore.(Int) -> Unit) {
        if (access.local(owner) { layoutPreferenceDataStore.edit(it) } == null || owner.accountId == null) return
        synchronized(timers) {
            timers.remove(owner)?.cancel()
            val job = scope.launch(start = CoroutineStart.LAZY) {
                delay(500)
                synchronized(timers) { timers.remove(owner, coroutineContext[Job]) }
                pushToRemote(owner)
            }
            timers[owner] = job
            job.start()
        }
    }

    private data class LocalCatalogInputs(
        val settings: LocalHomeCatalogSettingsState,
        val urls: List<String>,
        val collections: List<Collection>
    )

    private suspend fun inputs(owner: ProfileSurfaceOwner) = access.local(owner) { id ->
        LocalCatalogInputs(layoutPreferenceDataStore.getHomeCatalogSettingsState(id),
            addonPreferences.enabledCatalogUrls(id), collectionsDataStore.getCurrentCollections(id))
    }

    private suspend fun payload(local: LocalCatalogInputs) = buildHomeCatalogSyncPayload(
        addons = addonRepository.catalogManifests(local.urls), collections = local.collections, localState = local.settings
    )

    internal suspend fun pushToRemote(owner: ProfileSurfaceOwner): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            locks.computeIfAbsent(owner.profileId) { Mutex() }.withLock {
                if (owner.accountId == null || profileManager.isUnconfirmedRemoteSlot(owner.profileId)) return@withLock
                val local = inputs(owner) ?: return@withLock
                val localJson = json.encodeToJsonElement(SyncHomeCatalogPayload.serializer(), payload(local)).jsonObject
                val sharedJson = fetchRemoteBlob(owner)?.settingsJson
                val params = buildJsonObject {
                    put("p_profile_id", owner.profileId)
                    put("p_settings_json", mergeHomeCatalogSettingsJson(sharedJson, localJson))
                    put("p_platform", HOME_CATALOG_SHARED_SYNC_PLATFORM)
                    putSyncOriginClientId(syncClientIdentity)
                }
                access.rpc(owner, "sync_push_home_catalog_settings", params)
            }
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Home catalog push failed for profile ${owner.profileId} (${error.javaClass.simpleName})")
            Result.failure(error)
        }
    }

    internal suspend fun pullFromRemote(owner: ProfileSurfaceOwner): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val applied = locks.computeIfAbsent(owner.profileId) { Mutex() }.withLock {
                if (owner.accountId == null || profileManager.isUnconfirmedRemoteSlot(owner.profileId)) return@withLock false
                if (synchronized(timers) { timers.containsKey(owner) }) return@withLock false
                val settings = access.local(owner, layoutPreferenceDataStore::getHomeCatalogSettingsState) ?: return@withLock false
                if (settings.disabledKeys.any(::hasLegacyHomeCatalogDisabledKeyFormat)) {
                    val local = inputs(owner) ?: return@withLock false
                    val migrated = payload(local)
                    if (migrated.items.isNotEmpty()) return@withLock access.local(owner) {
                        layoutPreferenceDataStore.applyCatalogSettingsFromRemote(migrated, it, local.settings)
                    } ?: false
                }
                val remote = fetchRemoteBlob(owner)?.settingsJson ?: return@withLock false
                val decoded = json.decodeFromJsonElement(SyncHomeCatalogPayload.serializer(), remote)
                if (decoded.items.isEmpty()) return@withLock false
                val effective = if (HIDE_UNRELEASED_CONTENT_KEY in remote) decoded
                    else decoded.copy(hideUnreleasedContent = settings.hideUnreleasedContent)
                access.local(owner) { layoutPreferenceDataStore.applyCatalogSettingsFromRemote(effective, it, settings) } ?: false
            }
            Result.success(applied)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Home catalog pull failed for profile ${owner.profileId} (${error.javaClass.simpleName})")
            Result.failure(error)
        }
    }

    private suspend fun fetchRemoteBlob(owner: ProfileSurfaceOwner): SupabaseHomeCatalogSettingsBlob? {
        val params = buildJsonObject {
            put("p_profile_id", owner.profileId)
            put("p_platform", HOME_CATALOG_SHARED_SYNC_PLATFORM)
        }
        val response = access.rpc(owner, "sync_pull_home_catalog_settings", params)
        return json.decodeFromString<List<SupabaseHomeCatalogSettingsBlob>>(response).firstOrNull { it.profileId == owner.profileId }
    }
}
