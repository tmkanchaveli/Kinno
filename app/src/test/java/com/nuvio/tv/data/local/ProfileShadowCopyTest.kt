package com.nuvio.tv.data.local

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ProfileShadowCopyTest {
    @get:Rule val directory = TemporaryFolder()

    @Test fun aCommitDuringABackupKeepsTheLatestProfileAndClearingRemovesItsBackup() = runBlocking {
        val storeDir = directory.newFolder("datastore")
        val name = "layout_settings"
        val primary = storeDir.resolve("$name.preferences_pb")
        val backup = storeDir.resolve("$name.preferences_pb.bak")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val realStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { primary })
        val realFactory = ProfileDataStoreFactory(mockk<Context> { every { filesDir } returns directory.root })
        val observedFactory = mockk<ProfileDataStoreFactory>()
        every { observedFactory.backupGeneration() } returns realFactory.backupGeneration()

        val key = stringPreferencesKey("active")
        val firstBackupStarted = CompletableDeferred<Unit>()
        val latestBackupFinished = CompletableDeferred<Unit>()
        val emptyBackupFinished = CompletableDeferred<Unit>()
        val releaseFirst = CountDownLatch(1)
        every { observedFactory.writeShadowCopy(name, any(), any()) } answers {
            val bytes = thirdArg<ByteArray>()
            val value = runBlocking { PreferencesSerializer.readFrom(Buffer().write(bytes))[key] }
            if (value == "first") {
                firstBackupStarted.complete(Unit)
                check(releaseFirst.await(20, TimeUnit.SECONDS))
            }
            val written = realFactory.writeShadowCopy(name, secondArg(), bytes)
            if (value == "latest") latestBackupFinished.complete(Unit)
            if (value == null) emptyBackupFinished.complete(Unit)
            written
        }
        val store = ShadowCopyDataStore(realStore, name, scope, observedFactory)
        try {
            withTimeout(10_000) {
                store.edit { it[key] = "first" }
                firstBackupStarted.await()
                store.edit { it[key] = "latest" }
                assertEquals("latest", store.data.first()[key])
                releaseFirst.countDown()
                latestBackupFinished.await()
                assertEquals("latest", PreferencesSerializer.readFrom(Buffer().write(backup.readBytes()))[key])
                assertTrue(primary.isFile)
                store.edit { it.clear() }
                emptyBackupFinished.await()
                assertFalse(backup.exists())
            }
        } finally {
            releaseFirst.countDown()
            scope.coroutineContext.job.cancelAndJoin()
        }
    }
}
