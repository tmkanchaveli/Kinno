package com.nuvio.tv.core.sync

import android.util.Log
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.CollectionSyncSnapshot
import com.nuvio.tv.domain.model.Collection
import com.nuvio.tv.data.local.CollectionsDataStore
import com.nuvio.tv.data.remote.supabase.SupabaseCollectionBlob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "CollectionSyncService"

@Singleton
class CollectionSyncService @Inject constructor(
    private val authManager: AuthManager,
    private val collectionsDataStore: CollectionsDataStore,
    private val profileManager: ProfileManager,
    private val syncClientIdentity: SyncClientIdentity
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val json = Json { ignoreUnknownKeys = true }
    private val pendingPushes = mutableMapOf<ProfileSurfaceOwner, Job>()
    private val syncLocks = ConcurrentHashMap<Int, Mutex>()

    private val access = ProfileSurfaceAccess(authManager, profileManager)

    internal fun captureOwner() = access.capture()

    internal suspend fun collectionsFor(owner: ProfileSurfaceOwner) =
        access.local(owner, collectionsDataStore::getCurrentCollections).orEmpty()

    internal suspend fun editLocal(owner: ProfileSurfaceOwner, transform: (List<Collection>) -> List<Collection>) {
        if (access.local(owner) { collectionsDataStore.editLocal(it, owner.accountId, transform) } != null) triggerPush(owner)
    }

    private suspend fun uploadPending(owner: ProfileSurfaceOwner, pending: CollectionSyncSnapshot) {
        if (owner.accountId == null || pending.pendingAccount != owner.accountId) return
        val params = buildJsonObject {
            put("p_profile_id", owner.profileId)
            put("p_collections_json", pending.json?.let(Json::parseToJsonElement) ?: JsonArray(emptyList()))
            putSyncOriginClientId(syncClientIdentity)
        }
        access.rpc(owner, "sync_push_collections", params)
        access.local(owner) { collectionsDataStore.acknowledge(it, pending) }
    }

    internal suspend fun pullFromRemote(owner: ProfileSurfaceOwner): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val id = owner.profileId
            val applied = syncLocks.computeIfAbsent(id) { Mutex() }.withLock {
                val initial = access.local(owner, collectionsDataStore::syncSnapshot) ?: return@withLock false
                if (profileManager.isUnconfirmedRemoteSlot(id)) return@withLock false
                if (initial.pendingAccount != null) {
                    // Also retries after process death, when the debounce job no longer exists.
                    uploadPending(owner, initial)
                    return@withLock false
                }
                val response = access.rpc(owner, "sync_pull_collections", buildJsonObject { put("p_profile_id", id) })
                val row = json.decodeFromString<List<SupabaseCollectionBlob>>(response).firstOrNull { it.profileId == id }
                    ?: return@withLock false
                val remote = row.collectionsJson as? JsonArray ?: return@withLock false
                if (remote.toString() == (initial.json ?: "[]")) return@withLock false
                if (remote.isNotEmpty() && !collectionsDataStore.validateCollectionsJson(remote.toString()).valid) return@withLock false
                val incoming = collectionsDataStore.importFromJson(remote.toString())
                if (remote.isNotEmpty() && incoming.isEmpty()) return@withLock false
                access.local(owner) { collectionsDataStore.applyRemote(it, initial, incoming) } ?: false
            }
            Result.success(applied)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Collection pull failed for profile ${owner.profileId} (${error.javaClass.simpleName})")
            Result.failure(error)
        }
    }

    /** Existing foreground/periodic sync retries unsent edits without fetching clean collections. */
    internal suspend fun flushPending(owner: ProfileSurfaceOwner): Boolean {
        return try {
            syncLocks.computeIfAbsent(owner.profileId) { Mutex() }.withLock {
                val pending = access.local(owner, collectionsDataStore::syncSnapshot) ?: return@withLock
                if (pending.pendingAccount != null && !profileManager.isUnconfirmedRemoteSlot(owner.profileId)) {
                    uploadPending(owner, pending)
                }
            }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Collection push failed for profile ${owner.profileId} (${error.javaClass.simpleName})")
            false
        }
    }

    internal fun triggerPush(owner: ProfileSurfaceOwner): Job? {
        if (owner.accountId == null || authManager.currentUserId != owner.accountId) return null
        synchronized(pendingPushes) {
            pendingPushes.remove(owner)?.cancel()
            val job = scope.launch(start = CoroutineStart.LAZY) {
                delay(500)
                // Later edits may replace a timer, but an already dispatched push must finish in order.
                synchronized(pendingPushes) { pendingPushes.remove(owner, coroutineContext[Job]) }
                flushPending(owner)
            }
            pendingPushes[owner] = job
            job.start()
            return job
        }
    }
}
