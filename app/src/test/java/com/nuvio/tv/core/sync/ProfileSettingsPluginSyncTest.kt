package com.nuvio.tv.core.sync

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.TestPreferencesStore
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.PluginDataStore
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.data.local.ProfileStorageOwner
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.domain.model.UserProfile
import com.squareup.moshi.Moshi
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProfileSettingsPluginSyncTest {
    private val dispatcher = StandardTestDispatcher()
    private val services = mutableListOf<ProfileSettingsSyncService>()

    @Before
    fun setUp() {
        mockkStatic(Dispatchers::class)
        every { Dispatchers.IO } returns dispatcher
    }

    @After
    fun tearDown() {
        services.forEach { service ->
            val scope = ProfileSettingsSyncService::class.java.getDeclaredField("scope")
                .apply { isAccessible = true }.get(service) as CoroutineScope
            scope.cancel()
        }
        unmockkStatic(Dispatchers::class)
    }

    @Test
    fun `old settings layouts are ignored on import and omitted from export while fonts still sync`() = runTest(dispatcher) {
        val harness = harness()
        val font = stringPreferencesKey("selected_font")
        val oldLayout = stringPreferencesKey("settings_ui_style")
        val themeStore = harness.store(1, "theme_settings")
        themeStore.edit {
            it[font] = "INTER"
            it[oldLayout] = "CLASSIC"
        }
        val previous = ProfileSettingsCheckpoint.fingerprint(
            "selected_font=${encodedString("INTER")}|settings_ui_style=${encodedString("CLASSIC")}"
        )
        harness.store(1, ProfileSettingsCheckpoint.FEATURE).edit {
            it[stringPreferencesKey("account")] = "fixture-account"
            it[stringPreferencesKey("agreed_theme_settings")] = previous
        }
        harness.remote[1] = buildJsonObject {
            put("version", 1)
            put("features", buildJsonObject {
                put("theme_settings", buildJsonObject {
                    put(oldLayout.name, encodedString("HORIZON"))
                    put(font.name, encodedString("DM_SANS"))
                })
            })
        }

        harness.service.pullCurrentProfileFromRemote().getOrThrow()
        assertTrue(harness.pushes.isEmpty())
        assertEquals("DM_SANS", themeStore.value[font])
        assertFalse(oldLayout in themeStore.value)

        themeStore.edit {
            it[oldLayout] = "ZEN"
            it[font] = "INTER"
        }
        harness.service.pushCurrentProfileToRemote().getOrThrow()
        val uploaded = harness.remote.getValue(1).getValue("features").jsonObject.getValue("theme_settings").jsonObject
        assertFalse(oldLayout.name in uploaded)
        assertEquals(encodedString("INTER"), uploaded[font.name])
    }

    @Test
    fun `real offline font edit survives an older layout receipt`() = runTest(dispatcher) {
        val harness = harness()
        val theme = harness.store(1, "theme_settings")
        val font = stringPreferencesKey("selected_font")
        theme.edit {
            it[stringPreferencesKey("settings_ui_style")] = "ZEN"
            it[font] = "OPEN_SANS"
        }
        val oldHash = ProfileSettingsCheckpoint.fingerprint(
            "selected_font=${encodedString("INTER")}|settings_ui_style=${encodedString("ZEN")}"
        )
        harness.store(1, ProfileSettingsCheckpoint.FEATURE).edit {
            it[stringPreferencesKey("account")] = "fixture-account"
            it[stringPreferencesKey("agreed_theme_settings")] = oldHash
        }
        harness.remote[1] = settings(null, theme = "other device")

        harness.service.pullCurrentProfileFromRemote().getOrThrow()

        assertEquals("OPEN_SANS", theme.value[font])
        val uploaded = harness.remote.getValue(1).getValue("features").jsonObject.getValue("theme_settings").jsonObject
        assertEquals(setOf(font.name), uploaded.keys)
        assertEquals(encodedString("OPEN_SANS"), uploaded[font.name])
    }

    @Test
    fun `grouping uploads and restores after app data is cleared`() = runTest(dispatcher) {
        val harness = harness()
        harness.plugins.setGroupStreamsByRepository(true)
        harness.service.pushCurrentProfileToRemote().getOrThrow()
        harness.pluginStore(1).edit { it.clear() }
        harness.store(1, ProfileSettingsCheckpoint.FEATURE).edit { it.clear() }
        assertFalse(harness.plugins.groupStreamsByRepository.first())

        assertTrue(harness.service.pullCurrentProfileFromRemote().getOrThrow())

        assertTrue(harness.plugins.groupStreamsByRepository.first())
    }

    @Test
    fun `explicitly disabled grouping restores over an enabled local setting`() = runTest(dispatcher) {
        val harness = harness()
        harness.plugins.setGroupStreamsByRepository(true)
        harness.remote[1] = settings(grouping(false))

        harness.service.pullCurrentProfileFromRemote().getOrThrow()

        assertFalse(harness.plugins.groupStreamsByRepository.first())
    }

    @Test
    fun `plugin repository and scraper state is excluded from uploads and preserved on restore`() = runTest(dispatcher) {
        val harness = harness()
        val localState = mapOf(
            "repositories" to "local repositories",
            "scrapers" to "local scrapers",
            "scraper_settings" to "local scraper settings",
            "future_plugin_setting" to "local future value"
        )
        harness.pluginStore(1).edit { prefs ->
            localState.forEach { (key, value) -> prefs[stringPreferencesKey(key)] = value }
            prefs[booleanPreferencesKey("plugins_enabled")] = false
        }
        harness.plugins.setGroupStreamsByRepository(true)
        harness.service.pushCurrentProfileToRemote().getOrThrow()
        val uploaded = harness.remote.getValue(1).getValue("features").jsonObject
            .getValue(PluginDataStore.FEATURE).jsonObject
        assertEquals(setOf(PluginDataStore.GROUP_STREAMS_BY_REPOSITORY), uploaded.keys)
        harness.remote[1] = settings(buildJsonObject {
            put(PluginDataStore.GROUP_STREAMS_BY_REPOSITORY, encodedBoolean(false))
            put("repositories", encodedString("remote repositories"))
            put("scrapers", encodedString("remote scrapers"))
            put("scraper_settings", encodedString("remote scraper settings"))
            put("future_plugin_setting", encodedString("remote future value"))
            put("plugins_enabled", encodedBoolean(true))
        })

        harness.service.pullCurrentProfileFromRemote().getOrThrow()

        assertFalse(harness.plugins.groupStreamsByRepository.first())
        assertFalse(harness.plugins.pluginsEnabled.first())
        localState.forEach { (key, value) ->
            assertEquals(value, harness.pluginStore(1).value[stringPreferencesKey(key)])
        }
    }

    @Test
    fun `older cloud settings without grouping preserve the local choice`() = runTest(dispatcher) {
        val harness = harness()
        harness.plugins.setGroupStreamsByRepository(true)

        listOf(settings(null), settings(JsonObject(emptyMap()))).forEach { oldSettings ->
            harness.remote[1] = oldSettings
            harness.service.pullCurrentProfileFromRemote().getOrThrow()
            assertTrue(harness.plugins.groupStreamsByRepository.first())
        }
    }

    @Test
    fun `malformed remote grouping does not replace a valid boolean`() = runTest(dispatcher) {
        val harness = harness()
        harness.plugins.setGroupStreamsByRepository(true)
        val invalidValues = listOf(
            encodedString("false"),
            buildJsonObject {
                put("type", "boolean")
                put("value", "invalid")
            },
            buildJsonObject {
                put("type", "boolean")
                put("value", JsonArray(emptyList()))
            }
        )

        invalidValues.forEach { invalid ->
            harness.remote[1] = settings(buildJsonObject {
                put(PluginDataStore.GROUP_STREAMS_BY_REPOSITORY, invalid)
            })
            harness.service.pullCurrentProfileFromRemote().getOrThrow()
            assertTrue(harness.plugins.groupStreamsByRepository.first())
        }
    }

    @Test
    fun `changing grouping automatically syncs and local plugin changes do not`() = runTest(dispatcher) {
        val harness = harness(authenticated = true)
        runCurrent()

        harness.pluginStore(1).edit { prefs ->
            prefs[stringPreferencesKey("repositories")] = "local repositories"
        }
        advanceTimeBy(2_000)
        runCurrent()
        assertTrue(harness.pushes.isEmpty())

        harness.plugins.setGroupStreamsByRepository(true)
        runCurrent()
        advanceTimeBy(2_000)
        runCurrent()

        assertEquals(listOf(1), harness.pushes)
        val remoteGrouping = harness.remote.getValue(1).getValue("features").jsonObject
            .getValue(PluginDataStore.FEATURE).jsonObject
            .getValue(PluginDataStore.GROUP_STREAMS_BY_REPOSITORY).jsonObject
        assertEquals("true", remoteGrouping.getValue("value").jsonPrimitive.content)
    }

    @Test
    fun `restoring grouping does not echo a push back to the cloud`() = runTest(dispatcher) {
        val harness = harness(authenticated = true)
        runCurrent()
        harness.remote[1] = settings(grouping(true))

        harness.service.pullCurrentProfileFromRemote().getOrThrow()
        runCurrent()
        advanceTimeBy(2_000)
        runCurrent()

        assertTrue(harness.plugins.groupStreamsByRepository.first())
        assertTrue(harness.pushes.isEmpty())
    }

    @Test
    fun `independent profiles restore their own grouping without altering the primary profile`() = runTest(dispatcher) {
        val harness = harness(profileId = 2)
        harness.remote[1] = settings(grouping(true))
        harness.remote[2] = settings(grouping(true))

        harness.service.pullCurrentProfileFromRemote().getOrThrow()

        assertTrue(harness.plugins.groupStreamsByRepository.first())
        assertEquals(listOf(2), harness.pulls)
        assertTrue(harness.pluginStore(1).value.asMap().isEmpty())
        harness.plugins.setGroupStreamsByRepository(false)
        harness.service.pushCurrentProfileToRemote().getOrThrow()
        assertEquals(listOf(2), harness.pushes)
        assertEquals(settings(grouping(true)), harness.remote[1])
    }

    @Test
    fun `shared profiles restore primary grouping even without their own cloud settings`() = runTest(dispatcher) {
        val harness = harness(profileId = 3)
        harness.remote[1] = settings(grouping(true))

        assertTrue(harness.service.pullCurrentProfileFromRemote().getOrThrow())

        assertTrue(harness.plugins.groupStreamsByRepository.first())
        assertEquals(listOf(1, 3), harness.pulls)
        assertTrue(harness.pluginStore(3).value.asMap().isEmpty())
        harness.plugins.setGroupStreamsByRepository(false)
        assertTrue(harness.plugins.groupStreamsByRepository.first())
    }

    @Test
    fun `shared profile settings never overwrite the primary grouping or other primary settings`() = runTest(dispatcher) {
        val harness = harness(profileId = 3, authenticated = true)
        harness.remote[1] = settings(grouping(true), theme = "cloud primary theme")
        harness.remote[3] = settings(grouping(false))
        val primaryTheme = harness.store(1, "theme_settings")
        primaryTheme.edit { it[stringPreferencesKey("theme")] = "primary theme" }
        runCurrent()

        harness.service.pullCurrentProfileFromRemote().getOrThrow()
        runCurrent()
        advanceTimeBy(2_000)
        runCurrent()

        assertTrue(harness.plugins.groupStreamsByRepository.first())
        assertEquals(false, harness.pluginStore(3).value[booleanPreferencesKey(PluginDataStore.GROUP_STREAMS_BY_REPOSITORY)])
        assertEquals("primary theme", primaryTheme.value[stringPreferencesKey("theme")])
        assertTrue(harness.pushes.isEmpty())
    }

    @Test
    fun `switching profiles does not push the newly active profile's local settings`() = runTest(dispatcher) {
        val harness = harness(authenticated = true)
        harness.store(2, "theme_settings").edit { it[stringPreferencesKey("theme")] = "stale local theme" }
        harness.remote[2] = settings(null, theme = "cloud theme")
        runCurrent()

        harness.activeProfileId.value = 2
        runCurrent()
        advanceTimeBy(2_000)
        runCurrent()

        assertTrue(harness.pushes.isEmpty())
        assertEquals(settings(null, theme = "cloud theme"), harness.remote[2])
    }

    @Test
    fun `a change made right before switching profiles is pushed for its own profile`() = runTest(dispatcher) {
        val harness = harness(authenticated = true)
        harness.store(2, "theme_settings").edit { it[stringPreferencesKey("theme")] = "secondary theme" }
        runCurrent()

        harness.store(1, "theme_settings").edit { it[stringPreferencesKey("theme")] = "new primary theme" }
        runCurrent()
        advanceTimeBy(500)
        harness.activeProfileId.value = 2
        runCurrent()
        advanceTimeBy(2_000)
        runCurrent()

        assertEquals(listOf(1), harness.pushes)
        val remoteTheme = harness.remote.getValue(1).getValue("features").jsonObject
            .getValue("theme_settings").jsonObject
            .getValue("theme").jsonObject
        assertEquals("new primary theme", remoteTheme.getValue("value").jsonPrimitive.content)
        assertTrue(harness.remote[2] == null)
    }

    @Test fun unconfirmedCloudSlotCannotUploadPullOrCopySetup() = runTest(dispatcher) {
        val harness = harness(profileId = 2, authenticated = true, unconfirmedId = 2)
        assertTrue(harness.service.pushCurrentProfileToRemote().isFailure)
        assertTrue(harness.service.pullCurrentProfileFromRemote().isFailure)
        assertTrue(harness.service.copyProfileSetup(1, 2, copyProviderCredentials = true).isFailure)
        assertTrue(harness.pulls.isEmpty())
        assertTrue(harness.pushes.isEmpty())
    }

    @Test fun offlineUploadSurvivesServiceRestartAndMergesUntouchedCloudGroups() = runTest(dispatcher) {
        val stores = mutableMapOf<Pair<Int, String>, TestPreferencesStore>()
        val first = harness(stores = stores)
        val theme = stringPreferencesKey("theme")
        first.remote[1] = settings(grouping(false), theme = "old")
        first.service.pullCurrentProfileFromRemote().getOrThrow()
        first.store(1, "theme_settings").edit { it[theme] = "offline edit" }
        first.network.beforeResponse = { throw java.io.IOException("fixture unavailable") }
        assertTrue(first.service.pushCurrentProfileToRemote().isFailure)
        val restarted = harness(stores = stores)
        restarted.remote[1] = settings(grouping(true), theme = "stale")
        restarted.service.pullCurrentProfileFromRemote().getOrThrow()
        assertEquals("offline edit", restarted.store(1, "theme_settings").value[theme])
        assertTrue(restarted.plugins.groupStreamsByRepository.first())
        assertEquals(listOf(1), restarted.pushes)
        restarted.service.pullCurrentProfileFromRemote().getOrThrow()
        assertEquals(listOf(1), restarted.pushes)
    }

    @Test fun lateResponseCannotReplaceAnEditedFeatureOrAChangedAccountOrSlot() = runTest(dispatcher) {
        val theme = stringPreferencesKey("theme")
        for (change in listOf("edit", "account", "slot")) {
            val h = harness()
            h.remote[1] = settings(null, theme = "remote")
            h.network.beforeResponse = {
                when (change) {
                    "edit" -> h.store(1,"theme_settings").edit { it[theme] = "newer local" }
                    "account" -> h.session.value = AuthState.FullAccount("different-account", "")
                    "slot" -> h.generations[1] = 1L
                }
            }
            val result = h.service.pullCurrentProfileFromRemote()
            if (change == "edit") {
                assertTrue(result.isSuccess)
                assertEquals("newer local", h.store(1,"theme_settings").value[theme])
            } else {
                assertTrue(result.isFailure)
                assertFalse(theme in h.store(1,"theme_settings").value)
            }
        }
    }

    @Test fun debouncedUploadKeepsIndependentChangesFromAnotherDevice() = runTest(dispatcher) {
        val h = harness(authenticated = true)
        val theme = stringPreferencesKey("theme")
        h.remote[1] = settings(grouping(false), theme = "common")
        h.service.pullCurrentProfileFromRemote().getOrThrow()
        runCurrent()
        h.remote[1] = settings(grouping(true), theme = "common")
        h.store(1, "theme_settings").edit { it[theme] = "new local" }
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(listOf(1), h.pushes)
        assertTrue(h.plugins.groupStreamsByRepository.first())
        assertEquals("new local", h.store(1, "theme_settings").value[theme])
    }

    @Test fun successfulUploadAcknowledgesOnlyTheValuesThatWereSent() = runTest(dispatcher) {
        val h = harness()
        val theme = stringPreferencesKey("theme")
        h.store(1,"theme_settings").edit { it[theme] = "first" }
        h.network.beforeResponse = { name ->
            if (name == "sync_push_profile_settings_blob") h.store(1,"theme_settings").edit { it[theme] = "second" }
        }
        h.service.pushCurrentProfileToRemote().getOrThrow()
        h.network.beforeResponse = null
        h.service.pullCurrentProfileFromRemote().getOrThrow()
        assertEquals("second", h.store(1,"theme_settings").value[theme])
        assertEquals(2, h.pushes.size)
        val saved = h.remote.getValue(1).getValue("features").jsonObject
            .getValue("theme_settings").jsonObject.getValue("theme").jsonObject.getValue("value").jsonPrimitive.content
        assertEquals("second", saved)
    }

    private fun harness(
        profileId: Int = 1, authenticated: Boolean = false, unconfirmedId: Int? = null,
        stores: MutableMap<Pair<Int, String>, TestPreferencesStore> = mutableMapOf()
    ): Harness {
        val factory = mockk<ProfileDataStoreFactory>()
        every { factory.get(any(), any()) } answers {
            stores.getOrPut(firstArg<Int>() to secondArg<String>()) { TestPreferencesStore() }
        }
        every { factory.corruptedFileNames } returns mutableSetOf()
        val activeProfileId = MutableStateFlow(profileId)
        val profiles = MutableStateFlow(listOf(
            UserProfile(1, "Primary", "#000000"),
            UserProfile(2, "Independent", "#000000"),
            UserProfile(3, "Shared", "#000000", usesPrimaryPlugins = true)
        ))
        val profileManager = mockk<ProfileManager>()
        coEvery { profileManager.isUnconfirmedRemoteSlot(any()) } answers { firstArg<Int>() == unconfirmedId }
        val generations = mutableMapOf<Int, Long>()
        every { profileManager.storageOwner(any()) } answers {
            val id = firstArg<Int>()
            ProfileStorageOwner(id, 0, generations[id] ?: 0)
        }
        coEvery { profileManager.withCurrentStorageOwner<Any?>(any(), any()) } coAnswers {
            val owner = firstArg<ProfileStorageOwner>()
            if (profileManager.storageOwner(owner.profileId) == owner) secondArg<suspend () -> Any?>()() else null
        }
        every { factory.isCurrentStorageOwner(any()) } answers {
            val owner = firstArg<ProfileStorageOwner>()
            profileManager.storageOwner(owner.profileId) == owner
        }
        every { profileManager.activeProfileId } returns activeProfileId
        every { profileManager.profiles } returns profiles
        every { profileManager.activeProfile } answers { profiles.value.first { it.id == activeProfileId.value } }
        val authManager = mockk<AuthManager>(relaxed = true)
        val session = MutableStateFlow<AuthState>(AuthState.FullAccount("fixture-account", ""))
        every { authManager.authState } returns session
        every { authManager.currentUserId } answers { (session.value as? AuthState.FullAccount)?.userId }
        every { authManager.isAuthenticated } returns authenticated
        val identity = mockk<SyncClientIdentity>()
        every { identity.currentClientId() } returns "nuvio-tv-plugin-sync-test"
        val remote = mutableMapOf<Int, JsonObject>()
        val pulls = mutableListOf<Int>()
        val pushes = mutableListOf<Int>()
        val network = Network()
        coEvery { authManager.accountRpc(any(), any(), any()) } coAnswers {
            val params = thirdArg<JsonObject>()
            network.beforeResponse?.invoke(secondArg())
            val requestedProfile = params.getValue("p_profile_id").jsonPrimitive.int
            val response = when (secondArg<String>()) {
                "sync_push_profile_settings_blob" -> {
                    pushes += requestedProfile
                    remote[requestedProfile] = params.getValue("p_settings_json").jsonObject
                    ""
                }
                "sync_pull_profile_settings_blob" -> {
                    pulls += requestedProfile
                    val blob = remote[requestedProfile]
                    JsonArray(if (blob == null) emptyList() else listOf(buildJsonObject {
                        put("profile_id", requestedProfile)
                        put("settings_json", blob)
                    })).toString()
                }
                else -> error("Unexpected RPC")
            }
            response
        }
        val service = ProfileSettingsSyncService(
            authManager, profileManager, factory, identity,
            mockk(relaxed = true), mockk(relaxed = true)
        )
        services += service
        val plugins = PluginDataStore(mockk(relaxed = true), Moshi.Builder().build(), factory, profileManager)
        return Harness(service, plugins, factory, activeProfileId, remote, pulls, pushes, network, generations, session)
    }

    private fun grouping(enabled: Boolean) = buildJsonObject {
        put(PluginDataStore.GROUP_STREAMS_BY_REPOSITORY, encodedBoolean(enabled))
    }

    private fun encodedBoolean(value: Boolean) = buildJsonObject {
        put("type", "boolean")
        put("value", value)
    }

    private fun encodedString(value: String) = buildJsonObject {
        put("type", "string")
        put("value", value)
    }

    private fun settings(pluginSettings: JsonObject?, theme: String? = null) = buildJsonObject {
        put("version", 1)
        put("features", buildJsonObject {
            if (pluginSettings != null) put(PluginDataStore.FEATURE, pluginSettings)
            if (theme != null) put("theme_settings", buildJsonObject {
                put("theme", encodedString(theme))
            })
        })
    }

    private class Network { var beforeResponse: (suspend (String) -> Unit)? = null }

    private data class Harness(
        val service: ProfileSettingsSyncService,
        val plugins: PluginDataStore,
        val factory: ProfileDataStoreFactory,
        val activeProfileId: MutableStateFlow<Int>,
        val remote: MutableMap<Int, JsonObject>,
        val pulls: MutableList<Int>,
        val pushes: MutableList<Int>,
        val network: Network,
        val generations: MutableMap<Int, Long>,
        val session: MutableStateFlow<AuthState>
    ) {
        fun store(profileId: Int, feature: String) = factory.get(profileId, feature) as TestPreferencesStore
        fun pluginStore(profileId: Int) = store(profileId, PluginDataStore.FEATURE)
    }
}
