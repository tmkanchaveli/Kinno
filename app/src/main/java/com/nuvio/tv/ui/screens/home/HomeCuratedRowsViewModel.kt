package com.nuvio.tv.ui.screens.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.homecatalogs.HomeCatalogLoader
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.tmdb.TmdbApiKeyStore
import com.nuvio.tv.data.local.TmdbSettingsDataStore
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class HomeCuratedRowsViewModel @Inject constructor(
    loader: HomeCatalogLoader,
    profiles: ProfileManager,
    settings: TmdbSettingsDataStore,
    keys: TmdbApiKeyStore,
    layout: LayoutPreferenceDataStore,
) : ViewModel() {
    private val controller = HomeCuratedRowsController(viewModelScope) { id, language, hideUnreleased, progress ->
        loader.fetchShelf(id, language, hideUnreleased = hideUnreleased, onProgress = progress)
    }
    val state = controller.state
    val customization = layout.homeCustomization.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    // Public metadata only, bounded to the nine shelf identities; no Compose/UI objects.
    internal val presentationCache = HomeCuratedPresentationCache()

    init {
        viewModelScope.launch {
            val homeSettings = combine(layout.hideUnreleasedContent, layout.homeCustomization) { hide, customization ->
                hide to customization
            }
            combine(profiles.activeProfileId, profiles.activeProfileReady, settings.settings, keys.state,
                homeSettings) { profile, ready, tmdb, key, (hideUnreleased, customization) ->
                val matches = customization.profileId == profile
                HomeCuratedContext(profile, tmdb.language, key.revision, ready && key.isReady && matches, hideUnreleased) to
                    if (matches) customization.preferences.enabledCuratedIds() else emptyList()
            }.collect { (context, choices) ->
                presentationCache.configure(context)
                controller.configure(context, choices)
            }
        }
    }

    fun activate(id: String) = controller.activate(id)
    fun retry(id: String) = controller.retry(id)
    fun refreshActive() = controller.refreshActive()
    fun setPageVisible(visible: Boolean) = controller.setPageVisible(visible)
    fun setVisibleIds(ids: Set<String>) = controller.setVisibleIds(ids)
    fun setProvidedIds(ids: Set<String>) = controller.setProvidedIds(ids)
}
