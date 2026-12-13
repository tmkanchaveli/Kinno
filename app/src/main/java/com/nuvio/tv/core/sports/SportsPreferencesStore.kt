package com.nuvio.tv.core.sports

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

private val sportsJson = Json { ignoreUnknownKeys = true }
private val preferencesKey = stringPreferencesKey("sports_preferences")
internal const val MAX_SPORTS_PREFERENCES_BYTES = 256 * 1024

private fun String.isBoundedSportsPreferences(): Boolean =
    length <= MAX_SPORTS_PREFERENCES_BYTES && toByteArray(Charsets.UTF_8).size <= MAX_SPORTS_PREFERENCES_BYTES

internal fun decodeSportsPreferences(value: String?): SportsPreferences =
    value?.takeIf { it.isBoundedSportsPreferences() }?.let {
        runCatching { sportsJson.decodeFromString<SportsPreferences>(it).normalized() }.getOrNull()
    } ?: SportsPreferences()

/** A separate, profile-local feature; never part of the cloud settings/add-on payload. */
@Singleton
class SportsPreferencesStore internal constructor(
    private val storeForProfile: (Int) -> DataStore<Preferences>,
    private val profileIsDeleted: (Int) -> Boolean = { false },
) {
    @Inject constructor(factory: ProfileDataStoreFactory) : this(
        { profileId -> factory.get(profileId, "sports_preferences") }, factory::isProfileDeleted,
    )

    fun observe(profileId: Int): Flow<SportsPreferences> {
        require(profileId > 0)
        return storeForProfile(profileId).data.map { decodeSportsPreferences(it[preferencesKey]) }.distinctUntilChanged()
    }

    /** The caller captures and rechecks its active profile before saving; never resolve a new one here. */
    suspend fun save(profileId: Int, preferences: SportsPreferences) {
        require(profileId > 0)
        require(preferences.sports.isNotEmpty())
        require(preferences.followedEntities.distinctBy { it.key }.size <= MAX_SPORTS_FOLLOWED_ENTITIES)
        check(!profileIsDeleted(profileId))
        val saved = preferences.copy(completed = true).normalized()
        require(saved.completed)
        val value = sportsJson.encodeToString(saved)
        // Reject before entering the atomic edit; a large follow selection must never
        // replace working preferences with a value the reader would later discard.
        require(value.isBoundedSportsPreferences())
        storeForProfile(profileId).edit {
            check(!profileIsDeleted(profileId))
            it[preferencesKey] = value
        }
    }
}
