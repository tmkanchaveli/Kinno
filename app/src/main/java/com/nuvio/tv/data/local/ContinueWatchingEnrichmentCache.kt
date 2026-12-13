package com.nuvio.tv.data.local

import android.content.Context
import android.util.Log
import androidx.annotation.Keep
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.nuvio.tv.core.profile.ProfileManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

// Gson persists field names across debug/release upgrades; these are a disk format.
@Keep
data class CachedNextUpItem(
    val contentId: String,
    val contentType: String,
    val name: String,
    val poster: String?,
    val backdrop: String?,
    val logo: String?,
    val videoId: String,
    val season: Int,
    val episode: Int,
    val episodeTitle: String?,
    val episodeDescription: String? = null,
    val thumbnail: String?,
    val released: String? = null,
    val hasAired: Boolean = true,
    val airDateLabel: String? = null,
    val lastWatched: Long,
    val imdbRating: Float? = null,
    val genres: List<String> = emptyList(),
    val releaseInfo: String? = null,
    val sortTimestamp: Long,
    val releaseTimestamp: Long? = null,
    val isReleaseAlert: Boolean = false,
    val isNewSeasonRelease: Boolean = false,
    val seedSeason: Int? = null,
    val seedEpisode: Int? = null,
    val contentLanguage: String? = null,
    val ratingVisible: Boolean = true
)

@Keep
data class CachedInProgressItem(
    val contentId: String,
    val contentType: String,
    val name: String,
    val poster: String?,
    val backdrop: String?,
    val logo: String?,
    val videoId: String,
    val season: Int?,
    val episode: Int?,
    val episodeTitle: String?,
    val position: Long,
    val duration: Long,
    val lastWatched: Long,
    val progressPercent: Float?,
    val episodeThumbnail: String? = null,
    val episodeDescription: String? = null,
    val episodeImdbRating: Float? = null,
    val genres: List<String> = emptyList(),
    val releaseInfo: String? = null,
    val contentLanguage: String? = null,
    val ratingVisible: Boolean = true
)

/** Validate each entry before Gson can bypass Kotlin's non-null constructor contract. */
internal object ContinueWatchingSnapshotCodec {
    private val gson = Gson()

    fun nextUp(content: String): List<CachedNextUpItem> = decode(
        content, CachedNextUpItem::class.java,
        requiredLongs = listOf("lastWatched", "sortTimestamp"),
        requiredInts = listOf("season", "episode"),
        defaultTrue = listOf("hasAired", "ratingVisible"),
    )

    fun inProgress(content: String): List<CachedInProgressItem> = decode(
        content, CachedInProgressItem::class.java,
        requiredLongs = listOf("position", "duration", "lastWatched"),
        defaultTrue = listOf("ratingVisible"),
    )

    private fun <T> decode(
        content: String,
        itemClass: Class<T>,
        requiredLongs: List<String>,
        requiredInts: List<String> = emptyList(),
        defaultTrue: List<String>,
    ): List<T> {
        val root = runCatching { JsonParser.parseString(content) }.getOrNull()
        if (root?.isJsonArray != true) return emptyList()
        return root.asJsonArray.mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val item = element.asJsonObject
            val validStrings = listOf("contentId", "contentType", "videoId", "name").all { key ->
                val value = item.get(key)
                value?.isJsonPrimitive == true && value.asJsonPrimitive.isString &&
                    (key == "name" || value.asString.isNotBlank())
            }
            if (!validStrings || requiredLongs.any { !item.hasNonNegativeInteger(it, Long.MAX_VALUE) } ||
                requiredInts.any { !item.hasNonNegativeInteger(it, Int.MAX_VALUE.toLong()) }) return@mapNotNull null

            // Additive metadata was absent in older snapshots. Restore defaults only
            // in the parsed tree; reading never rewrites or deletes the original file.
            if (!item.has("genres") || item.get("genres").isJsonNull) item.add("genres", JsonArray())
            val genres = item.get("genres")
            if (!genres.isJsonArray || genres.asJsonArray.any { !it.isJsonPrimitive || !it.asJsonPrimitive.isString }) {
                return@mapNotNull null
            }
            for (key in defaultTrue) {
                if (!item.has(key) || item.get(key).isJsonNull) item.addProperty(key, true)
                else if (!item.get(key).isJsonPrimitive || !item.get(key).asJsonPrimitive.isBoolean) return@mapNotNull null
            }
            // A malformed optional value must not discard valid neighboring entries.
            runCatching { gson.fromJson(item, itemClass) }.getOrNull()
        }
    }

    private fun JsonObject.hasNonNegativeInteger(key: String, maximum: Long): Boolean {
        val value = get(key)
        if (value?.isJsonPrimitive != true || !value.asJsonPrimitive.isNumber) return false
        val number = runCatching { value.asBigDecimal.longValueExact() }.getOrNull() ?: return false
        return number in 0..maximum
    }
}

@Singleton
class ContinueWatchingEnrichmentCache @Inject constructor(
    @ApplicationContext private val context: Context,
    private val profileManager: ProfileManager,
    private val factory: ProfileDataStoreFactory
) {
    companion object {
        private const val TAG = "CwEnrichCache"
        private const val THROTTLE_MS = 1_000L
    }

    private val gson = Gson()
    private val mutex = Mutex()
    private data class WriteStamp(val owner: ProfileStorageOwner, val hash: Int, val timeNanos: Long)
    private enum class Snapshot(val filePrefix: String) {
        NEXT_UP("nextup"), IN_PROGRESS("inprogress")
    }

    private val lastWrites = mutableMapOf<Pair<Int, Snapshot>, WriteStamp>()

    /** Capture this at the start of a user action that spans multiple calls or suspensions. */
    val activeProfileId: Int get() = profileManager.activeProfileId.value
    fun ownerFor(profileId: Int = activeProfileId): ProfileStorageOwner = factory.storageOwner(profileId)
    fun isActive(owner: ProfileStorageOwner): Boolean =
        owner.profileId == activeProfileId && factory.isCurrentStorageOwner(owner)

    private val _cacheCleared = kotlinx.coroutines.flow.MutableStateFlow(emptyMap<ProfileStorageOwner, Int>())
    val cacheCleared: kotlinx.coroutines.flow.StateFlow<Map<ProfileStorageOwner, Int>> = _cacheCleared

    /** Incremented on every successful snapshot write; channel sync observes this. */
    private val _snapshotVersion = kotlinx.coroutines.flow.MutableStateFlow(0)
    val snapshotVersion: kotlinx.coroutines.flow.StateFlow<Int> = _snapshotVersion

    private fun snapshotFile(profileId: Int, snapshot: Snapshot): File {
        val directory = File(context.filesDir, "cw_enrichment")
        directory.mkdirs()
        return File(directory, "${snapshot.filePrefix}_${profileId}.json")
    }

    suspend fun getNextUpSnapshot(owner: ProfileStorageOwner = ownerFor()): List<CachedNextUpItem> =
        read(owner, Snapshot.NEXT_UP, ContinueWatchingSnapshotCodec::nextUp)

    suspend fun getInProgressSnapshot(owner: ProfileStorageOwner = ownerFor()): List<CachedInProgressItem> =
        read(owner, Snapshot.IN_PROGRESS, ContinueWatchingSnapshotCodec::inProgress)

    private suspend fun <T> read(owner: ProfileStorageOwner, snapshot: Snapshot, decode: (String) -> List<T>): List<T> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                try {
                    if (!factory.isCurrentStorageOwner(owner)) return@withLock emptyList()
                    val file = snapshotFile(owner.profileId, snapshot)
                    if (!file.exists()) return@withLock emptyList()
                    val items = decode(file.readText())
                    if (factory.isCurrentStorageOwner(owner)) items else emptyList()
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to read ${snapshot.filePrefix} cache: ${e.message}")
                    emptyList()
                }
            }
        }

    suspend fun saveNextUpSnapshot(items: List<CachedNextUpItem>, force: Boolean = false, owner: ProfileStorageOwner = ownerFor()) =
        write(owner, Snapshot.NEXT_UP, items, force)

    suspend fun saveInProgressSnapshot(items: List<CachedInProgressItem>, force: Boolean = false, owner: ProfileStorageOwner = ownerFor()) =
        write(owner, Snapshot.IN_PROGRESS, items, force)

    private suspend fun write(owner: ProfileStorageOwner, snapshot: Snapshot, items: List<*>, force: Boolean): Unit =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                if (!factory.isCurrentStorageOwner(owner)) return@withLock
                val key = owner.profileId to snapshot
                val hash = items.hashCode()
                val previous = lastWrites[key]
                if (!force && previous?.owner == owner) {
                    if (hash == previous.hash) return@withLock
                    if (System.nanoTime() - previous.timeNanos < THROTTLE_MS * 1_000_000L) return@withLock
                }
                try {
                    if (atomicWrite(snapshotFile(owner.profileId, snapshot), gson.toJson(items), owner)) {
                        lastWrites[key] = WriteStamp(owner, hash, System.nanoTime())
                        _snapshotVersion.value++
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to write ${snapshot.filePrefix} cache: ${e.message}")
                }
            }
        }

    suspend fun clearAll(owner: ProfileStorageOwner = ownerFor()) = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                factory.withCurrentStorageOwner(owner) {
                    val profileId = owner.profileId
                    for (snapshot in Snapshot.values()) {
                        val file = snapshotFile(profileId, snapshot)
                        if (file.exists() && !file.delete()) throw java.io.IOException("Failed to delete ${file.name}")
                        lastWrites.remove(profileId to snapshot)
                    }
                    val versions = _cacheCleared.value
                    _cacheCleared.value = versions.filterKeys { it.profileId != profileId } +
                        (owner to ((versions[owner] ?: 0) + 1))
                    Log.d(TAG, "Cleared CW enrichment cache for profile $profileId")
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to clear CW enrichment cache: ${e.message}")
            }
            Unit
        }
    }

    private fun atomicWrite(target: File, content: String, owner: ProfileStorageOwner): Boolean {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        try {
            tmp.writeText(content)
            return factory.withCurrentStorageOwner(owner) {
                if (!tmp.renameTo(target)) tmp.copyTo(target, overwrite = true)
            }
        } finally {
            tmp.delete()
        }
    }

}
