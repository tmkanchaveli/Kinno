package com.nuvio.tv.core.livetv

import android.content.Context
import com.nuvio.tv.core.profile.ProfileScopedCredentialStore
import com.nuvio.tv.core.profile.ProtectedProfilePreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class LiveTvSettings(
    val sources: List<LiveTvSource> = emptyList(),
    val epgSources: List<LiveTvEpgSource> = emptyList(),
    val favorites: Set<String> = emptySet(),
    val recent: List<String> = emptyList(),
    // Presentation order only. Connection traversal and guide precedence stay unchanged.
    val sourceOrder: List<String> = emptyList(),
    val epgOrder: List<String> = emptyList(),
) {
    override fun toString() = "LiveTvSettings(sources=${sources.size}, epgSources=${epgSources.size})"
}

fun LiveTvSettings.orderedSources(): List<LiveTvSource> = sources.inDisplayOrder(sourceOrder) { it.id }
fun LiveTvSettings.orderedEpgSources(): List<LiveTvEpgSource> = epgSources.inDisplayOrder(epgOrder) { it.id }

private fun <T> List<T>.inDisplayOrder(order: List<String>, id: (T) -> String): List<T> {
    if (order.isEmpty()) return this
    val ranks = order.distinct().mapIndexed { index, value -> value to index }.toMap()
    return sortedBy { ranks[id(it)] ?: Int.MAX_VALUE }
}

interface LiveTvStorage {
    val resetVersion: StateFlow<Long>
    fun read(profileId: Int): LiveTvSettings
    fun write(profileId: Int, settings: LiveTvSettings, expectedResetVersion: Long)
    fun readSnapshot(profileId: Int, signature: String, expectedResetVersion: Long, nowMillis: Long): LiveTvSnapshot? = null
    fun writeSnapshot(profileId: Int, snapshot: LiveTvSnapshot, expectedResetVersion: Long, isCurrent: () -> Boolean) = Unit
}

internal interface LiveTvSettingsPersistence {
    fun read(profileId: Int): String?
    fun write(profileId: Int, value: String?)
    fun clear()
}

/** Provider URLs may themselves contain credentials, so the whole profile is encrypted. */
@Singleton
class LiveTvStore internal constructor(
    private val preferences: LiveTvSettingsPersistence,
    private val snapshots: LiveTvSnapshotCache,
) :
    LiveTvStorage, ProfileScopedCredentialStore {
    @Inject constructor(@ApplicationContext context: Context) : this(
        object : LiveTvSettingsPersistence {
            private val protected = ProtectedProfilePreferences(context, "live_tv_protected", "nuvio_live_tv_v1")
            override fun read(profileId: Int) = protected.read(profileId)
            override fun write(profileId: Int, value: String?) = protected.write(profileId, value)
            override fun clear() = protected.clear()
        },
        AndroidLiveTvSnapshotCache(context),
    )
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private val mutableResetVersion = MutableStateFlow(0L)
    override val resetVersion = mutableResetVersion.asStateFlow()

    override fun read(profileId: Int): LiveTvSettings = synchronized(lock) {
        preferences.read(profileId)?.let { json.decodeFromString<LiveTvSettings>(it) } ?: LiveTvSettings()
    }

    override fun write(profileId: Int, settings: LiveTvSettings, expectedResetVersion: Long): Unit = synchronized(lock) {
        check(mutableResetVersion.value == expectedResetVersion)
        val changed = signature(read(profileId)) != signature(settings)
        preferences.write(profileId, json.encodeToString(settings))
        if (changed) runCatching { snapshots.removeProfile(profileId) }
    }

    // Disk decoding/encryption happen outside the settings lock, on the repository's IO scope.
    // Only the final atomic rename shares the deletion/configuration guard.
    override fun readSnapshot(profileId: Int, signature: String, expectedResetVersion: Long, nowMillis: Long): LiveTvSnapshot? {
        if (!snapshotCurrent(profileId, signature, expectedResetVersion)) return null
        val cached = runCatching { snapshots.read(profileId, signature, nowMillis) }.getOrNull() ?: return null
        return cached.takeIf { snapshotCurrent(profileId, signature, expectedResetVersion) }
    }

    override fun writeSnapshot(profileId: Int, snapshot: LiveTvSnapshot, expectedResetVersion: Long, isCurrent: () -> Boolean) {
        if (!isCurrent() || !snapshotCurrent(profileId, snapshot.configSignature, expectedResetVersion)) return
        val pending = runCatching { snapshots.prepareWrite(profileId, snapshot) }.getOrNull() ?: return
        try {
            synchronized(lock) {
                if (isCurrent() && snapshotCurrent(profileId, snapshot.configSignature, expectedResetVersion)) {
                    pending.commit()
                }
            }
        } catch (_: Exception) {
            // Cache failure is not a source/storage failure and never contains diagnostics.
        } finally {
            runCatching { pending.discard() }
        }
    }

    private fun snapshotCurrent(profileId: Int, expectedSignature: String, expectedVersion: Long) = synchronized(lock) {
        mutableResetVersion.value == expectedVersion &&
            runCatching { signature(read(profileId)) == expectedSignature }.getOrDefault(false)
    }

    private fun signature(settings: LiveTvSettings) = liveTvSnapshotSignature(settings.sources, settings.epgSources)

    override fun removeProfile(profileId: Int): Unit = synchronized(lock) {
        preferences.write(profileId, null)
        mutableResetVersion.value += 1
        runCatching { snapshots.removeProfile(profileId) }
    }
    override fun clearAllProfiles(): Unit = synchronized(lock) {
        preferences.clear()
        mutableResetVersion.value += 1
        runCatching { snapshots.clear() }
    }
}
