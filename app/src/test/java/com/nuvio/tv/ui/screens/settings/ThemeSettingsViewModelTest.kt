package com.nuvio.tv.ui.screens.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.MainDispatcherRule
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.data.local.ThemeDataStore
import com.nuvio.tv.domain.model.AppFont
import com.nuvio.tv.domain.model.AppTheme
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ThemeSettingsViewModelTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private val active = MutableStateFlow(1)
    private val primary = MemoryPreferences()
    private val secondary = MemoryPreferences()
    private val store = ThemeDataStore(
        mockk<ProfileDataStoreFactory> {
            every { get(1, "theme_settings") } returns primary
            every { get(2, "theme_settings") } returns secondary
        },
        mockk<ProfileManager> { every { activeProfileId } returns active }
    )
    private val theme = stringPreferencesKey("selected_theme")
    private val custom = stringPreferencesKey("custom_theme_colors")
    private val amoled = booleanPreferencesKey("amoled_mode")
    private val surfaces = booleanPreferencesKey("amoled_surfaces_mode")

    @Test
    fun restoringLegacyColorsUsesOneWriteAndRetainsFont() = runTest {
        primary.edit {
            it[theme] = AppTheme.CUSTOM.name
            it[custom] = "012345,345678,678901"
            it[amoled] = true
            it[surfaces] = true
            it[stringPreferencesKey("selected_font")] = AppFont.DM_SANS.name
        }
        val viewModel = ThemeSettingsViewModel(store)
        runCurrent()
        assertEquals(1, viewModel.uiState.value.colorRestoreProfileId)
        assertEquals(AppTheme.CUSTOM, store.themeSelection.first().theme)
        assertEquals(1, primary.writes)

        viewModel.onEvent(ThemeSettingsEvent.RestoreKinnoColors(1))
        runCurrent()

        assertEquals(2, primary.writes)
        assertEquals(AppTheme.WHITE, store.themeSelection.first().theme)
        assertNull(primary.data.value[custom])
        assertNull(primary.data.value[amoled])
        assertNull(primary.data.value[surfaces])
        assertNull(viewModel.uiState.value.colorRestoreProfileId)
        assertEquals(AppFont.DM_SANS, viewModel.uiState.value.selectedFont)
    }

    @Test
    fun oldSettingsLayoutsLeaveTheProfileFontAndColorRecoveryAlone() = runTest {
        val layoutKey = stringPreferencesKey("settings_ui_style")
        val fontKey = stringPreferencesKey("selected_font")
        val viewModel = ThemeSettingsViewModel(store)
        for (oldLayout in listOf("CLASSIC", "ZEN", "HORIZON")) {
            primary.edit {
                it[layoutKey] = oldLayout
                it[fontKey] = AppFont.DM_SANS.name
                it[theme] = AppTheme.OCEAN.name
            }
            runCurrent()
            assertEquals(AppFont.DM_SANS, viewModel.uiState.value.selectedFont)
            assertEquals(1, viewModel.uiState.value.colorRestoreProfileId)
            assertEquals(AppTheme.OCEAN, store.themeSelection.first().theme)
        }
    }

    @Test
    fun defaultProfilesHaveNoColorActionAndAmoledOnlyProfilesCanRestore() = runTest {
        val viewModel = ThemeSettingsViewModel(store)
        runCurrent()
        assertNull(viewModel.uiState.value.colorRestoreProfileId)
        viewModel.onEvent(ThemeSettingsEvent.RestoreKinnoColors(1))
        runCurrent()
        assertEquals(0, primary.writes)

        secondary.edit { it[amoled] = true }
        active.value = 2
        runCurrent()
        assertEquals(2, viewModel.uiState.value.colorRestoreProfileId)
        viewModel.onEvent(ThemeSettingsEvent.RestoreKinnoColors(2))
        runCurrent()
        assertEquals(0, primary.writes)
        assertNull(secondary.data.value[amoled])
        assertNull(viewModel.uiState.value.colorRestoreProfileId)
    }

    @Test
    fun switchingProfilesBeforeAResetCannotWriteEitherProfile() = runTest {
        primary.edit { it[theme] = AppTheme.OCEAN.name }
        secondary.edit { it[theme] = AppTheme.VIOLET.name }
        val viewModel = ThemeSettingsViewModel(store)
        runCurrent()
        viewModel.onEvent(ThemeSettingsEvent.RestoreKinnoColors(1))
        active.value = 2
        runCurrent()
        viewModel.onEvent(ThemeSettingsEvent.RestoreKinnoColors(1))
        runCurrent()
        assertEquals(AppTheme.OCEAN.name, primary.data.value[theme])
        assertEquals(AppTheme.VIOLET.name, secondary.data.value[theme])
        assertEquals(2, viewModel.uiState.value.colorRestoreProfileId)
    }

    private class MemoryPreferences : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())
        var writes = 0
            private set

        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
            val next = transform(data.value)
            writes++
            data.value = next
            return next
        }
    }
}
