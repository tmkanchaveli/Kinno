package com.nuvio.tv.core.profile

import android.content.Context
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.data.local.ProfileSyncSnapshot
import com.nuvio.tv.data.local.ProfileSlotConflict
import kotlinx.coroutines.sync.Mutex
import com.nuvio.tv.data.local.ProfileDataStore
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.data.local.ProfileStorageOwner
import com.nuvio.tv.data.local.StartupProfiles
import com.nuvio.tv.domain.model.UserProfile
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ProfileManagerRemovedProfileDataTest {

    private var pending = emptySet<Int>()
    private var confirmed = setOf(1, 2, 3)
    private var serverIds = emptyMap<Int, String>()
    private var owner = "owner"
    private lateinit var tempDir: File
    private lateinit var factory: ProfileDataStoreFactory
    private lateinit var credentialStore: ProfileScopedCredentialStore
    private lateinit var manager: ProfileManager
    private lateinit var profileDataStore: ProfileDataStore
    private val profileMutex = Mutex()
    private val storedProfiles = MutableStateFlow(listOf(profile(1), profile(2), profile(3)))

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("profile_manager_test").toFile()
        val context = mockk<Context>(relaxed = true) {
            every { filesDir } returns tempDir
        }
        profileDataStore = mockk(relaxed = true) {
            every { profileChanges } returns profileMutex
            every { profilesList } returns storedProfiles
            every { startupProfiles } returns storedProfiles.map { StartupProfiles(1, it, false, true) }
            every { activeProfileId } returns flowOf(1)
            every { hasEverSelectedProfile } returns flowOf(true)
            every { rememberLastProfileEnabled } returns flowOf(false)
            every { startupSplashEnabled } returns flowOf(true)
        }
        coEvery { profileDataStore.syncSnapshot("owner") } answers {
            ProfileSyncSnapshot(storedProfiles.value, pending, confirmed, serverIds = serverIds)
        }
        coEvery { profileDataStore.recordConflicts("owner", any(), any(), any()) } answers { arg<Set<Int>>(3) }
        coEvery { profileDataStore.replaceRemoteProfiles(any(), any(), any(), any()) } answers {
            storedProfiles.value = arg<ProfileSyncSnapshot>(1).profiles
        }
        coEvery { profileDataStore.deleteProfile(any(), any()) } answers {
            storedProfiles.value = storedProfiles.value.filterNot { it.id == firstArg<Int>() }
        }
        factory = mockk(relaxed = true)
        credentialStore = mockk(relaxed = true)
        val auth = mockk<AuthManager> { every { currentUserId } answers { owner } }
        manager = ProfileManager(profileDataStore, factory, setOf(credentialStore), context, mockk(relaxed = true)) { auth }
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun `first UI subscriber receives the persisted startup profile and shares the decoded list`() = runBlocking {
        withTimeout(5_000) { manager.profiles.first { it == storedProfiles.value } }
        assertEquals(StartupProfiles(1, storedProfiles.value, false, true), manager.startupProfiles.value)
        verify(exactly = 0) { profileDataStore.profilesList }
    }

    @Test
    fun `queued Home write revalidates its slot after deletion and holds it through persistence`() = runTest {
        val captured = ProfileStorageOwner(1, 0L, 0L)
        var valid = true
        every { factory.isCurrentStorageOwner(captured) } answers { valid }
        var writes = 0
        profileMutex.lock()
        val queued = async(start = CoroutineStart.UNDISPATCHED) {
            manager.withActiveStorageOwner(captured) { writes++ }
        }
        valid = false
        profileMutex.unlock()
        queued.await()
        assertEquals(0, writes)

        valid = true
        val resume = CompletableDeferred<Unit>()
        val inProgress = async(start = CoroutineStart.UNDISPATCHED) {
            manager.withActiveStorageOwner(captured) {
                resume.await()
                writes++
            }
        }
        val deletionCouldEnter = profileMutex.tryLock()
        if (deletionCouldEnter) profileMutex.unlock()
        resume.complete(Unit)
        inProgress.await()
        assertFalse(deletionCouldEnter)
        assertEquals(1, writes)
    }

    @Test
    fun `profiles removed on another device lose their local data`() = runTest {
        val removed = profileFiles(2)
        val kept = profileFiles(3) + file("datastore/library_preferences.preferences_pb")

        manager.reconcileProfiles("owner", listOf(profile(1), profile(3)))

        removed.forEach { assertFalse("${it.path} should be deleted", it.exists()) }
        kept.forEach { assertTrue("${it.path} should be kept", it.exists()) }
        verify(exactly = 1) { credentialStore.removeProfile(2) }
        verify(exactly = 0) { credentialStore.removeProfile(3) }
        coVerify(exactly = 1) { factory.clearProfile(2) }
    }

    @Test
    fun `unacknowledged local profile survives a stale remote list after a failed push`() = runTest {
        val files = profileFiles(2)
        pending = setOf(2)
        confirmed = setOf(1, 3)
        manager.reconcileProfiles("owner", listOf(profile(1), profile(3)))
        assertTrue(storedProfiles.value.contains(profile(2)))
        files.forEach { assertTrue(it.exists()) }
        verify(exactly = 0) { credentialStore.removeProfile(2) }
    }

    @Test
    fun `an earlier account's response cannot alter current profiles or files`() = runTest {
        val files = profileFiles(2)
        owner = "different"
        val result = runCatching { manager.reconcileProfiles("owner", listOf(profile(1))) }
        assertTrue(result.isFailure)
        assertTrue(storedProfiles.value.contains(profile(2)))
        files.forEach { assertTrue(it.exists()) }
        verify(exactly = 0) { credentialStore.removeProfile(any()) }
    }

    @Test
    fun `a new cloud occupant cannot replace a different pending local profile`() = runTest {
        val files = profileFiles(2)
        pending = setOf(2)
        confirmed = setOf(1, 3)
        val result = runCatching {
            manager.reconcileProfiles("owner", listOf(profile(1), profile(2).copy(name = "Other device")))
        }
        assertEquals(setOf(2), (result.exceptionOrNull() as? ProfileSlotConflict)?.ids)
        assertEquals(listOf(profile(1), profile(2), profile(3)), storedProfiles.value)
        files.forEach { assertTrue(it.exists()) }
        verify(exactly = 0) { credentialStore.removeProfile(any()) }
        coVerify(exactly = 0) { factory.clearProfile(any()) }
    }

    @Test
    fun `profiles added on another device are not treated as deleted`() = runTest {
        manager.reconcileProfiles("owner", listOf(profile(1), profile(2), profile(3), profile(4)))

        verify(exactly = 1) { factory.markProfileCreated(4) }
        verify(exactly = 0) { credentialStore.removeProfile(any()) }
        coVerify(exactly = 0) { factory.clearProfile(any()) }
    }

    @Test
    fun `deleting a profile removes its shadow copies and Continue Watching cache`() = runTest {
        manager.profiles.first { profiles -> profiles.any { it.id == 2 } }
        val removed = profileFiles(2)
        val kept = profileFiles(3)

        manager.deleteProfile(2)

        removed.forEach { assertFalse("${it.path} should be deleted", it.exists()) }
        kept.forEach { assertTrue("${it.path} should be kept", it.exists()) }
        verify(exactly = 1) { credentialStore.removeProfile(2) }
    }

    @Test fun aRecreatedServerRowWithTheSameAppearanceStartsWithCleanLocalStorage() = runTest {
        val oldFiles = profileFiles(2)
        serverIds = mapOf(2 to "previous-row")
        val result = manager.reconcileProfiles("owner", storedProfiles.value, mapOf(2 to "replacement-row"))
        assertEquals("replacement-row", result.serverIds[2])
        assertTrue(oldFiles.none { it.exists() })
        verify(exactly = 1) { credentialStore.removeProfile(2) }
        verify(exactly = 1) { factory.markProfileCreated(2) }
    }

    @Test fun remoteReplacementSupersedesAPendingDeleteOfThePreviousRow() = runTest {
        serverIds = mapOf(2 to "previous-row")
        storedProfiles.value = listOf(profile(1), profile(3))
        pending = setOf(2)
        val result = manager.reconcileProfiles("owner", listOf(profile(1), profile(2), profile(3)), mapOf(2 to "replacement-row"))
        assertTrue(result.pending.isEmpty())
        assertTrue(profile(2) in result.profiles)
        coVerify { profileDataStore.replaceRemoteProfiles("owner", any(), setOf(2), setOf(2)) }
    }

    @Test fun aPendingEditCannotResurrectARemotelyDeletedConfirmedProfile() = runTest {
        pending = setOf(2)
        val result = runCatching { manager.reconcileProfiles("owner", listOf(profile(1), profile(3))) }
        assertEquals(setOf(2), (result.exceptionOrNull() as? ProfileSlotConflict)?.ids)
    }

    private fun profileFiles(id: Int) = listOf(
        "datastore/library_preferences_p$id.preferences_pb",
        "datastore/library_preferences_p$id.preferences_pb.bak",
        "datastore/trakt_auth_store_p$id.preferences_pb.bak",
        "cw_enrichment/inprogress_$id.json",
        "cw_enrichment/nextup_$id.json",
        "plugin_code_p$id/scraper.js"
    ).map(::file)

    private fun file(path: String) = File(tempDir, path).apply {
        parentFile?.mkdirs()
        writeText("x")
    }

    private fun profile(id: Int) = UserProfile(id = id, name = "Profile $id", avatarColorHex = "#1E88E5")
}
