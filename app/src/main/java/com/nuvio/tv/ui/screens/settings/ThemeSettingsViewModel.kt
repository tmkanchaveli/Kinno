package com.nuvio.tv.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.data.local.ThemeDataStore
import com.nuvio.tv.domain.model.AppFont
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ThemeSettingsUiState(
    val selectedFont: AppFont = AppFont.INTER,
    val colorRestoreProfileId: Int? = null
)

sealed class ThemeSettingsEvent {
    data class RestoreKinnoColors(val profileId: Int) : ThemeSettingsEvent()
    data class SelectFont(val font: AppFont) : ThemeSettingsEvent()
}

@HiltViewModel
class ThemeSettingsViewModel @Inject constructor(
    private val themeDataStore: ThemeDataStore,
) : ViewModel() {
    val uiState: StateFlow<ThemeSettingsUiState> =
        combine(themeDataStore.selectedFont, themeDataStore.colorRestoreProfileId) { font, profileId ->
            ThemeSettingsUiState(selectedFont = font, colorRestoreProfileId = profileId)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, ThemeSettingsUiState())

    fun onEvent(event: ThemeSettingsEvent) {
        when (event) {
            is ThemeSettingsEvent.RestoreKinnoColors -> {
                if (event.profileId != uiState.value.colorRestoreProfileId) return
                viewModelScope.launch { themeDataStore.restoreKinnoColors(event.profileId) }
            }
            is ThemeSettingsEvent.SelectFont -> {
                if (event.font != uiState.value.selectedFont) {
                    viewModelScope.launch { themeDataStore.setFont(event.font) }
                }
            }
        }
    }
}
