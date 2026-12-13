package com.nuvio.tv.ui.screens.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.tmdb.TmdbApiKeyStore
import com.nuvio.tv.core.tmdb.TmdbGenreDiscovery
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.local.TmdbSettingsDataStore
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

@HiltViewModel
class HomeGenreRailViewModel @Inject constructor(
    discovery: TmdbGenreDiscovery, keys: TmdbApiKeyStore,
    settings: TmdbSettingsDataStore, profiles: ProfileManager,
    layout: LayoutPreferenceDataStore,
) : ViewModel() {
    private val controller = HomeGenreRailController(viewModelScope) { genre, language, onProgress ->
        discovery.fetch(genre.movieGenreId, genre.tvGenreId, language, onProgress)
    }
    val state = controller.state
    init {
        viewModelScope.launch {
            combine(profiles.activeProfileId, profiles.activeProfileReady, settings.settings, keys.state,
                layout.homeCustomization) { profile, ready, tmdb, key, customization ->
                val matches = customization.profileId == profile
                val preferences = customization.preferences
                val choices = if (matches && HOME_GENRE_ROW_KEY !in preferences.hiddenSections)
                    preferences.enabledGenres().map { it.id } else emptyList()
                HomeGenreContext(profile, tmdb.language, key.revision, ready && key.isReady && matches, key.isConfigured) to choices
            }.collect { (context, choices) -> controller.configure(context, choices) }
        }
    }
    fun setVisible(visible: Boolean) = controller.setVisible(visible)
    fun select(id: Int) = controller.select(id)
    fun focusSelect(id: Int) = controller.focusSelect(id)
    fun retry() = controller.retry()
    fun requestReturnFocus() = controller.requestReturnFocus()
    fun consumeReturnFocus(request: Long) = controller.consumeReturnFocus(request)
    fun position(id: Int) = controller.position(id)
    fun rememberPosition(profileId: Int, id: Int, position: HomeNetworkPosition) = controller.rememberPosition(profileId, id, position)
}
