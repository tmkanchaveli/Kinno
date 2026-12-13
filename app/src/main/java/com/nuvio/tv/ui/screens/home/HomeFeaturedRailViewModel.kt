package com.nuvio.tv.ui.screens.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.poster.CustomPosterScreen
import com.nuvio.tv.core.poster.patternForScreen
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.tmdb.TmdbApiKeyStore
import com.nuvio.tv.data.local.AddonPreferences
import com.nuvio.tv.data.local.CollectionsDataStore
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.local.TmdbSettingsDataStore
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.repository.AddonRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import java.net.URI
import java.util.Locale
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

private fun featuredAddonUrl(value: String): String {
    val trimmed = value.trim().trimEnd('/')
    val queryStart = trimmed.indexOf('?')
    val path = if (queryStart >= 0) trimmed.substring(0, queryStart) else trimmed
    val query = if (queryStart >= 0) trimmed.substring(queryStart) else ""
    val suffix = "/manifest.json"
    val clean = (if (path.endsWith(suffix, true)) path.dropLast(suffix.length).trimEnd('/') else path.trimEnd('/')) + query
    // Scheme/host ignore case; credential paths and queries must remain exact.
    return runCatching {
        val uri = URI(clean)
        val host = uri.host ?: return@runCatching clean
        val authority = uri.rawAuthority ?: return@runCatching clean
        val start = authority.lastIndexOf('@') + 1
        if (!authority.regionMatches(start, host, 0, host.length, true)) return@runCatching clean
        val normalized = authority.take(start) + host.lowercase(Locale.ROOT) + authority.drop(start + host.length)
        uri.scheme.lowercase(Locale.ROOT) + "://" + normalized + uri.rawPath.orEmpty() +
            (uri.rawQuery?.let { "?$it" } ?: "") + (uri.rawFragment?.let { "#$it" } ?: "")
    }.getOrDefault(clean)
}

/** A cached repository emission may belong to the previous profile. Admit only fresh configured URLs. */
internal fun configuredFeaturedAddons(
    urls: List<String>, enabled: Map<String, Boolean>, names: Map<String, String>, cached: List<Addon>,
): List<Addon> {
    val enabledByUrl = enabled.mapKeys { featuredAddonUrl(it.key) }
    val namesByUrl = names.mapKeys { featuredAddonUrl(it.key) }
    val byUrl = cached.associateBy { featuredAddonUrl(it.baseUrl) }
    return urls.map(::featuredAddonUrl).distinct().mapNotNull { url ->
        if (enabledByUrl[url] == false) return@mapNotNull null
        byUrl[url]?.let { it.copy(enabled = true, displayName = namesByUrl[url]?.takeIf(String::isNotBlank) ?: it.name) }
    }
}

@HiltViewModel
internal class HomeFeaturedRailViewModel @Inject constructor(
    loader: HomeFeaturedSourceLoader,
    profiles: ProfileManager,
    collections: CollectionsDataStore,
    settings: TmdbSettingsDataStore,
    keys: TmdbApiKeyStore,
    layout: LayoutPreferenceDataStore,
    addons: AddonRepository,
    addonPreferences: AddonPreferences,
) : ViewModel() {
    private val controller = HomeFeaturedRailController(viewModelScope, fetch = loader::fetch)
    val state = controller.state

    init {
        viewModelScope.launch {
            profiles.activeProfileId.collectLatest { profileId ->
                // Cancel the old owner before any new profile's asynchronous settings arrive.
                controller.configure(HomeFeaturedContext(profileId), null)
                val installed = combine(addonPreferences.installedAddonUrls, addonPreferences.addonEnabledStates,
                    addonPreferences.userSetNames, addons.getInstalledAddons(), ::configuredFeaturedAddons)
                val artwork = combine(layout.hideUnreleasedContent, layout.customPosterUrlPattern,
                    layout.customPosterEnabledScreens) { hide, pattern, screens ->
                    hide to patternForScreen(pattern, CustomPosterScreen.HOME, screens)
                }
                val configuration = combine(profiles.activeProfileReady, settings.languageForProfile(profileId),
                    keys.state, artwork) { ready, language, key, (hide, pattern) ->
                    HomeFeaturedContext(profileId, language, key.revision, hide, pattern,
                        ready = ready && key.isReady)
                }
                combine(collections.collections, installed, configuration) { saved, available, config ->
                    config.copy(addons = available) to featuredCollection(saved)
                }.collect { (config, collection) ->
                    if (profiles.activeProfileId.value == profileId) controller.configure(config, collection)
                }
            }
        }
    }

    fun setPageActive(active: Boolean) = controller.setPageActive(active)
    fun setVisible(visible: Boolean) = controller.setVisible(visible)
    fun select(id: Int) = controller.select(id)
    fun focusSelect(id: Int) = controller.focusSelect(id)
    fun retry() = controller.retry()
    fun prepareBrowse(id: Int) = controller.prepareBrowse(id)
    fun consumeReturnFocus(token: Long) = controller.consumeReturnFocus(token)
    fun position(id: Int) = controller.position(id)
    fun rememberPosition(profile: Int, id: Int, value: HomeNetworkPosition) = controller.rememberPosition(profile, id, value)
}
