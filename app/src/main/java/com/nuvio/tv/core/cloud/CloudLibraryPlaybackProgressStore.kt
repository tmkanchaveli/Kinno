package com.nuvio.tv.core.cloud

import android.content.Context
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONObject

data class CloudLibraryFileProgress(
    val positionMs: Long,
    val durationMs: Long,
    val completed: Boolean,
    val updatedAtMs: Long
) {
    val resumePositionMs: Long
        get() = if (isInProgress) positionMs else 0L

    val isInProgress: Boolean
        get() = !completed && positionMs >= MIN_RESUME_POSITION_MS &&
            (durationMs <= 0L || positionMs.toFloat() / durationMs.toFloat() < COMPLETED_FRACTION)

    private companion object {
        const val MIN_RESUME_POSITION_MS = 1_000L
        const val COMPLETED_FRACTION = 0.90f
    }
}

data class CloudPlaybackOwner(val profileId: Int, val generation: String)

/** Local-only Cloud file progress. It deliberately does not feed Continue Watching or sync. */
@Singleton
class CloudLibraryPlaybackProgressStore @Inject constructor(
    @ApplicationContext context: Context
) {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun ownerFor(profileId: Int): CloudPlaybackOwner {
        require(profileId > 0)
        val key = "owner:$profileId"
        val generation = preferences.getString(key, null) ?: UUID.randomUUID().toString().also {
            preferences.edit().putString(key, it).apply()
        }
        return CloudPlaybackOwner(profileId, generation)
    }

    fun isCurrent(owner: CloudPlaybackOwner): Boolean =
        preferences.getString("owner:${owner.profileId}", null) == owner.generation

    @Synchronized
    fun load(context: CloudLibraryPlaybackContext, file: CloudLibraryFile): CloudLibraryFileProgress? {
        if (!isCurrent(context.owner)) return null
        // Unscoped legacy keys have no viewer attribution. Never assign a shared entry on first read.
        val raw = preferences.getString(progressKey(context, file), null) ?: return null
        return runCatching {
            JSONObject(raw).let { json ->
                CloudLibraryFileProgress(
                    positionMs = json.optLong("positionMs", 0L),
                    durationMs = json.optLong("durationMs", 0L),
                    completed = json.optBoolean("completed", false),
                    updatedAtMs = json.optLong("updatedAtMs", 0L)
                )
            }
        }.getOrNull()
    }

    @Synchronized
    fun save(
        context: CloudLibraryPlaybackContext,
        file: CloudLibraryFile,
        positionMs: Long,
        durationMs: Long,
        completed: Boolean
    ) {
        if (!isCurrent(context.owner)) return
        val value = JSONObject().apply {
            put("positionMs", positionMs.coerceAtLeast(0L))
            put("durationMs", durationMs.coerceAtLeast(0L))
            put("completed", completed)
            put("updatedAtMs", System.currentTimeMillis())
        }
        val key = progressKey(context, file)
        // Retire only the touched anonymous entry when a newly observed position replaces it.
        preferences.edit().putString(key, value.toString()).remove(key.substringAfter(':')).apply()
    }

    @Synchronized
    internal fun removeProfile(profileId: Int) {
        val prefix = "p$profileId:"
        val edit = preferences.edit().remove("owner:$profileId")
        preferences.all.keys.filter { it.startsWith(prefix) }.forEach(edit::remove)
        edit.apply()
    }

    @Synchronized
    internal fun clearAllProfiles() {
        check(preferences.edit().clear().commit()) { "Could not clear cloud playback progress" }
    }

    private fun progressKey(context: CloudLibraryPlaybackContext, file: CloudLibraryFile): String {
        val identity = "${context.item.stableKey}\u0000${file.stableKey}"
        return "p${context.owner.profileId}:" + Base64.encodeToString(
            identity.toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
    }

    private companion object {
        const val PREFERENCES_NAME = "cloud_library_playback_progress"
    }
}
