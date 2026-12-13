package com.nuvio.tv.core.sync

import android.os.SystemClock
import android.util.Log
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.ExperienceModeDataStore
import com.nuvio.tv.data.local.PluginDataStore
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.data.local.StreamBadgeSettingsDataStore
import com.nuvio.tv.data.remote.supabase.SupabaseProfileSetupCopyResult
import com.nuvio.tv.data.remote.supabase.SupabaseProfileSettingsBlob
import com.nuvio.tv.domain.model.DiscoverLocation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "ProfileSettingsSyncService"
private const val SETTINGS_PUSH_DEBOUNCE_MS = 1500L
private const val FOREGROUND_PULL_DELAY_MS = 2500L
private const val FOREGROUND_PULL_MIN_INTERVAL_MS = 60_000L
private const val SETTINGS_SYNC_PLATFORM = "tv"
private const val PLAYER_SETTINGS_FEATURE = "player_settings"
private const val THEME_SETTINGS_FEATURE = "theme_settings"
private const val RETIRED_SETTINGS_LAYOUT = "settings_ui_style"

private val catalogKeysExcludedFromProfileSettingsBlob = setOf(
    "home_catalog_order_keys",
    "disabled_home_catalog_keys",
    "custom_catalog_titles"
)

private val localOnlyLayoutProfileSettingsKeys = setOf(
    "last_non_off_discover_location"
)

private val localOnlyPlayerProfileSettingsKeys = setOf(
    "player_preference",
    "internal_player_engine",
    "auto_switch_internal_player_on_error",
    "use_libass",
    "libass_render_type",
    "decoder_priority",
    "downmix_enabled",
    "audio_output_channels",
    "maintain_original_audio_on_downmix",
    "downmix_lfe_level",
    "downmix_normalization_enabled",
    "tunneling_enabled",
    "force_optical_passthrough",
    "audio_amplification_db",
    "center_mix_level_db",
    "night_mode",
    "persist_audio_amplification",
    "remember_audio_delay_per_device",
    "experimental_dv5_to_dv81_enabled",
    "experimental_dv7_to_dv81_preserve_mapping_enabled",
    "dv7_handling_mode",
    "map_dv7_to_hevc",
    "dv7_libdovi_mode_override",
    "strip_hdr10plus_sei",
    "exo_chapters_enabled",
    "mpv_hardware_decode_mode",
    "frame_rate_matching",
    "frame_rate_matching_mode",
    "resolution_matching_enabled",
    "external_player_forward_subtitles",
    "external_player_send_skip_segments",
    "vod_cache_enabled",
    "vod_cache_size_mode",
    "vod_cache_size_mb",
    "use_parallel_connections",
    "buffer_engine_enabled",
    "parallel_network_enabled",
    "allow_large_target_buffer",
    "buffer_budget_managed",
    "parallel_connection_count",
    "parallel_chunk_size_mb",
    "parallel_chunk_size_kb",
    "enable_http2",
    "last_playback_diagnostics_json",
    "enable_buffer_logs",
    "resize_mode",
    "min_buffer_ms",
    "max_buffer_ms",
    "buffer_for_playback_ms",
    "buffer_for_playback_after_rebuffer_ms",
    "target_buffer_size_mb",
    "back_buffer_duration_ms",
    "retain_back_buffer_from_keyframe",
    "migration_load_control_defaults_aligned_done",
    "migration_load_control_defaults_retuned_done",
    "migration_load_control_min_buffer_retuned_done",
    "migration_vod_cache_split_done",
    "migration_back_buffer_duration_bumped_done",
    "migration_max_buffer_bumped_done",
    "migration_target_buffer_size_bumped_done",
    "migration_after_rebuffer_lowered_done",
    "migration_back_buffer_duration_reduced_done",
    "migration_target_buffer_size_reduced_done",
    "migration_allow_large_target_buffer_off_done",
    "migration_buffer_budget_managed_exo_done",
    "migration_vod_cache_back_buffer_zeroed_done",
    "nuvio_performance_mode_enabled"
)

// 4K trailers depend on the device's RAM, so a choice made on one device must not reach another.
private val localOnlyTrailerProfileSettingsKeys = setOf(
    "trailer_allow_4k"
)

private val credentialProfileSettingsKeys = mapOf(
    "debrid_settings" to setOf(
        "torbox_api_key",
        "premiumize_api_key",
        "real_debrid_api_key"
    ),
    "mdblist_settings" to setOf("mdblist_api_key"),
    "animeskip_settings" to setOf("animeskip_client_id")
)

internal fun shouldExcludePreferenceFromProfileSettingsSync(feature: String, keyName: String): Boolean {
    return when {
        feature == THEME_SETTINGS_FEATURE && keyName == RETIRED_SETTINGS_LAYOUT -> true
        feature == "layout_settings" && keyName in catalogKeysExcludedFromProfileSettingsBlob -> true
        feature == "layout_settings" && keyName in localOnlyLayoutProfileSettingsKeys -> true
        feature == "layout_settings" && keyName == "search_discover_enabled" -> true
        feature == PLAYER_SETTINGS_FEATURE && keyName in localOnlyPlayerProfileSettingsKeys -> true
        feature == "trailer_settings" && keyName in localOnlyTrailerProfileSettingsKeys -> true
        feature == PluginDataStore.FEATURE && keyName != PluginDataStore.GROUP_STREAMS_BY_REPOSITORY -> true
        keyName in credentialProfileSettingsKeys[feature].orEmpty() -> true
        else -> false
    }
}

@Singleton
class ProfileSettingsSyncService @Inject constructor(
    private val authManager: AuthManager,
    private val profileManager: ProfileManager,
    private val profileDataStoreFactory: ProfileDataStoreFactory,
    private val syncClientIdentity: SyncClientIdentity,
    private val providerCredentialSyncService: ProviderCredentialSyncService,
    private val mediaServerSyncService: MediaServerSyncService
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()

    private val access = ProfileSurfaceAccess(authManager, profileManager)
    private val json = Json { ignoreUnknownKeys = true }
    private val scheduledPushes = mutableMapOf<ProfileSurfaceOwner, Job>()
    private var foregroundPullJob: Job? = null
    private var lastForegroundPullAtMs: Long = 0L

    private val syncedFeatures = listOf(
        THEME_SETTINGS_FEATURE,
        "layout_settings",
        ExperienceModeDataStore.FEATURE,
        PLAYER_SETTINGS_FEATURE,
        StreamBadgeSettingsDataStore.FEATURE,
        PluginDataStore.FEATURE,
        "trailer_settings",
        "tmdb_settings",
        "mdblist_settings",
        "trakt_settings",
        "debrid_settings",
        "animeskip_settings",
        "track_preference"
    )

    init {
        observeLocalSettingsChangesAndSync()
    }

    private fun ownerFor(id: Int) = ProfileSurfaceOwner(profileManager.storageOwner(id), authManager.currentUserId)

    private suspend fun <T : Any> local(owner: ProfileSurfaceOwner, block: suspend (Int) -> T): T =
        checkNotNull(access.local(owner, block)) { "Profile storage owner changed" }

    private fun checkpoint(owner: ProfileSurfaceOwner) = ProfileSettingsCheckpoint(
        profileDataStoreFactory.get(owner.profileId, ProfileSettingsCheckpoint.FEATURE), requireNotNull(owner.accountId)
    )

    private fun corruptFeatures(id: Int) = syncedFeatures.mapNotNull { feature ->
        val file = if (id == 1) feature else "${feature}_p$id"
        if (file in profileDataStoreFactory.corruptedFileNames) feature to file else null
    }

    private suspend fun dirtyFeatures(owner: ProfileSurfaceOwner, hashes: Map<String, String>): Set<String> {
        val journal = checkpoint(owner)
        val dirty = journal.dirtyFeatures(hashes).toMutableSet()
        if (THEME_SETTINGS_FEATURE in dirty) {
            val theme = profileDataStoreFactory.get(owner.profileId, THEME_SETTINGS_FEATURE).data.first()
            if (stringPreferencesKey(RETIRED_SETTINGS_LAYOUT) in theme) {
                val normalized = ProfileSettingsCheckpoint.fingerprint(buildFeatureSignature(theme, THEME_SETTINGS_FEATURE))
                // Earlier releases included the layout in their receipt. Only translate a receipt
                // for these exact values; an offline edit to the font or palette stays dirty.
                val previous = ProfileSettingsCheckpoint.fingerprint(buildFeatureSignature(theme))
                if (normalized == hashes[THEME_SETTINGS_FEATURE] &&
                    journal.rebaseFeatureFingerprint(THEME_SETTINGS_FEATURE, previous, normalized)
                ) dirty.remove(THEME_SETTINGS_FEATURE)
            }
        }
        val corrupt = corruptFeatures(owner.profileId)
        for ((feature, file) in corrupt) {
            val recovered = hashes[feature] ?: continue
            journal.discardCorruptFeature(feature, recovered)
            profileDataStoreFactory.corruptedFileNames.remove(file)
        }
        return dirty - corrupt.map { it.first }.toSet()
    }

    private fun fingerprints(features: JsonObject): Map<String, String> = features.mapValues { (feature, value) ->
        ProfileSettingsCheckpoint.fingerprint(buildFeatureSignature(value.jsonObject, feature))
    }

    suspend fun pushCurrentProfileToRemote(): Result<Unit> = pushProfileSettingsToRemote(access.capture(), onlyDirty = false)

    private suspend fun pushProfileSettingsToRemote(owner: ProfileSurfaceOwner, onlyDirty: Boolean): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                syncMutex.withLock { pushProfileToRemote(owner, onlyDirty) }
                Result.success(Unit)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Profile settings upload failed (${error.javaClass.simpleName})")
                Result.failure(error)
            }
        }

    suspend fun pullCurrentProfileFromRemote(): Result<Boolean> {
        val owner = access.capture()
        return withContext(Dispatchers.IO) {
            try {
                val applied = syncMutex.withLock {
                    checkConfirmedSlot(owner.profileId)
                    val initial = local(owner) { id ->
                        val hashes = fingerprints(exportSettingsBlob(id).getValue("features").jsonObject)
                        hashes to dirtyFeatures(owner, hashes)
                    }
                    val inherited = pullInheritedPluginSettings(owner)
                    val features = pullProfileFromRemote(owner)?.get("features") as? JsonObject
                    lastForegroundPullAtMs = SystemClock.elapsedRealtime()
                    val remoteApplied = if (features == null) false else local(owner) {
                        // Recover clean feature groups from the server while preserving unsent user changes.
                        applySettingsBlob(owner, features, initial.first - initial.second)
                    }
                    if (initial.second.isNotEmpty()) pushProfileToRemote(owner, onlyDirty = true, mergeRemote = false)
                    remoteApplied || inherited
                }
                Result.success(applied)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Profile settings pull failed (${error.javaClass.simpleName})")
                Result.failure(error)
            }
        }
    }

    suspend fun copyProfileSetup(
        sourceProfileId: Int,
        targetProfileId: Int,
        copyProviderCredentials: Boolean = false
    ): Result<Unit> {
        val source = ownerFor(sourceProfileId)
        val target = ProfileSurfaceOwner(profileManager.storageOwner(targetProfileId), source.accountId)
        return withContext(Dispatchers.IO) {
            syncMutex.withLock {
                try {
                    require(sourceProfileId != targetProfileId)
                    require(profileManager.profiles.value.any { it.id == sourceProfileId })
                    require(profileManager.profiles.value.any { it.id == targetProfileId })

                    val expected = local(target) { id ->
                        val hashes = fingerprints(exportSettingsBlob(id).getValue("features").jsonObject)
                        if (target.accountId != null) dirtyFeatures(target, hashes)
                        hashes
                    }
                    val targetFeatures = if (source.accountId != null) {
                        checkConfirmedSlot(sourceProfileId)
                        checkConfirmedSlot(targetProfileId)
                        if (
                            copyProviderCredentials &&
                            profileManager.activeProfileId.value in setOf(sourceProfileId, targetProfileId)
                        ) {
                            providerCredentialSyncService.syncFromRemote().getOrThrow()
                        }
                        val dirtySource = local(source) { id ->
                            val hashes = fingerprints(exportSettingsBlob(id).getValue("features").jsonObject)
                            dirtyFeatures(source, hashes).isNotEmpty()
                        }
                        val sourceBlob = if (dirtySource) {
                            pushProfileToRemote(source)
                        } else {
                            pullProfileFromRemote(source) ?: pushProfileToRemote(source)
                        }
                        require(sourceBlob["features"] is JsonObject)

                        val params = buildJsonObject {
                            put("p_source_profile_id", sourceProfileId)
                            put("p_target_profile_id", targetProfileId)
                            put("p_copy_tv", true)
                            put("p_copy_mobile", false)
                            put("p_copy_desktop", false)
                            put("p_copy_provider_credentials", copyProviderCredentials)
                            put("p_replace_provider_credentials", false)
                            putSyncOriginClientId(syncClientIdentity)
                        }
                        local(source) { true }
                        val response = access.rpc(target, "sync_copy_profile_setup", params)
                        val copyResult = json.decodeFromString<List<SupabaseProfileSetupCopyResult>>(response).firstOrNull()
                            ?: error("Profile settings copy returned no result")
                        check(copyResult.sourceProfileId == sourceProfileId)
                        check(copyResult.targetProfileId == targetProfileId)
                        check(copyResult.tvStatus == "copied" || copyResult.tvStatus == "unchanged")
                        if (copyProviderCredentials) {
                            check(
                                copyResult.providerCredentialsStatus in setOf(
                                    "copied",
                                    "copied_partial",
                                    "kept_existing",
                                    "unchanged",
                                    "source_missing"
                                )
                            )
                        }
                        pullProfileFromRemote(target)
                            ?.get("features")
                            ?.jsonObject
                            ?: error("Copied TV settings are unavailable")
                    } else {
                        local(source) { exportSettingsBlob(it) }["features"]?.jsonObject
                            ?: error("Source TV settings are unavailable")
                    }

                    local(target) {
                        check(profileDataStoreFactory.isCurrentStorageOwner(source.storage)) { "Source profile changed" }
                        applySettingsBlob(target, targetFeatures, expected)
                        if (copyProviderCredentials && source.accountId == null) {
                            copyProviderCredentialsLocally(sourceProfileId, targetProfileId)
                        }
                    }
                    if (copyProviderCredentials && source.accountId != null && profileManager.activeProfileId.value == targetProfileId) {
                        providerCredentialSyncService.syncFromRemote(targetProfileId).getOrThrow()
                    }
                    Log.d(TAG, "Copied profile setup from $sourceProfileId to $targetProfileId")
                    Result.success(Unit)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to copy profile setup from $sourceProfileId to $targetProfileId", e)
                    Result.failure(e)
                }
            }
        }
    }

    fun requestForegroundPull(force: Boolean = false) {
        providerCredentialSyncService.requestForegroundPull(force)
        mediaServerSyncService.requestForegroundPull(force)
        if (!authManager.isAuthenticated) return

        val now = SystemClock.elapsedRealtime()
        if (!force && foregroundPullJob?.isActive == true) return
        if (!force && now - lastForegroundPullAtMs < FOREGROUND_PULL_MIN_INTERVAL_MS) return

        foregroundPullJob = scope.launch {
            if (!force) {
                delay(FOREGROUND_PULL_DELAY_MS)
            }
            if (!authManager.isAuthenticated) return@launch

            lastForegroundPullAtMs = SystemClock.elapsedRealtime()
            pullCurrentProfileFromRemote()
        }
    }

    private suspend fun pushProfileToRemote(
        owner: ProfileSurfaceOwner,
        onlyDirty: Boolean = false,
        mergeRemote: Boolean = true
    ): JsonObject {
        checkConfirmedSlot(owner.profileId)
        if (mergeRemote) {
            val (hashes, dirty) = local(owner) { id ->
                val hashes = fingerprints(exportSettingsBlob(id).getValue("features").jsonObject)
                hashes to dirtyFeatures(owner, hashes)
            }
            if (dirty.isNotEmpty()) {
                val remote = pullProfileFromRemote(owner)?.get("features") as? JsonObject
                if (remote != null) local(owner) { applySettingsBlob(owner, remote, hashes - dirty) }
            }
        }
        val (blob, upload) = local(owner) { id ->
            val settings = exportSettingsBlob(id)
            val journal = checkpoint(owner)
            val hashes = fingerprints(settings.getValue("features").jsonObject)
            val dirty = dirtyFeatures(owner, hashes)
            val send = dirty.isNotEmpty() || !onlyDirty
            if (send) journal.beginUpload(dirty.ifEmpty { hashes.keys })
            settings to send
        }
        if (!upload) return blob
        access.rpc(owner, "sync_push_profile_settings_blob", buildJsonObject {
            put("p_profile_id", owner.profileId)
            put("p_settings_json", blob)
            put("p_platform", SETTINGS_SYNC_PLATFORM)
            putSyncOriginClientId(syncClientIdentity)
        })
        // A later edit differs from the sent fingerprints and remains dirty after this acknowledgement.
        local(owner) { checkpoint(owner).acknowledge(fingerprints(blob.getValue("features").jsonObject)) }
        return blob
    }

    private suspend fun pullProfileFromRemote(owner: ProfileSurfaceOwner): JsonObject? {
        checkConfirmedSlot(owner.profileId)
        val response = access.rpc(owner, "sync_pull_profile_settings_blob", buildJsonObject {
            put("p_profile_id", owner.profileId)
            put("p_platform", SETTINGS_SYNC_PLATFORM)
        })
        return json.decodeFromString<List<SupabaseProfileSettingsBlob>>(response)
            .firstOrNull { it.profileId == owner.profileId }?.settingsJson
    }

    private suspend fun checkConfirmedSlot(profileId: Int) {
        check(!profileManager.isUnconfirmedRemoteSlot(profileId)) { "Cloud setup is waiting for profile confirmation" }
    }

    private suspend fun pullInheritedPluginSettings(owner: ProfileSurfaceOwner): Boolean {
        val profile = profileManager.profiles.value.firstOrNull { it.id == owner.profileId }
        if (owner.profileId == 1 || profile?.usesPrimaryPlugins != true) return false
        val primary = ProfileSurfaceOwner(profileManager.storageOwner(1), owner.accountId)
        val feature = PluginDataStore.FEATURE
        val expected = local(primary) {
            val settings = exportSettingsBlob(1).getValue("features").jsonObject
            val hashes = fingerprints(settings)
            hashes to (feature in dirtyFeatures(primary, hashes))
        }
        if (expected.second) return false
        val features = pullProfileFromRemote(primary)?.get("features") as? JsonObject ?: return false
        val plugin = features[feature] as? JsonObject ?: return false
        local(owner) { true }
        return local(primary) { applySettingsBlob(primary, buildJsonObject { put(feature, plugin) }, expected.first) }
    }

    private suspend fun copyProviderCredentialsLocally(sourceProfileId: Int, targetProfileId: Int) {
        credentialProfileSettingsKeys.forEach { (feature, keyNames) ->
            val sourcePreferences = profileDataStoreFactory.get(sourceProfileId, feature).data.first()
            profileDataStoreFactory.get(targetProfileId, feature).edit { targetPreferences ->
                keyNames.forEach { keyName ->
                    val key = stringPreferencesKey(keyName)
                    val sourceValue = sourcePreferences[key]?.trim().orEmpty()
                    val targetValue = targetPreferences[key]?.trim().orEmpty()
                    if (sourceValue.isNotEmpty() && targetValue.isEmpty()) {
                        targetPreferences[key] = sourceValue
                    }
                }
            }
        }
    }

    private suspend fun exportSettingsBlob(profileId: Int): JsonObject {
        val features = buildJsonObject {
            syncedFeatures.forEach { feature ->
                val prefs = profileDataStoreFactory.get(profileId, feature).data.first()
                val serialized = buildJsonObject {
                    prefs.asMap().forEach { (key, rawValue) ->
                        if (shouldExcludePreferenceFromProfileSettingsSync(feature, key.name)) return@forEach
                        val encoded = encodePreferenceValue(rawValue) ?: return@forEach
                        put(key.name, encoded)
                    }
                }
                put(feature, serialized)
            }
        }

        return buildJsonObject {
            put("version", 1)
            put("features", features)
        }
    }

    private suspend fun applySettingsBlob(
        owner: ProfileSurfaceOwner,
        features: JsonObject,
        expected: Map<String, String>
    ): Boolean {
        val journal = owner.accountId?.let { checkpoint(owner) }
        var changed = false
        for (feature in syncedFeatures) {
            val incoming = features[feature] as? JsonObject ?: continue
            val expectedHash = expected[feature] ?: continue
            val store = profileDataStoreFactory.get(owner.profileId, feature)
            val previous = store.data.first()
            val target = previous.toMutablePreferences()
            applyFeature(feature, incoming, target)
            val targetHash = ProfileSettingsCheckpoint.fingerprint(buildFeatureSignature(target, feature))
            if (targetHash == expectedHash) continue
            journal?.beginImport(feature, targetHash)
            var applied = false
            store.edit { current ->
                check(authManager.currentUserId == owner.accountId) { "Profile account changed" }
                val currentHash = ProfileSettingsCheckpoint.fingerprint(buildFeatureSignature(current, feature))
                if (currentHash == expectedHash) {
                    // Reapply to the latest preferences to preserve concurrent device-only changes.
                    applyFeature(feature, incoming, current)
                    applied = true
                }
            }
            if (applied) {
                journal?.finishImport(feature, targetHash)
                changed = true
            } else {
                journal?.cancelImport(feature)
            }
        }
        return changed
    }

    private fun applyFeature(feature: String, featureJson: JsonObject, mutablePrefs: MutablePreferences) {
        if (feature == PluginDataStore.FEATURE) {
            val key = PluginDataStore.GROUP_STREAMS_BY_REPOSITORY
            val encoded = featureJson[key] as? JsonObject ?: return
            if ((encoded["type"] as? JsonPrimitive)?.contentOrNull != "boolean") return
            val enabled = (encoded["value"] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull() ?: return
            mutablePrefs[booleanPreferencesKey(key)] = enabled
            return
        }
        val preservedEntries = captureLocalOnlyPreferenceEntries(feature, mutablePrefs)
        val priorDiscoverLocation = if (feature == "layout_settings") {
            mutablePrefs[stringPreferencesKey("discover_location")]
        } else null
        val priorLastNonOff = if (feature == "layout_settings") {
            mutablePrefs[stringPreferencesKey("last_non_off_discover_location")]?.let {
                runCatching { DiscoverLocation.valueOf(it) }.getOrNull()
            }?.takeIf { it != DiscoverLocation.OFF }
        } else null

        mutablePrefs.clear()
        val hasWellFormedNewDiscoverKey = feature == "layout_settings" &&
            extractDiscoverLocationString(featureJson) != null
        featureJson.forEach { (keyName, encodedValue) ->
            if (shouldExcludePreferenceFromProfileSettingsSync(feature, keyName)) {
                if (feature != "layout_settings" || keyName != "search_discover_enabled") return@forEach
                if (!hasWellFormedNewDiscoverKey) {
                    val legacy = (encodedValue as? JsonObject)
                        ?.get("value")?.jsonPrimitive?.contentOrNull
                        ?.toBooleanStrictOrNull()
                    if (legacy != null) {
                        val translated = DiscoverLocation.fromLegacySearchDiscoverEnabled(legacy)
                        val priorLocation = priorDiscoverLocation?.let {
                            runCatching { DiscoverLocation.valueOf(it) }.getOrNull()
                        }
                        val priorIsValidNonOff = priorLocation != null && priorLocation != DiscoverLocation.OFF
                        when {
                            translated == DiscoverLocation.OFF ->
                                mutablePrefs[stringPreferencesKey("discover_location")] = translated.name
                            priorIsValidNonOff -> {}
                            priorLastNonOff != null ->
                                mutablePrefs[stringPreferencesKey("discover_location")] = priorLastNonOff.name
                            else ->
                                mutablePrefs[stringPreferencesKey("discover_location")] = translated.name
                        }
                    }
                }
                return@forEach
            }
            if (feature == "layout_settings" && keyName == "discover_location" && !hasWellFormedNewDiscoverKey) return@forEach
            applyEncodedPreference(mutablePrefs, keyName, encodedValue)
        }

        restorePreferenceEntries(mutablePrefs, preservedEntries)
        if (feature == "layout_settings" && priorDiscoverLocation != null) {
            val discoverKey = stringPreferencesKey("discover_location")
            if (mutablePrefs[discoverKey] == null) {
                mutablePrefs[discoverKey] = priorDiscoverLocation
            }
        }
        if (feature == "layout_settings") {
            val finalDiscover = mutablePrefs[stringPreferencesKey("discover_location")]?.let {
                runCatching { DiscoverLocation.valueOf(it) }.getOrNull()
            }
            if (finalDiscover != null && finalDiscover != DiscoverLocation.OFF) {
                mutablePrefs[stringPreferencesKey("last_non_off_discover_location")] =
                    finalDiscover.name
            }
        }
    }

    private fun observeLocalSettingsChangesAndSync() {
        scope.launch {
            combine(profileManager.activeProfileId, profileManager.profiles, authManager.authState) { id, _, _ ->
                ownerFor(id)
            }.distinctUntilChanged().flatMapLatest { owner ->
                if (owner.accountId == null || !authManager.isAuthenticated) return@flatMapLatest emptyFlow()
                val features = syncedFeatures.map { feature ->
                    profileDataStoreFactory.get(owner.profileId, feature).data.map { prefs ->
                        feature to ProfileSettingsCheckpoint.fingerprint(buildFeatureSignature(prefs, feature))
                    }.distinctUntilChanged()
                }
                combine(features) { hashes -> owner to hashes.toMap() }
            }.collect { (owner, hashes) ->
                if (corruptFeatures(owner.profileId).isNotEmpty()) {
                    pullCurrentProfileFromRemote()
                } else if (access.local(owner) { dirtyFeatures(owner, hashes).isNotEmpty() } == true) {
                    // Debounce per owner so an edit just before a profile switch is still uploaded for its author.
                    synchronized(scheduledPushes) {
                        scheduledPushes.remove(owner)?.cancel()
                        val job = scope.launch {
                            delay(SETTINGS_PUSH_DEBOUNCE_MS)
                            pushProfileSettingsToRemote(owner, onlyDirty = true)
                        }
                        scheduledPushes[owner] = job
                        job.invokeOnCompletion {
                            synchronized(scheduledPushes) { scheduledPushes.remove(owner, job) }
                        }
                    }
                }
            }
        }
    }

    private fun extractDiscoverLocationString(featureJson: JsonObject): String? {
        val encoded = featureJson["discover_location"] as? JsonObject ?: return null
        val type = encoded["type"]?.jsonPrimitive?.contentOrNull
        if (type != "string") return null
        return encoded["value"]?.jsonPrimitive?.contentOrNull
    }

    private fun buildFeatureSignature(prefs: Preferences, feature: String = ""): String {
        return prefs.asMap()
            .entries
            .mapNotNull { (key, rawValue) ->
                if (shouldExcludePreferenceFromProfileSettingsSync(feature, key.name)) return@mapNotNull null
                encodePreferenceValue(rawValue)?.let { encoded ->
                    key.name to encoded.toString()
                }
            }
            .sortedBy { it.first }
            .joinToString(separator = "|") { (key, value) -> "$key=$value" }
    }

    private fun buildFeatureSignature(featureJson: JsonObject, feature: String = ""): String {
        return featureJson.entries
            .filterNot { (key, _) -> shouldExcludePreferenceFromProfileSettingsSync(feature, key) }
            .sortedBy { it.key }
            .joinToString(separator = "|") { (key, value) -> "$key=$value" }
    }

    private fun captureLocalOnlyPreferenceEntries(
        feature: String,
        mutablePrefs: MutablePreferences
    ): Map<Preferences.Key<*>, Any> {
        val keyNames = when (feature) {
            "layout_settings" -> catalogKeysExcludedFromProfileSettingsBlob + localOnlyLayoutProfileSettingsKeys
            PLAYER_SETTINGS_FEATURE -> localOnlyPlayerProfileSettingsKeys
            "trailer_settings" -> localOnlyTrailerProfileSettingsKeys
            else -> credentialProfileSettingsKeys[feature].orEmpty()
        }
        if (keyNames.isEmpty()) return emptyMap()
        val entries = mutableMapOf<Preferences.Key<*>, Any>()
        keyNames.forEach { keyName ->
            val stringKey = stringPreferencesKey(keyName)
            runCatching { mutablePrefs[stringKey] }.getOrNull()?.let { entries[stringKey] = it }
            val booleanKey = booleanPreferencesKey(keyName)
            runCatching { mutablePrefs[booleanKey] }.getOrNull()?.let { entries[booleanKey] = it }
            val intKey = intPreferencesKey(keyName)
            runCatching { mutablePrefs[intKey] }.getOrNull()?.let { entries[intKey] = it }
            val longKey = longPreferencesKey(keyName)
            runCatching { mutablePrefs[longKey] }.getOrNull()?.let { entries[longKey] = it }
            val floatKey = floatPreferencesKey(keyName)
            runCatching { mutablePrefs[floatKey] }.getOrNull()?.let { entries[floatKey] = it }
            val doubleKey = doublePreferencesKey(keyName)
            runCatching { mutablePrefs[doubleKey] }.getOrNull()?.let { entries[doubleKey] = it }
            val stringSetKey = stringSetPreferencesKey(keyName)
            runCatching { mutablePrefs[stringSetKey] }.getOrNull()?.let { entries[stringSetKey] = it }
        }
        return entries
    }

    @Suppress("UNCHECKED_CAST")
    private fun restorePreferenceEntries(
        mutablePrefs: MutablePreferences,
        entries: Map<Preferences.Key<*>, Any>
    ) {
        val gson = com.google.gson.Gson()
        entries.forEach { (key, value) ->
            when (value) {
                is String -> mutablePrefs[key as Preferences.Key<String>] = value
                is Boolean -> mutablePrefs[key as Preferences.Key<Boolean>] = value
                is Int -> mutablePrefs[key as Preferences.Key<Int>] = value
                is Long -> mutablePrefs[key as Preferences.Key<Long>] = value
                is Float -> mutablePrefs[key as Preferences.Key<Float>] = value
                is Double -> mutablePrefs[key as Preferences.Key<Double>] = value
                is Set<*> -> {
                    if (value.all { it is String }) {
                        // Catalog keys should be stored as JSON strings, not Sets.
                        // Convert to prevent ClassCastException on read.
                        if (key.name in catalogKeysExcludedFromProfileSettingsBlob) {
                            val jsonValue = gson.toJson((value as Set<String>).toList())
                            mutablePrefs[stringPreferencesKey(key.name)] = jsonValue
                        } else {
                            mutablePrefs[key as Preferences.Key<Set<String>>] = value as Set<String>
                        }
                    }
                }
            }
        }
    }

    private fun encodePreferenceValue(rawValue: Any?): JsonObject? {
        return when (rawValue) {
            is String -> buildJsonObject {
                put("type", "string")
                put("value", rawValue)
            }
            is Boolean -> buildJsonObject {
                put("type", "boolean")
                put("value", rawValue)
            }
            is Int -> buildJsonObject {
                put("type", "int")
                put("value", rawValue)
            }
            is Long -> buildJsonObject {
                put("type", "long")
                put("value", rawValue)
            }
            is Float -> buildJsonObject {
                put("type", "float")
                put("value", rawValue)
            }
            is Double -> buildJsonObject {
                put("type", "double")
                put("value", rawValue)
            }
            is Set<*> -> {
                val allStrings = rawValue.all { it is String }
                if (!allStrings) return null
                buildJsonObject {
                    put("type", "string_set")
                    val values = rawValue.map { it as String }.sorted()
                    put("value", JsonArray(values.map { JsonPrimitive(it) }))
                }
            }
            else -> null
        }
    }

    private fun applyEncodedPreference(
        mutablePrefs: androidx.datastore.preferences.core.MutablePreferences,
        keyName: String,
        encodedValue: JsonElement
    ) {
        val obj = encodedValue as? JsonObject ?: return
        val type = obj["type"]?.jsonPrimitive?.contentOrNull ?: return
        val value = obj["value"] ?: JsonNull

        when (type) {
            "string" -> {
                val parsed = value.jsonPrimitive.contentOrNull ?: return
                mutablePrefs[stringPreferencesKey(keyName)] = parsed
            }
            "boolean" -> {
                val parsed = value.jsonPrimitive.contentOrNull?.toBooleanStrictOrNull() ?: return
                mutablePrefs[booleanPreferencesKey(keyName)] = parsed
            }
            "int" -> {
                val parsed = value.jsonPrimitive.intOrNull ?: return
                mutablePrefs[intPreferencesKey(keyName)] = parsed
            }
            "long" -> {
                val parsed = value.jsonPrimitive.longOrNull ?: return
                mutablePrefs[longPreferencesKey(keyName)] = parsed
            }
            "float" -> {
                val parsed = value.jsonPrimitive.floatOrNull ?: return
                mutablePrefs[floatPreferencesKey(keyName)] = parsed
            }
            "double" -> {
                val parsed = value.jsonPrimitive.doubleOrNull ?: return
                mutablePrefs[doublePreferencesKey(keyName)] = parsed
            }
            "string_set" -> {
                val parsed = value.jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull }.toSet()
                mutablePrefs[stringSetPreferencesKey(keyName)] = parsed
            }
        }
    }
}
