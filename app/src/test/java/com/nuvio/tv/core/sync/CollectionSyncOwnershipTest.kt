package com.nuvio.tv.core.sync

import android.content.Context
import com.nuvio.tv.data.local.AddonPreferences
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.repository.AddonRepositoryImpl
import com.nuvio.tv.domain.model.UserProfile
import androidx.datastore.preferences.core.edit
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.CollectionsDataStore
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.data.local.ProfileStorageOwner
import com.nuvio.tv.domain.model.Collection
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.ConcurrentHashMap

class CollectionSyncOwnershipTest {
    @get:Rule val directory = TemporaryFolder()
    private val selected = MutableStateFlow(1)
    @Volatile private var account: String? = "first-account"
    private val auth = mockk<AuthManager>()
    private lateinit var profiles: ProfileManager
    private lateinit var store: CollectionsDataStore
    private lateinit var factory: ProfileDataStoreFactory
    private lateinit var sync: CollectionSyncService

    @Before fun setup() {
        val context = mockk<Context>(relaxed = true) {
            every { applicationContext } returns this
            every { filesDir } answers { directory.root }
        }
        factory = ProfileDataStoreFactory(context)
        profiles = mockk<ProfileManager> {
            every { activeProfileId } returns selected
            every { storageOwner(any()) } answers { factory.storageOwner(firstArg()) }
            coEvery { isUnconfirmedRemoteSlot(any()) } returns false
            coEvery { withCurrentStorageOwner<Any?>(any(), any()) } coAnswers {
                if (factory.isCurrentStorageOwner(firstArg<ProfileStorageOwner>())) secondArg<suspend () -> Any?>()() else null
            }
        }
        every { profiles.profiles } returns MutableStateFlow(listOf(
            UserProfile(id = 1, name = "First", avatarColorHex = "#111111"),
            UserProfile(id = 2, name = "Second", avatarColorHex = "#222222", usesPrimaryAddons = true)
        ))
        every { auth.currentUserId } answers { account }
        store = CollectionsDataStore(context, factory, profiles)
        sync = CollectionSyncService(auth, store, profiles, mockk(relaxed = true))
    }

    private suspend fun delayedPull(whilePending: suspend () -> Unit): Boolean = kotlinx.coroutines.coroutineScope {
        val started = CompletableDeferred<Unit>()
        val continuePull = CompletableDeferred<Unit>()
        coEvery { auth.accountRpc("first-account", "sync_pull_collections", any<JsonObject>()) } coAnswers {
            assertEquals(1, thirdArg<JsonObject>().getValue("p_profile_id").jsonPrimitive.int)
            started.complete(Unit)
            continuePull.await()
            val json = store.exportToJson(listOf(Collection("remote", "Remote")))
            """[{"profile_id":1,"collections_json":$json}]"""
        }
        val owner = sync.captureOwner()
        val pull = async { sync.pullFromRemote(owner).getOrThrow() }
        started.await()
        try { whilePending() } finally { continuePull.complete(Unit) }
        pull.await()
    }

    @Test fun delayedPullCommitsOnlyToItsOriginalInactiveProfile() = runBlocking {
        withTimeout(10_000) {
            store.editLocal(2, null) { listOf(Collection("second", "Second")) }
            assertTrue(delayedPull { selected.value = 2 })
            assertEquals("remote", store.getCurrentCollections(1).single().id)
            assertEquals("second", store.getCurrentCollections(2).single().id)
        }
    }

    @Test fun switchingAccountOrEditingWhileThePullIsPendingDiscardsItsResponse() = runBlocking {
        withTimeout(10_000) {
            assertFalse(delayedPull { account = "other-account" })
            assertTrue(store.getCurrentCollections(1).isEmpty())
            account = "first-account"
            assertFalse(delayedPull { store.editLocal(1, account) { listOf(Collection("new", "New local")) } })
            assertEquals("new", store.getCurrentCollections(1).single().id)
        }
    }

    @Test fun pendingPushesForDifferentProfilesUseTheirOwnPayloadsAfterSwitching() = runBlocking {
        withTimeout(10_000) {
            val sent = ConcurrentHashMap<Int, String>()
            coEvery { auth.accountRpc("first-account", "sync_push_collections", any<JsonObject>()) } coAnswers {
                val params = thirdArg<JsonObject>()
                sent[params.getValue("p_profile_id").jsonPrimitive.int] = params.getValue("p_collections_json")
                    .jsonArray.single().jsonObject.getValue("id").jsonPrimitive.content
                "[]"
            }
            store.editLocal(1, account) { listOf(Collection("one", "One")) }
            store.editLocal(2, account) { listOf(Collection("two", "Two")) }
            val first = requireNotNull(sync.triggerPush(sync.captureOwner()))
            selected.value = 2
            val second = requireNotNull(sync.triggerPush(sync.captureOwner()))
            joinAll(first, second)
            assertEquals(mapOf(1 to "one", 2 to "two"), sent.toMap())
        }
    }

    @Test fun anExplicitEmptyRowClearsExistingCollectionsButAbsentAndMalformedRowsPreserveThem() = runBlocking {
        val owner = sync.captureOwner()
        // Pre-upgrade stores contain just this JSON key, without sync metadata.
        val key = androidx.datastore.preferences.core.stringPreferencesKey("collections_json")
        factory.get(1, "collections").edit { it[key] = store.exportToJson(listOf(Collection("old", "Old"))) }
        for (reply in listOf("[]", """[{"profile_id":1}]""", """[{"collections_json":[]}]""",
            """[{"profile_id":2,"collections_json":[]}]""", """[{"profile_id":1,"collections_json":{}}]""",
            """[{"profile_id":1,"collections_json":[{}]}]""")) {
            coEvery { auth.accountRpc("first-account", "sync_pull_collections", any<JsonObject>()) } returns reply
            assertFalse(sync.pullFromRemote(owner).getOrThrow())
            assertEquals("old", store.getCurrentCollections(1).single().id)
        }
        coEvery { auth.accountRpc("first-account", "sync_pull_collections", any<JsonObject>()) } returns
            """[{"profile_id":1,"collections_json":[]}]"""
        assertTrue(sync.pullFromRemote(owner).getOrThrow())
        assertTrue(store.getCurrentCollections(1).isEmpty())
        assertNull(store.syncSnapshot(1).pendingAccount)
    }

    @Test fun aFailedUploadSurvivesRestartAndRetriesTheLocalEditBeforePullingOlderServerData() = runBlocking {
        val owner = sync.captureOwner()
        coEvery { auth.accountRpc("first-account", "sync_push_collections", any<JsonObject>()) } throws java.io.IOException()
        coEvery { auth.refreshSessionIfJwtExpired(any()) } returns false
        sync.editLocal(owner) { listOf(Collection("new", "Edited offline")) }
        requireNotNull(sync.triggerPush(owner)).join()
        assertEquals("first-account", store.syncSnapshot(1).pendingAccount)

        val restartedFiles = directory.newFolder()
        directory.root.resolve("datastore").copyRecursively(restartedFiles.resolve("datastore"))
        val context = mockk<Context>(relaxed = true) {
            every { applicationContext } returns this
            every { filesDir } returns restartedFiles
        }
        val reopened = CollectionsDataStore(context, ProfileDataStoreFactory(context), profiles)
        val restarted = CollectionSyncService(auth, reopened, profiles, mockk(relaxed = true))
        var uploaded = ""
        coEvery { auth.accountRpc("first-account", "sync_push_collections", any<JsonObject>()) } coAnswers {
            uploaded = thirdArg<JsonObject>().getValue("p_collections_json").jsonArray.single()
                .jsonObject.getValue("id").jsonPrimitive.content
            "[]"
        }
        assertFalse(restarted.pullFromRemote(owner).getOrThrow())
        assertEquals("new", uploaded)
        assertEquals("new", reopened.getCurrentCollections(1).single().id)
        assertNull(reopened.syncSnapshot(1).pendingAccount)
        io.mockk.coVerify(exactly = 0) { auth.accountRpc(any(), "sync_pull_collections", any<JsonObject>()) }
    }

    @Test fun ackForAnEarlierUploadDoesNotEraseANewerDeletion() = runBlocking {
        withTimeout(10_000) {
            val owner = sync.captureOwner()
            val uploading = CompletableDeferred<Unit>()
            val finishUpload = CompletableDeferred<Unit>()
            val sizes = mutableListOf<Int>()
            coEvery { auth.accountRpc("first-account", "sync_push_collections", any<JsonObject>()) } coAnswers {
                sizes += thirdArg<JsonObject>().getValue("p_collections_json").jsonArray.size
                uploading.complete(Unit)
                finishUpload.await()
                "[]"
            }
            store.editLocal(1, account) { listOf(Collection("old", "Old")) }
            val first = async { sync.pullFromRemote(owner).getOrThrow() }
            uploading.await()
            store.editLocal(1, account) { emptyList() }
            finishUpload.complete(Unit)
            first.await()
            assertEquals("first-account", store.syncSnapshot(1).pendingAccount)
            assertTrue(sync.flushPending(owner))
            assertTrue(sync.flushPending(owner))
            assertEquals(listOf(1, 0), sizes)
            assertNull(store.syncSnapshot(1).pendingAccount)
        }
    }

    @Test fun catalogPushReadsTheOriginalOwnersCollectionsAndLayoutWhenFocusSwitchesMidRequest() = runBlocking {
        withTimeout(10_000) {
            val addonPrefs = AddonPreferences(factory, profiles)
            val addonRepo = mockk<AddonRepositoryImpl>()
            val layout = LayoutPreferenceDataStore(factory, profiles)
            val home = HomeCatalogSettingsSyncService(addonPrefs, auth, layout, profiles, addonRepo, store, mockk(relaxed = true))
            val reading = CompletableDeferred<Unit>()
            val finishRead = CompletableDeferred<Unit>()
            val addonUrls = androidx.datastore.preferences.core.stringPreferencesKey("installed_addon_urls_ordered")
            factory.get(1, "addon_preferences").edit { it[addonUrls] = """["https://first.invalid"]""" }
            factory.get(2, "addon_preferences").edit { it[addonUrls] = """["https://second.invalid"]""" }
            assertEquals(listOf("https://first.invalid"), addonPrefs.enabledCatalogUrls(2)) // Uses primary add-ons only.
            coEvery { addonRepo.catalogManifests(listOf("https://first.invalid")) } coAnswers {
                reading.complete(Unit)
                finishRead.await()
                emptyList()
            }
            coEvery { auth.accountRpc("first-account", "sync_pull_home_catalog_settings", any<JsonObject>()) } returns
                """[{"profile_id":1,"settings_json":{"other_platform_flag":true}}]"""
            var sent: JsonObject? = null
            coEvery { auth.accountRpc("first-account", "sync_push_home_catalog_settings", any<JsonObject>()) } coAnswers {
                sent = thirdArg()
                "[]"
            }
            store.editLocal(1, null) { listOf(Collection("one", "One")) }
            store.editLocal(2, null) { listOf(Collection("two", "Two")) }
            layout.setHideUnreleasedContent(true, 1)
            layout.setHideUnreleasedContent(false, 2)
            val owner = home.captureOwner()
            val push = async { home.pushToRemote(owner).getOrThrow() }
            reading.await()
            selected.value = 2
            finishRead.complete(Unit)
            push.await()
            assertEquals(1, sent!!.getValue("p_profile_id").jsonPrimitive.int)
            val payload = sent!!.getValue("p_settings_json").jsonObject
            assertEquals("one", payload.getValue("items").jsonArray.single().jsonObject.getValue("collection_id").jsonPrimitive.content)
            assertEquals("true", payload.getValue("hide_unreleased_content").jsonPrimitive.content)
            assertEquals("true", payload.getValue("other_platform_flag").jsonPrimitive.content)
        }
    }

    @Test fun catalogPullKeepsItsProfileAndDiscardsAResponseAfterAnAccountChange() = runBlocking {
        withTimeout(10_000) {
            val layout = LayoutPreferenceDataStore(factory, profiles)
            val home = HomeCatalogSettingsSyncService(AddonPreferences(factory, profiles), auth, layout, profiles,
                mockk(relaxed = true), store, mockk(relaxed = true))
            suspend fun pullDuring(id: String, change: () -> Unit): Boolean = kotlinx.coroutines.coroutineScope {
                selected.value = 1
                val arrived = CompletableDeferred<Unit>()
                val reply = CompletableDeferred<Unit>()
                val owner = home.captureOwner()
                coEvery { auth.accountRpc("first-account", "sync_pull_home_catalog_settings", any<JsonObject>()) } coAnswers {
                    arrived.complete(Unit)
                    reply.await()
                    """[{"profile_id":1,"settings_json":{"items":[{"addon_id":"test","type":"movie","catalog_id":"$id"}]}}]"""
                }
                val operation = async { home.pullFromRemote(owner).getOrThrow() }
                arrived.await()
                change()
                reply.complete(Unit)
                operation.await()
            }
            assertTrue(pullDuring("first") { selected.value = 2 })
            val saved = layout.getHomeCatalogSettingsState(1)
            assertEquals(listOf(homeCatalogKey("test", "movie", "first")), saved.orderKeys)
            assertTrue(layout.getHomeCatalogSettingsState(2).orderKeys.isEmpty())
            assertFalse(pullDuring("late") { account = "other-account" })
            assertEquals(saved, layout.getHomeCatalogSettingsState(1))
        }
    }
}
