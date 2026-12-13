package com.nuvio.tv.data.local

import android.content.Context
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.shouldExcludePreferenceFromProfileSettingsSync
import com.nuvio.tv.domain.model.UserProfile
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class NavigationTabsStorageTest {
    @get:Rule val temporary = TemporaryFolder()

    private val active = MutableStateFlow(1)

    private fun open(root: File): Pair<ProfileManager, LayoutPreferenceDataStore> {
        val context = mockk<Context>(relaxed = true) {
            every { filesDir } returns root
            every { applicationContext } returns this
        }
        val mutex = Mutex()
        val profiles = mockk<ProfileDataStore> {
            every { profileChanges } returns mutex
            every { activeProfileId } returns active
            val rows = listOf(
                UserProfile(1, "Primary", "#111111"),
                UserProfile(2, "Secondary", "#222222", usesPrimaryAddons = true))
            every { profilesList } returns flowOf(rows)
            every { startupProfiles } returns active.map { StartupProfiles(it, rows, false, false) }
            every { hasEverSelectedProfile } returns flowOf(true)
            every { rememberLastProfileEnabled } returns flowOf(false)
            every { startupSplashEnabled } returns flowOf(false)
        }
        val factory = ProfileDataStoreFactory(context)
        val manager = ProfileManager(profiles, factory, emptySet(), context, mockk(relaxed = true)) { mockk() }
        return manager to LayoutPreferenceDataStore(factory, manager)
    }

    @Test fun independentSettingsSurviveRestartAndAreOwnedByTheSelectedProfile() = runBlocking {
        withTimeout(20_000) {
            val original = temporary.newFolder()
            val (manager, layout) = open(original)
            val first = layout.navigationTabs.first()
            assertEquals(NavigationTabs(), first.tabs)
            layout.setLiveTvTab(first.owner, false)
            assertEquals(NavigationTabs(false, true), layout.navigationTabs.first().tabs)
            active.value = 2
            manager.activeProfileId.first { it == 2 }
            val second = layout.navigationTabs.first()
            assertEquals(NavigationTabs(), second.tabs)
            layout.setSportsTab(second.owner, false)
            layout.setSportsTab(first.owner, false) // stale screen callback after the switch
            assertEquals(NavigationTabs(true, false), layout.navigationTabs.first().tabs)
            val copy = temporary.newFolder()
            val restartedStores = copy.resolve("datastore").apply { mkdirs() }
            // Simulate reopening the committed primary files. Backups are maintained asynchronously.
            for (profileFile in listOf("layout_settings.preferences_pb", "layout_settings_p2.preferences_pb")) {
                original.resolve("datastore").resolve(profileFile).copyTo(restartedStores.resolve(profileFile))
            }
            val (restarted, reopened) = open(copy)
            restarted.activeProfileId.first { it == 2 }
            assertEquals(NavigationTabs(true, false), reopened.navigationTabs.first().tabs)
            active.value = 1
            restarted.activeProfileId.first { it == 1 }
            val restored = reopened.navigationTabs.first()
            assertEquals(NavigationTabs(false, true), restored.tabs)
            reopened.setLiveTvTab(restored.owner, true)
            assertEquals(NavigationTabs(), reopened.navigationTabs.first().tabs)
            assertFalse(shouldExcludePreferenceFromProfileSettingsSync("layout_settings", "kinno_live_tv_enabled"))
            assertFalse(shouldExcludePreferenceFromProfileSettingsSync("layout_settings", "kinno_sports_enabled"))
        }
    }
}
