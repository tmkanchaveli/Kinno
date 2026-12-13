package com.nuvio.tv.core.sync

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProfileSettingsCheckpointTest {
    @get:Rule val directory = TemporaryFolder()

    @Test fun firstInstallFailedUploadAndOwnershipSurviveReopeningTheRealStore() = runBlocking {
        val file = File(directory.root, "receipt.preferences_pb")
        val initial = mapOf("theme_settings" to "a", "player_settings" to "b")
        val changed = initial + ("theme_settings" to "c")
        suspend fun open(account: String, check: suspend (ProfileSettingsCheckpoint) -> Unit) {
            val job = SupervisorJob()
            val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(job + Dispatchers.IO)) { file }
            try { check(ProfileSettingsCheckpoint(store, account)) } finally { job.cancelAndJoin() }
        }

        open("first") { receipt ->
            assertTrue(receipt.dirtyFeatures(initial).isEmpty())
            assertEquals(setOf("theme_settings"), receipt.dirtyFeatures(changed))
            receipt.beginUpload(setOf("theme_settings"))
        }
        open("first") { receipt ->
            assertEquals(setOf("theme_settings"), receipt.dirtyFeatures(changed))
            receipt.acknowledge(changed)
            receipt.beginImport("player_settings","remote")
        }
        open("first") { receipt ->
            // A crash may leave either the pre- or post-import bytes in this feature.
            assertTrue(receipt.dirtyFeatures(changed).isEmpty())
            assertTrue(receipt.dirtyFeatures(changed + ("player_settings" to "remote")).isEmpty())
            assertEquals(setOf("player_settings"), receipt.dirtyFeatures(changed + ("player_settings" to "user edit")))
        }
        open("next-account") { receipt -> assertTrue(receipt.dirtyFeatures(initial).isEmpty()) }
    }
}
