package com.nuvio.tv.data.local

import android.content.Context
import com.nuvio.tv.domain.model.UserProfile
import com.squareup.moshi.Moshi
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProfileReconciliationTest {
    @get:Rule val directory = TemporaryFolder()

    private fun context() = mockk<Context>(relaxed = true) {
        every { applicationContext } returns this
        every { filesDir } returns directory.root
    }

    @Test fun olderLocalOnlyProfileSurvivesUntilThereIsEvidenceOfRemoteDeletion() {
        val primary = UserProfile(1, "Primary", "#ffffff")
        val localOnly = primary.copy(id = 2)
        val previouslyOnServer = primary.copy(id = 3)
        val old = ProfileSyncSnapshot(listOf(primary, localOnly, previouslyOnServer), emptySet(), setOf(1, 3))
        assertEquals(listOf(primary, localOnly), old.mergedWith(listOf(primary)))
    }

    @Test fun independentlyCreatedProfilesCannotOverwriteOneAnotherAtTheSameIndex() {
        val primary = UserProfile(1, "Primary", "#ffffff")
        val mine = primary.copy(id = 2, name = "Local")
        val theirs = mine.copy(name = "Remote")
        val local = ProfileSyncSnapshot(listOf(primary, mine), setOf(2), setOf(1))
        assertEquals(setOf(2), local.conflictingSlots(listOf(primary, theirs)))
        // Two devices can choose the same display name, colour and avatar for unrelated viewers.
        assertEquals(setOf(2), local.conflictingSlots(listOf(primary, mine.copy())))
        assertEquals(mine, local.profilesById[2])
    }

    @Test fun pendingMutationsSurviveReloadAndLateAcknowledgement() = runTest {
        val context = context()
        val moshi = Moshi.Builder().build()
        val first = ProfileDataStore(context, moshi)
        first.clearAll()
        val created = UserProfile(2, "New profile", "#ffffff")
        first.upsertProfile(created, "owner")
        val sent = first.syncSnapshot("owner")
        val reloaded = ProfileDataStore(context, moshi)
        val edited = created.copy(name = "Edited before upload finished")
        reloaded.upsertProfile(edited, "owner")
        reloaded.acknowledge("owner", sent)
        val retry = reloaded.syncSnapshot("owner")
        assertEquals(setOf(2), retry.pending)
        assertTrue(retry.mergedWith(listOf(created.copy(id = 1))).contains(edited))
        assertTrue(runCatching { reloaded.syncSnapshot("different account") }.isFailure)
        reloaded.acknowledge("owner", retry)
        assertTrue(reloaded.syncSnapshot("owner").pending.isEmpty())
        reloaded.deleteProfile(2, "owner")
        val deleted = reloaded.syncSnapshot("owner")
        assertEquals(setOf(2), deleted.deletedIds)
        assertFalse(deleted.mergedWith(listOf(created)).any { it.id == 2 })
        reloaded.clearAll()
        assertTrue(reloaded.syncSnapshot("different account").pending.isEmpty())
        reloaded.upsertProfile(created, "different account")
        assertTrue(reloaded.isUnconfirmedSlot(2, "different account"))
        assertEquals(setOf(2), reloaded.recordConflicts("different account", setOf(2), setOf(1, 2), setOf(2)))
        assertEquals(setOf(2), ProfileDataStore(context, moshi).knownConflictIds())
        assertEquals(setOf(2), reloaded.recordConflicts("different account", setOf(2), setOf(1, 2), emptySet()))
        reloaded.deleteProfile(2, "different account")
        assertTrue(reloaded.knownConflictIds().isEmpty())
        // The remote occupant of a locally allocated but never-acknowledged slot belongs to the other device.
        assertTrue(reloaded.syncSnapshot("different account").deletedIds.isEmpty())

        reloaded.upsertProfile(created, "different account")
        val uploading = reloaded.syncSnapshot("different account")
        reloaded.deleteProfile(2, "different account")
        reloaded.acknowledge("different account", uploading)
        assertEquals(setOf(2), reloaded.syncSnapshot("different account").deletedIds)
    }

    @Test fun lateAcknowledgementCannotAcceptAnotherEditOrAnIdenticalReplacement() = runTest {
        val store = ProfileDataStore(context(), Moshi.Builder().build())
        store.clearAll()
        val profile = UserProfile(2, "Shared name", "#ffffff")
        store.upsertProfile(profile, "owner")
        val original = store.syncSnapshot("owner")
        store.upsertProfile(profile.copy(name = "Changed"), "owner")
        store.upsertProfile(profile, "owner")
        store.acknowledge("owner", original)
        val latest = store.syncSnapshot("owner")
        assertEquals(setOf(2), latest.pending)
        assertNotEquals(original.mutations[2], latest.mutations[2])
        store.acknowledge("owner", latest)
        assertTrue(store.syncSnapshot("owner").pending.isEmpty())

        store.clearAll()
        store.upsertProfile(profile, "owner")
        val firstCreation = store.syncSnapshot("owner")
        store.deleteProfile(2, "owner")
        store.upsertProfile(profile, "owner")
        store.acknowledge("owner", firstCreation)
        val replacement = store.syncSnapshot("owner")
        assertEquals(setOf(2), replacement.pending)
        assertTrue(store.isUnconfirmedSlot(2, "owner"))
        assertEquals(setOf(2), replacement.conflictingSlots(listOf(profile)))
        store.clearAll()
    }

    @Test fun signOutRemovesUnopenedBackupsAndRejectsLateBackupWrites() = runTest {
        val factory = ProfileDataStoreFactory(context())
        val stores = directory.newFolder("datastore")
        val primary = File(stores, "search_history_p2.preferences_pb").apply { writeText("old") }
        val backup = File(stores, primary.name + ".bak").apply { writeText("old") }
        val deviceBackup = File(stores, "debug_settings.preferences_pb.bak").apply { writeText("keep") }
        val generation = factory.backupGeneration()
        factory.clearProfileScopedData()
        assertFalse(primary.exists())
        assertFalse(backup.exists())
        assertTrue(deviceBackup.exists())
        primary.writeText("new account")
        factory.writeShadowCopy("search_history_p2", generation, "old account".toByteArray())
        assertFalse(backup.exists())
        factory.writeShadowCopy("search_history_p2", factory.backupGeneration(), "new account".toByteArray())
        assertEquals("new account", backup.readText())
    }
}
