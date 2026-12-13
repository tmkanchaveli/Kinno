package com.nuvio.tv.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.shouldExcludePreferenceFromProfileSettingsSync
import com.nuvio.tv.domain.model.HomeCustomizationPreferences
import com.nuvio.tv.domain.model.HomeLayout
import com.nuvio.tv.domain.model.ProfileHomeCustomization
import com.nuvio.tv.domain.model.UserProfile
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap

/** Real layout-store operations with isolated, atomic in-memory DataStores; no account or provider IO. */
class HomeCustomizationStoreTest {
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun homeLayoutEmitsOneCompleteSnapshotPerEditAndSwitchesOwnersWithIdenticalSettings() = runTest {
        val fixture = Fixture()
        val stored = mutablePreferencesOf(
            stringPreferencesKey("selected_layout") to HomeLayout.GRID.name,
            stringPreferencesKey("hero_catalog_key") to "old:movies",
            intPreferencesKey("poster_card_width_dp") to 150,
            intPreferencesKey("poster_card_height_dp") to 205,
        )
        val changes = mutableListOf<HomeLayoutPreferences>()
        backgroundScope.launch { fixture.layout.homeLayoutPreferences.toList(changes) }
        runCurrent()
        val defaults = changes.single()
        assertEquals(HomeLayout.MODERN, defaults.layout)
        assertNull(defaults.modernHeroFullScreenBackdropEnabled)
        fixture.memory(1).data.value = stored
        runCurrent()
        assertEquals(2, changes.size)
        val updated = changes.last()
        assertEquals(HomeLayout.GRID, updated.layout)
        assertEquals(listOf("old:movies"), updated.heroCatalogKeys)
        assertEquals(150, updated.posterCardWidthDp)
        assertEquals(205, updated.posterCardHeightDp)

        fixture.memory(2).data.value = stored
        fixture.active.value = 2
        runCurrent()
        assertEquals(listOf(defaults, updated, updated.copy(profileId = 2)), changes)
    }

    @Test fun cardDepthUsesTheSavedSwitchAndLeavesLegacyTuningForOtherClients() = runTest {
        val fixture = Fixture()
        val enabled = booleanPreferencesKey("card_depth_enabled")
        val legacyStrength = intPreferencesKey("card_depth_edge_strength")
        val legacyPosters = booleanPreferencesKey("card_depth_posters_enabled")
        val original = mutablePreferencesOf(enabled to true, legacyStrength to 0, legacyPosters to false)
        fixture.memory(1).data.value = original

        assertTrue(fixture.layout.cardDepthEnabled.first())
        fixture.layout.setCardDepthEnabled(false)
        assertFalse(fixture.layout.cardDepthEnabled.first())
        fixture.layout.setCardDepthEnabled(true)
        assertEquals(original, fixture.memory(1).data.value)
        fixture.active.value = 2
        assertFalse(fixture.layout.cardDepthEnabled.first())
    }

    @Test fun defaultsAreCapturedWithTheActiveProfileAndSurviveStoreRecreation() = runTest {
        val fixture = Fixture()
        assertEquals(ProfileHomeCustomization(1, HomeCustomizationPreferences()), fixture.layout.homeCustomization.first())
        val selected = HomeCustomizationPreferences(listOf("kinno_genres", "kinno_networks"), setOf("kinno_curated:trending_anime"),
            listOf(13, 213), setOf(2739), listOf(35, 28), setOf(99))
        assertTrue(fixture.layout.updateHomeCustomization(1) { selected })
        val reopened = LayoutPreferenceDataStore(fixture.factory, fixture.profiles)
        assertEquals(ProfileHomeCustomization(1, selected), reopened.homeCustomization.first())
    }

    @Test fun profilesInheritingPrimaryAddonsStillKeepIndependentKinnoPreferences() = runTest {
        val fixture = Fixture()
        assertTrue(fixture.layout.updateHomeCustomization(1) { it.copy(hiddenNetworks = setOf(213)) })
        fixture.active.value = 2 // Profile 2 deliberately usesPrimaryAddons=true.
        assertEquals(ProfileHomeCustomization(2, HomeCustomizationPreferences()), fixture.layout.homeCustomization.first())
        assertTrue(fixture.layout.updateHomeCustomization(2) { it.copy(hiddenGenres = setOf(35)) })
        assertEquals(setOf(35), fixture.layout.homeCustomization.first().preferences.hiddenGenres)
        fixture.active.value = 1
        val primary = fixture.layout.homeCustomization.first().preferences
        assertEquals(setOf(213), primary.hiddenNetworks)
        assertTrue(primary.hiddenGenres.isEmpty())
    }

    @Test fun concurrentTransformsAreAtomicAndDoNotLoseOtherFields() = runTest {
        val fixture = Fixture()
        fixture.layout.updateHomeCustomization(1) { it.copy(sectionOrder = listOf("kinno_genres")) }
        coroutineScope {
            (1..20).forEach { id -> launch {
                assertTrue(fixture.layout.updateHomeCustomization(1) { it.copy(hiddenNetworks = it.hiddenNetworks + id) })
            } }
        }
        val saved = fixture.layout.homeCustomization.first().preferences
        assertEquals((1..20).toSet(), saved.hiddenNetworks)
        assertEquals(listOf("kinno_genres"), saved.sectionOrder)
    }

    @Test fun staleDeletedOrMissingProfilesAreRejectedWithoutWriting() = runTest {
        val fixture = Fixture()
        fixture.active.value = 2
        var calls = 0
        assertFalse(fixture.layout.updateHomeCustomization(1) { calls++; it.copy(hiddenNetworks = setOf(213)) })
        fixture.deleted.add(2)
        assertFalse(fixture.layout.updateHomeCustomization(2) { calls++; it })
        fixture.deleted.clear()
        fixture.profileList.value = fixture.profileList.value.filterNot { it.id == 2 }
        assertFalse(fixture.layout.updateHomeCustomization(2) { calls++; it })
        assertEquals(0, calls)
        assertTrue(fixture.stores.values.all { it.data.value[customizationKey] == null })
    }

    @Test fun switchWhileEditIsQueuedRejectsTheCapturedProfileInsteadOfWritingTheNewOne() = runTest {
        val fixture = Fixture()
        fixture.memory(1).beforeUpdate = { fixture.active.value = 2 }
        var calls = 0
        assertFalse(fixture.layout.updateHomeCustomization(1) { calls++; it.copy(hiddenNetworks = setOf(213)) })
        assertEquals(0, calls)
        assertNull(fixture.memory(1).data.value[customizationKey])
        assertNull(fixture.memory(2).data.value[customizationKey])
    }

    @Test fun switchOrDeletionDuringTransformCannotCommitItsResult() = runTest {
        val fixture = Fixture()
        assertFalse(fixture.layout.updateHomeCustomization(1) {
            fixture.active.value = 2
            it.copy(hiddenGenres = setOf(35))
        })
        fixture.active.value = 1
        assertFalse(fixture.layout.updateHomeCustomization(1) {
            fixture.deleted.add(1)
            it.copy(hiddenGenres = setOf(35))
        })
        assertNull(fixture.memory(1).data.value[customizationKey])
    }

    @Test fun customizationAndResetDoNotChangeAddonCatalogPreferenceKeys() = runTest {
        val fixture = Fixture()
        val addonOrder = stringPreferencesKey("home_catalog_order_keys")
        val addonHidden = stringPreferencesKey("disabled_home_catalog_keys")
        fixture.memory(1).data.value = mutablePreferencesOf(addonOrder to "[\"addon:catalog\"]", addonHidden to "[\"addon:hidden\"]")
        fixture.layout.updateHomeCustomization(1) { it.copy(hiddenSections = setOf("kinno_networks")) }
        fixture.layout.updateHomeCustomization(1) { HomeCustomizationPreferences() }
        val saved = fixture.memory(1).data.value
        assertEquals("[\"addon:catalog\"]", saved[addonOrder])
        assertEquals("[\"addon:hidden\"]", saved[addonHidden])
        assertEquals(HomeCustomizationPreferences(), fixture.layout.homeCustomization.first().preferences)
    }

    @Test fun malformedMissingAndUnknownFieldsReopenSafeDefaultsWithoutLosingValidOrders() {
        listOf(null, "", "not json", "null", "[]", "x".repeat(65_537)).forEach {
            assertEquals(HomeCustomizationPreferences(), decodeHomeCustomization(it))
        }
        val decoded = decodeHomeCustomization("""{"networkOrder":[13,213,13],"hiddenGenres":[35],"futureProperty":true}""")
        assertEquals(listOf(13, 213), decoded.networkOrder)
        assertEquals(setOf(35), decoded.hiddenGenres)
        assertTrue(decoded.sectionOrder.isEmpty())
        assertEquals(HomeCustomizationPreferences(), decodeHomeCustomization("""{"sectionOrder":null,"hiddenSections":null,"networkOrder":null,"hiddenNetworks":null,"genreOrder":null,"hiddenGenres":null}"""))
    }

    @Test fun versionedKeyUsesExistingProfileSyncWhileAddonKeysKeepTheirSeparateContract() {
        assertFalse(shouldExcludePreferenceFromProfileSettingsSync("layout_settings", HOME_CUSTOMIZATION_KEY_NAME))
        listOf("home_catalog_order_keys", "disabled_home_catalog_keys", "custom_catalog_titles").forEach {
            assertTrue(shouldExcludePreferenceFromProfileSettingsSync("layout_settings", it))
        }
    }

    private class Fixture {
        val active = MutableStateFlow(1)
        val profileList = MutableStateFlow(listOf(UserProfile(1, "Primary", "#000000"),
            UserProfile(2, "Second", "#000000", usesPrimaryAddons = true)))
        val deleted = ConcurrentHashMap.newKeySet<Int>()
        val stores = ConcurrentHashMap<Int, MemoryPreferences>()
        fun memory(id: Int) = stores.computeIfAbsent(id) { MemoryPreferences() }
        val factory = mockk<ProfileDataStoreFactory> {
            every { get(any(), "layout_settings") } answers { memory(firstArg()) }
            every { isProfileDeleted(any()) } answers { firstArg<Int>() in deleted }
        }
        val profiles = mockk<ProfileManager> {
            every { activeProfileId } returns active
            every { profiles } returns profileList
        }
        val layout = LayoutPreferenceDataStore(factory, profiles)
    }

    private class MemoryPreferences : DataStore<Preferences> {
        override val data = MutableStateFlow<Preferences>(emptyPreferences())
        private val lock = Mutex()
        var beforeUpdate: (() -> Unit)? = null
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences = lock.withLock {
            beforeUpdate?.also { beforeUpdate = null }?.invoke()
            transform(data.value).also { data.value = it }
        }
    }

    private companion object { val customizationKey = stringPreferencesKey(HOME_CUSTOMIZATION_KEY_NAME) }
}
