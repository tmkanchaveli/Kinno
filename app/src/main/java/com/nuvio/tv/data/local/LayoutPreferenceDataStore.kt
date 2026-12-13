package com.nuvio.tv.data.local

import android.util.Log
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.LocalHomeCatalogSettingsState
import com.nuvio.tv.core.sync.SyncHomeCatalogPayload
import com.nuvio.tv.core.sync.homeCatalogKey
import com.nuvio.tv.core.sync.homeCollectionKey
import com.nuvio.tv.core.sync.withLocalServerKeys
import com.nuvio.tv.data.mediaserver.ServerCatalog
import com.nuvio.tv.domain.model.ContinueWatchingCardStyle
import com.nuvio.tv.domain.model.ContinueWatchingSortMode
import com.nuvio.tv.domain.model.DiscoverLocation
import com.nuvio.tv.domain.model.EpisodeOptionsOverlayStyle
import com.nuvio.tv.domain.model.FocusedPosterTrailerPlaybackTarget
import com.nuvio.tv.domain.model.DetailImdbRatingsVisibility
import com.nuvio.tv.domain.model.HomeLayout
import com.nuvio.tv.domain.model.HomeImdbRatingsVisibility
import com.nuvio.tv.domain.model.HomeCustomizationPreferences
import com.nuvio.tv.domain.model.ProfileHomeCustomization
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import javax.inject.Singleton

internal const val HOME_CUSTOMIZATION_KEY_NAME = "kinno_home_customization_v1"

data class NavigationTabs(val liveTv: Boolean = true, val sports: Boolean = true)
data class ProfileNavigationTabs(val owner: ProfileStorageOwner, val tabs: NavigationTabs)

internal data class HomeLayoutPreferences(
    val profileId: Int,
    val layout: HomeLayout,
    val heroCatalogKeys: List<String>,
    val heroSectionEnabled: Boolean,
    val posterLabelsEnabled: Boolean,
    val catalogAddonNameEnabled: Boolean,
    val catalogTypeSuffixEnabled: Boolean,
    val classicFocusGradientEnabled: Boolean,
    val hideUnreleasedContent: Boolean,
    val showFullReleaseDate: Boolean,
    val modernLandscapePostersEnabled: Boolean,
    val alwaysShowLandscapeClearlogo: Boolean,
    val heroDescriptionAutoScrollEnabled: Boolean,
    val modernHeroFullScreenBackdropEnabled: Boolean?,
    val homeImdbRatingsVisibility: HomeImdbRatingsVisibility,
    val detailImdbRatingsVisibility: DetailImdbRatingsVisibility,
    val focusedBackdropExpandEnabled: Boolean,
    val focusedBackdropExpandDelaySeconds: Int,
    val focusedBackdropTrailerEnabled: Boolean,
    val focusedBackdropTrailerMuted: Boolean,
    val focusedBackdropTrailerPlaybackTarget: FocusedPosterTrailerPlaybackTarget,
    val posterCardWidthDp: Int,
    val posterCardHeightDp: Int,
    val posterCardCornerRadiusDp: Int,
)

internal fun decodeHomeCustomization(value: String?, gson: Gson = Gson()): HomeCustomizationPreferences =
    value?.takeIf { it.length <= 65_536 }?.let {
        runCatching { gson.fromJson(it, HomeCustomizationPreferences::class.java)?.normalized() }.getOrNull()
    } ?: HomeCustomizationPreferences()

@Singleton
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LayoutPreferenceDataStore @Inject constructor(
    private val factory: ProfileDataStoreFactory,
    private val profileManager: ProfileManager
) {
    companion object {
        private const val TAG = "LayoutPreferenceDS"
        private const val FEATURE = "layout_settings"
        private const val DEFAULT_POSTER_CARD_WIDTH_DP = 126
        private const val DEFAULT_POSTER_CARD_HEIGHT_DP = 189
        private const val DEFAULT_POSTER_CARD_CORNER_RADIUS_DP = 12
        private const val DEFAULT_FOCUSED_POSTER_BACKDROP_EXPAND_DELAY_SECONDS = 3
        private const val MIN_FOCUSED_POSTER_BACKDROP_EXPAND_DELAY_SECONDS = 0
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun store(profileId: Int = profileManager.activeProfileId.value) =
        factory.get(profileId, FEATURE)

    private val gson = Gson()

    private val layoutKey = stringPreferencesKey("selected_layout")
    private val hasChosenKey = booleanPreferencesKey("has_chosen_layout")
    private val heroCatalogKey = stringPreferencesKey("hero_catalog_key")
    private val heroCatalogKeysKey = stringPreferencesKey("hero_catalog_keys")
    private val homeCatalogOrderKeysKey = stringPreferencesKey("home_catalog_order_keys")
    private val disabledHomeCatalogKeysKey = stringPreferencesKey("disabled_home_catalog_keys")
    private val customCatalogTitlesKey = stringPreferencesKey("custom_catalog_titles")
    private val homeCustomizationKey = stringPreferencesKey(HOME_CUSTOMIZATION_KEY_NAME)
    private val liveTvTabKey = booleanPreferencesKey("kinno_live_tv_enabled")
    private val sportsTabKey = booleanPreferencesKey("kinno_sports_enabled")
    private val sidebarCollapsedKey = booleanPreferencesKey("sidebar_collapsed_by_default")

    fun navigationTabsFor(owner: ProfileStorageOwner): Flow<ProfileNavigationTabs> =
        store(owner.profileId).data.map { prefs ->
            ProfileNavigationTabs(owner, NavigationTabs(prefs[liveTvTabKey] ?: true, prefs[sportsTabKey] ?: true))
        }.filter { factory.isCurrentStorageOwner(owner) }.distinctUntilChanged()

    val navigationTabs: Flow<ProfileNavigationTabs> = profileManager.activeProfileId.flatMapLatest { profileId ->
        navigationTabsFor(factory.storageOwner(profileId))
    }

    suspend fun setLiveTvTab(owner: ProfileStorageOwner, enabled: Boolean) = setNavigationTab(owner, liveTvTabKey, enabled)
    suspend fun setSportsTab(owner: ProfileStorageOwner, enabled: Boolean) = setNavigationTab(owner, sportsTabKey, enabled)

    private suspend fun setNavigationTab(owner: ProfileStorageOwner, key: Preferences.Key<Boolean>, enabled: Boolean) {
        profileManager.withActiveStorageOwner(owner) {
            store(owner.profileId).edit { prefs -> prefs[key] = enabled }
        }
    }
    private val modernSidebarEnabledKey = booleanPreferencesKey("modern_sidebar_enabled")
    private val legacyModernSidebarEnabledKey = booleanPreferencesKey("glass_sidepanel_enabled")
    private val modernSidebarBlurEnabledKey = booleanPreferencesKey("modern_sidebar_blur_enabled")
    private val modernLandscapePostersEnabledKey = booleanPreferencesKey("modern_landscape_posters_enabled")
    private val heroSectionEnabledKey = booleanPreferencesKey("hero_section_enabled")
    private val posterLabelsEnabledKey = booleanPreferencesKey("poster_labels_enabled")
    private val catalogAddonNameEnabledKey = booleanPreferencesKey("catalog_addon_name_enabled")
    private val catalogTypeSuffixEnabledKey = booleanPreferencesKey("catalog_type_suffix_enabled")
    private val classicFocusGradientEnabledKey = booleanPreferencesKey("classic_focus_gradient_enabled")
    private val focusedPosterBackdropExpandEnabledKey = booleanPreferencesKey("focused_poster_backdrop_expand_enabled")
    private val focusedPosterBackdropExpandDelaySecondsKey = intPreferencesKey("focused_poster_backdrop_expand_delay_seconds")
    private val focusedPosterBackdropTrailerEnabledKey = booleanPreferencesKey("focused_poster_backdrop_trailer_enabled")
    private val focusedPosterBackdropTrailerMutedKey = booleanPreferencesKey("focused_poster_backdrop_trailer_muted")
    private val focusedPosterBackdropTrailerPlaybackTargetKey =
        stringPreferencesKey("focused_poster_backdrop_trailer_playback_target")
    private val posterCardWidthDpKey = intPreferencesKey("poster_card_width_dp")
    private val posterCardHeightDpKey = intPreferencesKey("poster_card_height_dp")
    private val posterCardCornerRadiusDpKey = intPreferencesKey("poster_card_corner_radius_dp")
    private val cardDepthEnabledKey = booleanPreferencesKey("card_depth_enabled")
    private val blurUnwatchedEpisodesKey = booleanPreferencesKey("blur_unwatched_episodes")
    private val randomEpisodeEnabledKey = booleanPreferencesKey("random_episode_enabled")
    private val startupSplashEnabledKey = booleanPreferencesKey("startup_splash_enabled")
    private val alwaysShowLandscapeClearlogoKey = booleanPreferencesKey("always_show_landscape_clearlogo")
    private val heroDescriptionAutoScrollEnabledKey = booleanPreferencesKey("hero_description_auto_scroll_enabled")
    private val episodeOptionsOverlayStyleKey = stringPreferencesKey("episode_options_overlay_style")
    private val homeImdbRatingsVisibilityKey = stringPreferencesKey("home_imdb_ratings_visibility")
    private val detailImdbRatingsVisibilityKey = stringPreferencesKey("detail_imdb_ratings_visibility")
    private val useEpisodeThumbnailsInCwKey = booleanPreferencesKey("use_episode_thumbnails_in_cw")
    private val continueWatchingEnabledKey = booleanPreferencesKey("continue_watching_enabled")
    private val continueWatchingCardStyleKey = stringPreferencesKey("continue_watching_card_style")
    private val showUnairedNextUpKey = booleanPreferencesKey("show_unaired_next_up")
    private val nextUpFromFurthestEpisodeKey = booleanPreferencesKey("next_up_from_furthest_episode")
    private val blurContinueWatchingNextUpKey = booleanPreferencesKey("blur_continue_watching_next_up")
    private val continueWatchingSortModeKey = stringPreferencesKey("continue_watching_sort_mode")
    private val detailPageTrailerButtonEnabledKey = booleanPreferencesKey("detail_page_trailer_button_enabled")
    private val preferExternalMetaAddonDetailKey = booleanPreferencesKey("prefer_external_meta_addon_detail")
    private val modernHeroFullScreenBackdropKey = booleanPreferencesKey("modern_hero_full_screen_backdrop")
    private val hideUnreleasedContentKey = booleanPreferencesKey("hide_unreleased_content")
    private val showFullReleaseDateKey = booleanPreferencesKey("show_full_release_date")
    private val memoryOnlyVerticalScrollKey = booleanPreferencesKey("memory_only_vertical_scroll")
    private val smoothBringIntoViewEnabledKey = booleanPreferencesKey("smooth_bring_into_view_enabled")
    private val fastHorizontalNavigationEnabledKey = booleanPreferencesKey("fast_horizontal_navigation_enabled")
    private val followAddonsOrderKey = booleanPreferencesKey("follow_addons_order")
    private val composeHighlighterEnabledKey = booleanPreferencesKey("compose_highlighter_enabled")

    private val customPosterUrlPatternKey = stringPreferencesKey("custom_poster_url_pattern")
    private val customPosterEnabledScreensKey = stringPreferencesKey("custom_poster_enabled_screens")

    private fun <T> profileFlow(extract: (prefs: androidx.datastore.preferences.core.Preferences) -> T): Flow<T> =
        profileManager.activeProfileId.flatMapLatest { pid ->
            factory.get(pid, FEATURE).data.map { prefs -> extract(prefs) }
        }

    // Home needs a coherent snapshot before it can place the first shelf.
    internal val homeLayoutPreferences: Flow<HomeLayoutPreferences> = profileManager.activeProfileId.flatMapLatest { id ->
        store(id).data.map { prefs ->
            HomeLayoutPreferences(
                profileId = id,
                layout = readSelectedLayout(prefs),
                heroCatalogKeys = readHeroCatalogSelections(prefs),
                heroSectionEnabled = readHeroSectionEnabled(prefs),
                posterLabelsEnabled = readPosterLabelsEnabled(prefs),
                catalogAddonNameEnabled = readCatalogAddonNameEnabled(prefs),
                catalogTypeSuffixEnabled = readCatalogTypeSuffixEnabled(prefs),
                classicFocusGradientEnabled = readClassicFocusGradientEnabled(prefs),
                hideUnreleasedContent = readHideUnreleasedContent(prefs),
                showFullReleaseDate = readShowFullReleaseDate(prefs),
                modernLandscapePostersEnabled = readModernLandscapePostersEnabled(prefs),
                alwaysShowLandscapeClearlogo = readAlwaysShowLandscapeClearlogo(prefs),
                heroDescriptionAutoScrollEnabled = readHeroDescriptionAutoScrollEnabled(prefs),
                modernHeroFullScreenBackdropEnabled = readModernHeroFullScreenBackdropPreference(prefs),
                homeImdbRatingsVisibility = readHomeImdbRatingsVisibility(prefs),
                detailImdbRatingsVisibility = readDetailImdbRatingsVisibility(prefs),
                focusedBackdropExpandEnabled = readFocusedPosterBackdropExpandEnabled(prefs),
                focusedBackdropExpandDelaySeconds = readFocusedPosterBackdropExpandDelaySeconds(prefs),
                focusedBackdropTrailerEnabled = readFocusedPosterBackdropTrailerEnabled(prefs),
                focusedBackdropTrailerMuted = readFocusedPosterBackdropTrailerMuted(prefs),
                focusedBackdropTrailerPlaybackTarget = readFocusedPosterBackdropTrailerPlaybackTarget(prefs),
                posterCardWidthDp = readPosterCardWidthDp(prefs),
                posterCardHeightDp = readPosterCardHeightDp(prefs),
                posterCardCornerRadiusDp = readPosterCardCornerRadiusDp(prefs),
            )
        }
    }.distinctUntilChanged()

    private fun Preferences.getStringOrMigrateSet(key: Preferences.Key<String>): String? {
        return try {
            this[key]
        } catch (e: ClassCastException) {
            val setKey = stringSetPreferencesKey(key.name)
            val legacySet = try { this[setKey] } catch (_: Exception) { null }
            if (legacySet != null) {
                Log.w(TAG, "Key '${key.name}' stored as Set instead of String (${legacySet.size} items), converting")
                gson.toJson(legacySet.toList())
            } else {
                Log.e(TAG, "ClassCastException for key '${key.name}' but no Set value found", e)
                null
            }
        }
    }

    private fun positiveOrDefault(value: Int?, defaultValue: Int): Int =
        value?.takeIf { it > 0 } ?: defaultValue

    private fun readSelectedLayout(prefs: Preferences): HomeLayout {
        val layoutName = prefs[layoutKey] ?: HomeLayout.MODERN.name
        return try {
            HomeLayout.valueOf(layoutName)
        } catch (e: IllegalArgumentException) {
            HomeLayout.MODERN
        }
    }

    val selectedLayout: Flow<HomeLayout> = profileFlow(::readSelectedLayout)

    val continueWatchingEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[continueWatchingEnabledKey] ?: true
    }

    val continueWatchingCardStyle: Flow<ContinueWatchingCardStyle> = profileFlow { prefs ->
        val styleName = prefs[continueWatchingCardStyleKey] ?: ContinueWatchingCardStyle.CARD.name
        try {
            ContinueWatchingCardStyle.valueOf(styleName)
        } catch (e: IllegalArgumentException) {
            ContinueWatchingCardStyle.CARD
        }
    }

    val hasChosenLayout: Flow<Boolean> = profileFlow { prefs ->
        prefs[hasChosenKey] ?: false
    }

    private fun readHeroCatalogSelections(prefs: Preferences): List<String> {
        val multiSelection = parseCatalogKeys(prefs.getStringOrMigrateSet(heroCatalogKeysKey))
        return if (multiSelection.isNotEmpty()) {
            multiSelection
        } else {
            prefs.getStringOrMigrateSet(heroCatalogKey)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let(::listOf)
                .orEmpty()
        }
    }

    val heroCatalogSelections: Flow<List<String>> = profileFlow(::readHeroCatalogSelections)

    val heroCatalogSelection: Flow<String?> = heroCatalogSelections.map { selections ->
        selections.firstOrNull()
    }

    val homeCatalogOrderKeys: Flow<List<String>> = profileManager.activeProfileId.flatMapLatest { pid ->
        val profile = profileManager.profiles.value.find { it.id == pid }
        val usePrimary = profile != null && !profile.isPrimary && profile.usesPrimaryAddons
        val effectivePid = if (usePrimary) 1 else pid
        factory.get(effectivePid, FEATURE).data.map { prefs ->
            parseCatalogKeys(prefs.getStringOrMigrateSet(homeCatalogOrderKeysKey))
        }
    }

    val disabledHomeCatalogKeys: Flow<List<String>> = profileManager.activeProfileId.flatMapLatest { pid ->
        val profile = profileManager.profiles.value.find { it.id == pid }
        val usePrimary = profile != null && !profile.isPrimary && profile.usesPrimaryAddons
        val effectivePid = if (usePrimary) 1 else pid
        factory.get(effectivePid, FEATURE).data.map { prefs ->
            parseCatalogKeys(prefs.getStringOrMigrateSet(disabledHomeCatalogKeysKey))
        }
    }

    val customCatalogTitles: Flow<Map<String, String>> = profileManager.activeProfileId.flatMapLatest { pid ->
        val profile = profileManager.profiles.value.find { it.id == pid }
        val usePrimary = profile != null && !profile.isPrimary && profile.usesPrimaryAddons
        val effectivePid = if (usePrimary) 1 else pid
        factory.get(effectivePid, FEATURE).data.map { prefs ->
            parseCustomTitles(prefs.getStringOrMigrateSet(customCatalogTitlesKey))
        }
    }

    /** Always the captured profile's own settings, even when it inherits the primary profile's addons. */
    val homeCustomization: Flow<ProfileHomeCustomization> = profileManager.activeProfileId.flatMapLatest { pid ->
        store(pid).data.map { prefs ->
            ProfileHomeCustomization(pid, decodeHomeCustomization(prefs[homeCustomizationKey], gson))
        }
    }.filter { it.profileId == profileManager.activeProfileId.value && !factory.isProfileDeleted(it.profileId) }
        .distinctUntilChanged()

    /** Atomic read/modify/write against a captured profile. A stale settings screen cannot write another profile. */
    suspend fun updateHomeCustomization(
        profileId: Int,
        transform: (HomeCustomizationPreferences) -> HomeCustomizationPreferences,
    ): Boolean {
        fun currentProfileCanWrite(): Boolean = profileId > 0 &&
            profileManager.activeProfileId.value == profileId && !factory.isProfileDeleted(profileId) &&
            profileManager.profiles.value.any { it.id == profileId }
        if (!currentProfileCanWrite()) return false
        var committed = false
        store(profileId).edit { prefs ->
            // DataStore may queue this edit behind another update or a profile change.
            if (!currentProfileCanWrite()) return@edit
            val updated = transform(decodeHomeCustomization(prefs[homeCustomizationKey], gson)).normalized()
            if (!currentProfileCanWrite()) return@edit
            prefs[homeCustomizationKey] = gson.toJson(updated)
            committed = true
        }
        return committed
    }

    val sidebarCollapsedByDefault: Flow<Boolean> = profileFlow { prefs ->
        prefs[sidebarCollapsedKey] ?: false
    }

    val modernSidebarEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[modernSidebarEnabledKey] ?: prefs[legacyModernSidebarEnabledKey] ?: false
    }

    val modernSidebarBlurEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[modernSidebarBlurEnabledKey] ?: false
    }

    private fun readModernLandscapePostersEnabled(prefs: Preferences): Boolean =
        prefs[modernLandscapePostersEnabledKey] ?: false

    val modernLandscapePostersEnabled: Flow<Boolean> = profileFlow(::readModernLandscapePostersEnabled)

    private fun readModernHeroFullScreenBackdropPreference(prefs: Preferences): Boolean? =
        prefs[modernHeroFullScreenBackdropKey]

    val modernHeroFullScreenBackdropPreference: Flow<Boolean?> = profileFlow(::readModernHeroFullScreenBackdropPreference)
    val modernHeroFullScreenBackdropEnabled: Flow<Boolean> = modernHeroFullScreenBackdropPreference.map { it ?: false }

    private fun readHeroSectionEnabled(prefs: Preferences): Boolean =
        prefs[heroSectionEnabledKey] ?: true

    val heroSectionEnabled: Flow<Boolean> = profileFlow(::readHeroSectionEnabled)

    val discoverLocation: Flow<DiscoverLocation> = profileFlow { prefs ->
        val stored = prefs[discoverLocationKey] ?: DiscoverLocation.IN_SEARCH.name
        runCatching { DiscoverLocation.valueOf(stored) }
            .getOrDefault(DiscoverLocation.IN_SEARCH)
    }

    private fun readPosterLabelsEnabled(prefs: Preferences): Boolean =
        prefs[posterLabelsEnabledKey] ?: true

    val posterLabelsEnabled: Flow<Boolean> = profileFlow(::readPosterLabelsEnabled)

    private fun readCatalogAddonNameEnabled(prefs: Preferences): Boolean =
        prefs[catalogAddonNameEnabledKey] ?: true

    val catalogAddonNameEnabled: Flow<Boolean> = profileFlow(::readCatalogAddonNameEnabled)

    private fun readCatalogTypeSuffixEnabled(prefs: Preferences): Boolean =
        prefs[catalogTypeSuffixEnabledKey] ?: true

    val catalogTypeSuffixEnabled: Flow<Boolean> = profileFlow(::readCatalogTypeSuffixEnabled)

    private fun readClassicFocusGradientEnabled(prefs: Preferences): Boolean =
        prefs[classicFocusGradientEnabledKey] ?: false

    val classicFocusGradientEnabled: Flow<Boolean> = profileFlow(::readClassicFocusGradientEnabled)

    private fun readFocusedPosterBackdropExpandEnabled(prefs: Preferences): Boolean =
        prefs[focusedPosterBackdropExpandEnabledKey] ?: true

    val focusedPosterBackdropExpandEnabled: Flow<Boolean> = profileFlow(::readFocusedPosterBackdropExpandEnabled)

    private fun readFocusedPosterBackdropExpandDelaySeconds(prefs: Preferences): Int =
        (prefs[focusedPosterBackdropExpandDelaySecondsKey]
            ?: DEFAULT_FOCUSED_POSTER_BACKDROP_EXPAND_DELAY_SECONDS)
            .coerceAtLeast(MIN_FOCUSED_POSTER_BACKDROP_EXPAND_DELAY_SECONDS)

    val focusedPosterBackdropExpandDelaySeconds: Flow<Int> = profileFlow(::readFocusedPosterBackdropExpandDelaySeconds)

    private fun readFocusedPosterBackdropTrailerEnabled(prefs: Preferences): Boolean =
        prefs[focusedPosterBackdropTrailerEnabledKey] ?: false

    val focusedPosterBackdropTrailerEnabled: Flow<Boolean> = profileFlow(::readFocusedPosterBackdropTrailerEnabled)

    private fun readFocusedPosterBackdropTrailerMuted(prefs: Preferences): Boolean =
        prefs[focusedPosterBackdropTrailerMutedKey] ?: true

    val focusedPosterBackdropTrailerMuted: Flow<Boolean> = profileFlow(::readFocusedPosterBackdropTrailerMuted)

    private fun readFocusedPosterBackdropTrailerPlaybackTarget(prefs: Preferences): FocusedPosterTrailerPlaybackTarget {
        val stored = prefs[focusedPosterBackdropTrailerPlaybackTargetKey]
            ?: FocusedPosterTrailerPlaybackTarget.HERO_MEDIA.name
        return runCatching { FocusedPosterTrailerPlaybackTarget.valueOf(stored) }
            .getOrDefault(FocusedPosterTrailerPlaybackTarget.HERO_MEDIA)
    }

    val focusedPosterBackdropTrailerPlaybackTarget: Flow<FocusedPosterTrailerPlaybackTarget> = profileFlow(::readFocusedPosterBackdropTrailerPlaybackTarget)

    private fun readPosterCardWidthDp(prefs: Preferences): Int =
        positiveOrDefault(prefs[posterCardWidthDpKey], DEFAULT_POSTER_CARD_WIDTH_DP)

    val posterCardWidthDp: Flow<Int> = profileFlow(::readPosterCardWidthDp)

    private fun readPosterCardHeightDp(prefs: Preferences): Int =
        positiveOrDefault(prefs[posterCardHeightDpKey], DEFAULT_POSTER_CARD_HEIGHT_DP)

    val posterCardHeightDp: Flow<Int> = profileFlow(::readPosterCardHeightDp)

    private fun readPosterCardCornerRadiusDp(prefs: Preferences): Int =
        prefs[posterCardCornerRadiusDpKey] ?: DEFAULT_POSTER_CARD_CORNER_RADIUS_DP

    val posterCardCornerRadiusDp: Flow<Int> = profileFlow(::readPosterCardCornerRadiusDp)

    val cardDepthEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[cardDepthEnabledKey] ?: false
    }

    val blurUnwatchedEpisodes: Flow<Boolean> = profileFlow { prefs ->
        prefs[blurUnwatchedEpisodesKey] ?: false
    }

    val randomEpisodeEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[randomEpisodeEnabledKey] ?: false
    }

    fun randomEpisodeEnabledForProfile(profileId: Int): Flow<Boolean> =
        factory.get(profileId, FEATURE).data.map { it[randomEpisodeEnabledKey] ?: false }

    val startupSplashEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[startupSplashEnabledKey] ?: true
    }

    private fun readAlwaysShowLandscapeClearlogo(prefs: Preferences): Boolean =
        prefs[alwaysShowLandscapeClearlogoKey] ?: false

    val alwaysShowLandscapeClearlogo: Flow<Boolean> = profileFlow(::readAlwaysShowLandscapeClearlogo)

    private fun readHeroDescriptionAutoScrollEnabled(prefs: Preferences): Boolean =
        prefs[heroDescriptionAutoScrollEnabledKey] ?: false

    val heroDescriptionAutoScrollEnabled: Flow<Boolean> = profileFlow(::readHeroDescriptionAutoScrollEnabled)

    val episodeOptionsOverlayStyle: Flow<EpisodeOptionsOverlayStyle> = profileFlow { prefs ->
        val stored = prefs[episodeOptionsOverlayStyleKey] ?: EpisodeOptionsOverlayStyle.BLUR.name
        runCatching { EpisodeOptionsOverlayStyle.valueOf(stored) }
            .getOrDefault(EpisodeOptionsOverlayStyle.BLUR)
    }

    private fun readHomeImdbRatingsVisibility(prefs: Preferences): HomeImdbRatingsVisibility {
        val stored = prefs[homeImdbRatingsVisibilityKey] ?: HomeImdbRatingsVisibility.SHOW_ALL.name
        return runCatching { HomeImdbRatingsVisibility.valueOf(stored) }
            .getOrDefault(HomeImdbRatingsVisibility.SHOW_ALL)
    }

    val homeImdbRatingsVisibility: Flow<HomeImdbRatingsVisibility> = profileFlow(::readHomeImdbRatingsVisibility)

    private fun readDetailImdbRatingsVisibility(prefs: Preferences): DetailImdbRatingsVisibility {
        val stored = prefs[detailImdbRatingsVisibilityKey] ?: DetailImdbRatingsVisibility.SHOW_ALL.name
        return runCatching { DetailImdbRatingsVisibility.valueOf(stored) }
            .getOrDefault(DetailImdbRatingsVisibility.SHOW_ALL)
            .asEpisodeVisibility()
    }

    val detailImdbRatingsVisibility: Flow<DetailImdbRatingsVisibility> = profileFlow(::readDetailImdbRatingsVisibility)

    val useEpisodeThumbnailsInCw: Flow<Boolean> = profileFlow { prefs ->
        prefs[useEpisodeThumbnailsInCwKey] ?: true
    }

    val showUnairedNextUp: Flow<Boolean> = profileFlow { prefs ->
        prefs[showUnairedNextUpKey] ?: true
    }

    val nextUpFromFurthestEpisode: StateFlow<Boolean> = profileFlow { prefs ->
        prefs[nextUpFromFurthestEpisodeKey] ?: true
    }.stateIn(scope, SharingStarted.Eagerly, true)

    val blurContinueWatchingNextUp: Flow<Boolean> = profileFlow { prefs ->
        prefs[blurContinueWatchingNextUpKey] ?: false
    }

    val continueWatchingSortMode: Flow<ContinueWatchingSortMode> = profileFlow { prefs ->
        val stored = prefs[continueWatchingSortModeKey] ?: ContinueWatchingSortMode.DEFAULT.name
        runCatching { ContinueWatchingSortMode.valueOf(stored) }
            .getOrDefault(ContinueWatchingSortMode.DEFAULT)
    }

    val detailPageTrailerButtonEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[detailPageTrailerButtonEnabledKey] ?: true
    }

    val preferExternalMetaAddonDetail: StateFlow<Boolean> = profileFlow { prefs ->
        prefs[preferExternalMetaAddonDetailKey] ?: true
    }.stateIn(scope, SharingStarted.Eagerly, true)

    private fun readHideUnreleasedContent(prefs: Preferences): Boolean =
        prefs[hideUnreleasedContentKey] ?: false

    val hideUnreleasedContent: Flow<Boolean> = profileFlow(::readHideUnreleasedContent)

    private fun readShowFullReleaseDate(prefs: Preferences): Boolean =
        prefs[showFullReleaseDateKey] ?: true

    val showFullReleaseDate: Flow<Boolean> = profileFlow(::readShowFullReleaseDate)

    val memoryOnlyVerticalScroll: Flow<Boolean> = profileFlow { prefs ->
        prefs[memoryOnlyVerticalScrollKey] ?: true
    }

    val smoothBringIntoViewEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[smoothBringIntoViewEnabledKey] ?: true
    }

    val fastHorizontalNavigationEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[fastHorizontalNavigationEnabledKey] ?: false
    }

    val followAddonsOrder: Flow<Boolean> = profileFlow { prefs ->
        prefs[followAddonsOrderKey] ?: false
    }

    val composeHighlighterEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[composeHighlighterEnabledKey] ?: false
    }

    /** Custom poster URL pattern with `{placeholder}` tokens. Empty string means disabled. */
    val customPosterUrlPattern: Flow<String> = profileFlow { prefs ->
        prefs[customPosterUrlPatternKey] ?: ""
    }

    val customPosterEnabledScreens: Flow<Set<com.nuvio.tv.core.poster.CustomPosterScreen>> = profileFlow { prefs ->
        com.nuvio.tv.core.poster.CustomPosterScreen.fromStorageValue(prefs[customPosterEnabledScreensKey])
    }

    suspend fun setMemoryOnlyVerticalScroll(enabled: Boolean) {
        store().edit { prefs ->
            prefs[memoryOnlyVerticalScrollKey] = enabled
        }
    }

    suspend fun setSmoothBringIntoViewEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[smoothBringIntoViewEnabledKey] = enabled
        }
    }

    suspend fun setFastHorizontalNavigationEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[fastHorizontalNavigationEnabledKey] = enabled
        }
    }

    suspend fun setFollowAddonsOrder(enabled: Boolean, profileId: Int = profileManager.activeProfileId.value) {
        store(profileId).edit { prefs ->
            prefs[followAddonsOrderKey] = enabled
        }
    }

    suspend fun setComposeHighlighterEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[composeHighlighterEnabledKey] = enabled
        }
    }

    suspend fun setCustomPosterUrlPattern(pattern: String) {
        store().edit { prefs ->
            if (pattern.isBlank()) {
                prefs.remove(customPosterUrlPatternKey)
            } else {
                prefs[customPosterUrlPatternKey] = pattern.trim()
            }
        }
    }

    suspend fun clearCustomPosterSettings() {
        store().edit { prefs ->
            prefs.remove(customPosterUrlPatternKey)
            prefs.remove(customPosterEnabledScreensKey)
        }
    }

    suspend fun setCustomPosterEnabledScreens(screens: Set<com.nuvio.tv.core.poster.CustomPosterScreen>) {
        store().edit { prefs ->
            val stored = com.nuvio.tv.core.poster.CustomPosterScreen.toStorageValue(screens)
            if (stored == null) {
                prefs.remove(customPosterEnabledScreensKey)
            } else {
                prefs[customPosterEnabledScreensKey] = stored
            }
        }
    }

    suspend fun setLayout(layout: HomeLayout) {
        store().edit { prefs ->
            val hadChosenLayout = prefs[hasChosenKey] ?: false
            prefs[layoutKey] = layout.name
            if (
                layout == HomeLayout.MODERN &&
                !hadChosenLayout &&
                prefs[focusedPosterBackdropTrailerPlaybackTargetKey] == null
            ) {
                prefs[focusedPosterBackdropTrailerPlaybackTargetKey] =
                    FocusedPosterTrailerPlaybackTarget.HERO_MEDIA.name
            }
            prefs[hasChosenKey] = true
        }
    }

    suspend fun setHeroCatalogKeys(catalogKeys: List<String>) {
        val normalizedKeys = normalizeCatalogOrderKeys(catalogKeys)
        store().edit { prefs ->
            if (normalizedKeys.isEmpty()) {
                prefs.remove(heroCatalogKeysKey)
                prefs.remove(heroCatalogKey)
            } else {
                prefs[heroCatalogKeysKey] = gson.toJson(normalizedKeys)
                prefs[heroCatalogKey] = normalizedKeys.first()
            }
        }
    }

    suspend fun setHeroCatalogKey(catalogKey: String) {
        setHeroCatalogKeys(listOf(catalogKey))
    }

    suspend fun setHomeCatalogOrderKeys(keys: List<String>, profileId: Int = profileManager.activeProfileId.value) {
        val normalizedKeys = normalizeCatalogOrderKeys(keys)
        store(profileId).edit { prefs ->
            if (normalizedKeys.isEmpty()) {
                prefs.remove(homeCatalogOrderKeysKey)
            } else {
                prefs[homeCatalogOrderKeysKey] = gson.toJson(normalizedKeys)
            }
        }
    }

    suspend fun setDisabledHomeCatalogKeys(keys: List<String>, profileId: Int = profileManager.activeProfileId.value) {
        val normalizedKeys = normalizeCatalogOrderKeys(keys)
        store(profileId).edit { prefs ->
            if (normalizedKeys.isEmpty()) {
                prefs.remove(disabledHomeCatalogKeysKey)
            } else {
                prefs[disabledHomeCatalogKeysKey] = gson.toJson(normalizedKeys)
            }
        }
    }

    suspend fun setModernLandscapePostersEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[modernLandscapePostersEnabledKey] = enabled
        }
    }

    suspend fun setModernHeroFullScreenBackdropEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[modernHeroFullScreenBackdropKey] = enabled
        }
    }

    suspend fun setHeroSectionEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[heroSectionEnabledKey] = enabled
        }
    }

    suspend fun setDiscoverLocation(location: DiscoverLocation) {
        store().edit { prefs ->
            prefs[discoverLocationKey] = location.name
            if (location != DiscoverLocation.OFF) {
                prefs[lastNonOffDiscoverLocationKey] = location.name
            }
            prefs.remove(legacySearchDiscoverEnabledKey)
        }
    }

    suspend fun setPosterLabelsEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[posterLabelsEnabledKey] = enabled
        }
    }

    suspend fun setCatalogAddonNameEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[catalogAddonNameEnabledKey] = enabled
        }
    }

    suspend fun setCatalogTypeSuffixEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[catalogTypeSuffixEnabledKey] = enabled
        }
    }

    suspend fun setClassicFocusGradientEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[classicFocusGradientEnabledKey] = enabled
        }
    }

    suspend fun setFocusedPosterBackdropExpandEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[focusedPosterBackdropExpandEnabledKey] = enabled
            if (!enabled) {
                prefs[focusedPosterBackdropTrailerEnabledKey] = false
                prefs[focusedPosterBackdropTrailerMutedKey] = true
            }
        }
    }

    suspend fun setFocusedPosterBackdropExpandDelaySeconds(seconds: Int) {
        store().edit { prefs ->
            prefs[focusedPosterBackdropExpandDelaySecondsKey] =
                seconds.coerceAtLeast(MIN_FOCUSED_POSTER_BACKDROP_EXPAND_DELAY_SECONDS)
        }
    }

    suspend fun setFocusedPosterBackdropTrailerEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[focusedPosterBackdropTrailerEnabledKey] = enabled
            if (!enabled) {
                prefs[focusedPosterBackdropTrailerMutedKey] = true
            }
        }
    }

    suspend fun setFocusedPosterBackdropTrailerMuted(muted: Boolean) {
        store().edit { prefs ->
            prefs[focusedPosterBackdropTrailerMutedKey] = muted
        }
    }

    suspend fun setFocusedPosterBackdropTrailerPlaybackTarget(
        target: FocusedPosterTrailerPlaybackTarget
    ) {
        store().edit { prefs ->
            prefs[focusedPosterBackdropTrailerPlaybackTargetKey] = target.name
        }
    }

    suspend fun setPosterCardWidthDp(widthDp: Int) {
        store().edit { prefs ->
            prefs[posterCardWidthDpKey] = positiveOrDefault(widthDp, DEFAULT_POSTER_CARD_WIDTH_DP)
        }
    }

    suspend fun setPosterCardHeightDp(heightDp: Int) {
        store().edit { prefs ->
            prefs[posterCardHeightDpKey] = positiveOrDefault(heightDp, DEFAULT_POSTER_CARD_HEIGHT_DP)
        }
    }

    suspend fun setPosterCardCornerRadiusDp(cornerRadiusDp: Int) {
        store().edit { prefs ->
            prefs[posterCardCornerRadiusDpKey] = cornerRadiusDp
        }
    }

    suspend fun setCardDepthEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[cardDepthEnabledKey] = enabled
        }
    }

    suspend fun setBlurUnwatchedEpisodes(enabled: Boolean) {
        store().edit { prefs ->
            prefs[blurUnwatchedEpisodesKey] = enabled
        }
    }

    suspend fun setRandomEpisodeEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[randomEpisodeEnabledKey] = enabled
        }
    }

    suspend fun setStartupSplashEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[startupSplashEnabledKey] = enabled
        }
    }

    suspend fun setAlwaysShowLandscapeClearlogo(enabled: Boolean) {
        store().edit { prefs ->
            prefs[alwaysShowLandscapeClearlogoKey] = enabled
        }
    }

    suspend fun setHeroDescriptionAutoScrollEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[heroDescriptionAutoScrollEnabledKey] = enabled
        }
    }

    suspend fun setEpisodeOptionsOverlayStyle(style: EpisodeOptionsOverlayStyle) {
        store().edit { prefs ->
            prefs[episodeOptionsOverlayStyleKey] = style.name
        }
    }

    suspend fun setHomeImdbRatingsVisibility(visibility: HomeImdbRatingsVisibility) {
        store().edit { prefs ->
            prefs[homeImdbRatingsVisibilityKey] = visibility.name
        }
    }

    suspend fun setDetailImdbRatingsVisibility(visibility: DetailImdbRatingsVisibility) {
        store().edit { prefs ->
            prefs[detailImdbRatingsVisibilityKey] = visibility.asEpisodeVisibility().name
        }
    }

    suspend fun setUseEpisodeThumbnailsInCw(enabled: Boolean) {
        store().edit { prefs ->
            prefs[useEpisodeThumbnailsInCwKey] = enabled
        }
    }

    suspend fun setContinueWatchingEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[continueWatchingEnabledKey] = enabled
        }
    }

    suspend fun setContinueWatchingCardStyle(style: ContinueWatchingCardStyle) {
        store().edit { prefs ->
            prefs[continueWatchingCardStyleKey] = style.name
        }
    }

    suspend fun setShowUnairedNextUp(enabled: Boolean) {
        store().edit { prefs ->
            prefs[showUnairedNextUpKey] = enabled
        }
    }

    suspend fun setNextUpFromFurthestEpisode(enabled: Boolean) {
        store().edit { prefs ->
            prefs[nextUpFromFurthestEpisodeKey] = enabled
        }
    }

    suspend fun setBlurContinueWatchingNextUp(enabled: Boolean) {
        store().edit { prefs ->
            prefs[blurContinueWatchingNextUpKey] = enabled
        }
    }

    suspend fun setContinueWatchingSortMode(mode: ContinueWatchingSortMode) {
        store().edit { prefs ->
            prefs[continueWatchingSortModeKey] = mode.name
        }
    }

    suspend fun setDetailPageTrailerButtonEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[detailPageTrailerButtonEnabledKey] = enabled
        }
    }

    suspend fun setPreferExternalMetaAddonDetail(enabled: Boolean) {
        store().edit { prefs ->
            prefs[preferExternalMetaAddonDetailKey] = enabled
        }
    }

    suspend fun setHideUnreleasedContent(enabled: Boolean, profileId: Int = profileManager.activeProfileId.value) {
        store(profileId).edit { prefs ->
            prefs[hideUnreleasedContentKey] = enabled
        }
    }

    suspend fun setShowFullReleaseDate(enabled: Boolean) {
        store().edit { prefs ->
            prefs[showFullReleaseDateKey] = enabled
        }
    }

    private fun parseCatalogKeys(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val type = object : TypeToken<List<String>>() {}.type
            val parsed = gson.fromJson<List<String>>(json, type).orEmpty()
            normalizeCatalogOrderKeys(parsed)
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun normalizeCatalogOrderKeys(keys: List<String>): List<String> {
        return keys.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
    }

    private fun parseCustomTitles(json: String?): Map<String, String> {
        if (json.isNullOrBlank()) return emptyMap()
        return try {
            val type = object : TypeToken<Map<String, String>>() {}.type
            gson.fromJson<Map<String, String>>(json, type).orEmpty()
        } catch (_: Exception) {
            emptyMap()
        }
    }

    suspend fun setCustomCatalogTitles(titles: Map<String, String>) {
        store().edit { prefs ->
            val filtered = titles.filterValues { it.isNotBlank() }
            if (filtered.isEmpty()) {
                prefs.remove(customCatalogTitlesKey)
            } else {
                prefs[customCatalogTitlesKey] = gson.toJson(filtered)
            }
        }
    }

    internal suspend fun getHomeCatalogSettingsState(profileId: Int): LocalHomeCatalogSettingsState =
        readHomeCatalogSettingsState(store(profileId).data.first())

    internal suspend fun applyCatalogSettingsFromRemote(
        payload: SyncHomeCatalogPayload,
        profileId: Int,
        expected: LocalHomeCatalogSettingsState
    ): Boolean {
        val sortedItems = payload.items.sortedBy { it.order }
        val remoteOrderKeys = sortedItems.map { item ->
            if (item.isCollection) homeCollectionKey(item.collectionId)
            else homeCatalogKey(item.addonId, item.type, item.catalogId)
        }
        val remoteDisabledKeys = sortedItems.filter { !it.enabled }.map { item ->
            if (item.isCollection) homeCollectionKey(item.collectionId)
            else homeCatalogKey(item.addonId, item.type, item.catalogId)
        }
        val remoteTitles = sortedItems.associate { item ->
            val key = if (item.isCollection) homeCollectionKey(item.collectionId)
            else homeCatalogKey(item.addonId, item.type, item.catalogId)
            key to item.customTitle
        }.filterValues { it.isNotBlank() }

        var applied = false
        store(profileId).edit { prefs ->
            val local = readHomeCatalogSettingsState(prefs)
            if (local != expected) return@edit
            applied = true
            val orderKeys = remoteOrderKeys.withLocalServerKeys(local.orderKeys)
            val disabledKeys = remoteDisabledKeys + local.disabledKeys.filter(ServerCatalog::isServerKey)
            val titles = remoteTitles + local.customTitles.filterKeys(ServerCatalog::isServerKey)
            prefs[hideUnreleasedContentKey] = payload.hideUnreleasedContent
            if (orderKeys.isNotEmpty()) {
                prefs[homeCatalogOrderKeysKey] = gson.toJson(orderKeys)
            } else {
                prefs.remove(homeCatalogOrderKeysKey)
            }
            if (disabledKeys.isNotEmpty()) {
                prefs[disabledHomeCatalogKeysKey] = gson.toJson(disabledKeys)
            } else {
                prefs.remove(disabledHomeCatalogKeysKey)
            }
            if (titles.isNotEmpty()) {
                prefs[customCatalogTitlesKey] = gson.toJson(titles)
            } else {
                prefs.remove(customCatalogTitlesKey)
            }
        }
        return applied
    }

    private fun readHomeCatalogSettingsState(prefs: Preferences): LocalHomeCatalogSettingsState {
        return LocalHomeCatalogSettingsState(
            orderKeys = parseCatalogKeys(prefs.getStringOrMigrateSet(homeCatalogOrderKeysKey)),
            disabledKeys = parseCatalogKeys(prefs.getStringOrMigrateSet(disabledHomeCatalogKeysKey)).toSet(),
            customTitles = parseCustomTitles(prefs.getStringOrMigrateSet(customCatalogTitlesKey)),
            hideUnreleasedContent = prefs[hideUnreleasedContentKey] ?: false
        )
    }
}

internal val legacySearchDiscoverEnabledKey = booleanPreferencesKey("search_discover_enabled")
internal val discoverLocationKey = stringPreferencesKey("discover_location")
internal val lastNonOffDiscoverLocationKey = stringPreferencesKey("last_non_off_discover_location")
