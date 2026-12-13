package com.nuvio.tv.ui.screens.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.tmdb.TmdbApiKeyStore
import com.nuvio.tv.core.tmdb.TmdbMetadataService
import com.nuvio.tv.core.tmdb.TmdbEntityKind
import com.nuvio.tv.core.tmdb.TmdbEntityMediaType
import com.nuvio.tv.core.tmdb.TmdbEntityRailType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.local.TmdbSettingsDataStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class HomeNetworkRailViewModel @Inject constructor(
    private val metadata: TmdbMetadataService,
    keys: TmdbApiKeyStore,
    settings: TmdbSettingsDataStore,
    profiles: ProfileManager,
    layout: LayoutPreferenceDataStore,
) : ViewModel() {
    private val controller = HomeNetworkRailController(viewModelScope,
        progressiveFetch = ::fetchShows) { id, language ->
        fetchShows(id, language) {}
    }
    val state = controller.state
    val keyStatus = keys.state

    private suspend fun fetchShows(id: Int, language: String, progress: (List<MetaPreview>) -> Unit) =
        fetchHomeNetworkShows(id, language, progress,
            fetchWeekly = metadata::fetchNetworkWeeklyTrending,
            fetchPopular = { network, requestedLanguage ->
                metadata.fetchEntityRailPage(TmdbEntityKind.NETWORK, network, TmdbEntityMediaType.TV,
                    TmdbEntityRailType.POPULAR, requestedLanguage, page = 1)
            })

    init {
        viewModelScope.launch {
            combine(profiles.activeProfileId, profiles.activeProfileReady, settings.settings, keys.state,
                layout.homeCustomization) { profile, ready, tmdb, key, customization ->
                val matches = customization.profileId == profile
                val preferences = customization.preferences
                val choices = if (matches && HOME_NETWORK_ROW_KEY !in preferences.hiddenSections)
                    preferences.enabledNetworks().map { it.id } else emptyList()
                HomeNetworkContext(profile, tmdb.language, key.revision, ready && key.isReady && matches, key.isConfigured) to choices
            }.collect { (context, choices) -> controller.configure(context, choices) }
        }
    }

    fun activate() = controller.activate()
    fun deactivate() = controller.deactivate()
    fun select(id: Int) = controller.select(id)
    fun focusSelect(id: Int) = controller.focusSelect(id)
    fun retry() = controller.retry()
    fun position(id: Int) = controller.position(id)
    fun rememberPosition(profileId: Int, id: Int, position: HomeNetworkPosition) = controller.rememberPosition(profileId, id, position)
}
