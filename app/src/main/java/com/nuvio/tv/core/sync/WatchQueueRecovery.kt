package com.nuvio.tv.core.sync

import android.content.Context
import com.nuvio.tv.core.profile.ProtectedProfilePreferences
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.domain.model.ServerConfiguration
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class WatchQueueArchive(val id: String, val rowId: String, val queue: WatchQueueSnapshot)

@Serializable
internal data class UnresolvedWatchQueue(val priorRowId: String?, val queue: WatchQueueSnapshot)

internal fun watchRecoveryNamespace(backend: String, userId: String): String =
    MessageDigest.getInstance("SHA-256")
        .digest((backend.trimEnd('/') + "\n" + userId).toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

/** Accessed under ProfileDataStore.profileChanges when a session ends or its remote rows are confirmed. */
@Singleton
class WatchQueueRecovery internal constructor(
    private val mutations: WatchStateMutationStore,
    private val server: ServerConfiguration,
    private val storage: (String) -> ProtectedProfilePreferences
) {
    @Inject constructor(@ApplicationContext context: Context, mutations: WatchStateMutationStore, server: ServerConfiguration)
        : this(mutations, server, { namespace -> ProtectedProfilePreferences(context,
            "watch_recovery_$namespace", "kinno.watch.recovery.$namespace") })

    internal fun discard(namespace: String) = storage(namespace).clear()

    internal fun legacyNamespace(account: String?) = "legacy." + watchRecoveryNamespace(server.backendUrl, account.orEmpty())

    private fun quarantine(namespace: String, slot: Int, rowId: String?, queue: WatchQueueSnapshot) {
        // Stored separately: a subsequently created profile in this slot can never consume these edits.
        val archive = storage("$namespace.unresolved")
        val earlier = archive.read(slot, discardUnreadable = false)?.let {
            Json.decodeFromString<List<UnresolvedWatchQueue>>(it)
        }.orEmpty()
        val entry = UnresolvedWatchQueue(rowId, queue)
        if (entry !in earlier) archive.write(slot, Json.encodeToString(earlier + entry))
    }

    internal suspend fun preserve(namespace: String, rows: Map<Int, String>) {
        val archive = storage(namespace)
        for (slot in 1..ProfileManager.MAX_PROFILES) {
            val local = mutations.snapshot(slot)
            if (local.isEmpty()) continue
            val rowId = rows[slot]
            if (rowId == null) {
                quarantine(namespace, slot, null, local)
                continue
            }
            val previous = archive.read(slot, discardUnreadable = false)?.let { Json.decodeFromString<WatchQueueArchive>(it) }
            if (previous != null && previous.rowId != rowId) quarantine(namespace, slot, previous.rowId, previous.queue)
            val queue = if (previous?.rowId == rowId) mutations.mergeQueues(previous.queue, local) else local
            archive.write(slot, Json.encodeToString(WatchQueueArchive.serializer(),
                WatchQueueArchive(UUID.randomUUID().toString(), rowId, queue)))
        }
    }

    internal suspend fun restore(userId: String, confirmedRows: Map<Int, String>) {
        val namespace = watchRecoveryNamespace(server.backendUrl, userId)
        val archive = storage(namespace)
        for ((slot, rowId) in confirmedRows) {
            val saved = archive.read(slot, discardUnreadable = false)?.let { Json.decodeFromString<WatchQueueArchive>(it) } ?: continue
            if (saved.rowId == rowId) {
                mutations.restore(slot, saved)
            } else {
                quarantine(namespace, slot, saved.rowId, saved.queue)
            }
            archive.write(slot, null)
        }
    }
}
