package com.nuvio.tv.core.auth

import android.content.Context
import android.util.Log
import com.nuvio.tv.core.sync.androidtv.AndroidTvChannelManager
import com.nuvio.tv.core.profile.ProfileScopedCredentialStore
import com.nuvio.tv.core.sync.WatchQueueRecovery
import com.nuvio.tv.data.local.ProfileDataStore
import com.nuvio.tv.data.local.AuthSessionNoticeDataStore
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.data.local.ProfileLockStateDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock

private const val ACCOUNT_RESET_TAG = "AccountDataReset"

@Singleton
class AccountLocalDataResetService @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val profileDataStoreFactory: ProfileDataStoreFactory,
    private val profileDataStore: ProfileDataStore,
    private val profileLockStateDataStore: ProfileLockStateDataStore,
    private val notices: AuthSessionNoticeDataStore,
    private val watchQueueRecovery: WatchQueueRecovery,
    private val credentialStores: Set<@JvmSuppressWildcards ProfileScopedCredentialStore>,
    private val androidTvChannelManager: AndroidTvChannelManager
) {
    internal suspend fun storedProfileAccount(): String? = profileDataStore.registeredCloudAccount()

    suspend fun finishPendingReset() = withContext(Dispatchers.IO) {
        var retryMs = 1_000L
        while (true) {
            try {
                profileDataStore.profileChanges.withLock {
                    if (notices.needsAccountReset()) {
                        clearAccountData()
                        notices.finishAccountReset()
                    }
                }
                return@withContext
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(ACCOUNT_RESET_TAG, "Account cleanup will retry (${error.javaClass.simpleName})")
                delay(retryMs)
                retryMs = (retryMs * 2).coerceAtMost(30_000L)
            }
        }
    }

    private suspend fun clearAccountData() {
        val operations = buildList<suspend () -> Unit> {
            for (store in credentialStores) add { store.clearAllProfiles() }
            add { androidTvChannelManager.clearAll() }
            add { profileLockStateDataStore.clearAll() }
            add { clearAccountFiles() }
            add {
                notices.pendingWatchDisposition()?.let { disposition ->
                    if (disposition.preserve) {
                        val account = disposition.account ?: storedProfileAccount()
                        val namespace = disposition.namespace ?: watchQueueRecovery.legacyNamespace(account)
                        // A pre-upgrade store has no persisted backend identity. Keep its edits for review.
                        val rows = if (disposition.namespace != null && account != null) {
                            profileDataStore.confirmedWatchRows(account)
                        } else emptyMap()
                        watchQueueRecovery.preserve(namespace, rows)
                    } else {
                        disposition.namespace?.let(watchQueueRecovery::discard)
                    }
                    notices.finishWatchDisposition()
                }
                profileDataStoreFactory.clearProfileScopedData()
                profileDataStore.clearAll()
            }
        }
        runAccountCleanupSteps(operations)
    }

    private fun clearAccountFiles() {
        val files = context.filesDir.listFiles() ?: return
        files.forEach { file ->
            if (isAccountFile(file)) {
                check(file.deleteRecursively() || !file.exists()) { "Could not remove account file" }
            }
        }
    }

    private fun isAccountFile(file: File): Boolean {
        return file.name == "cw_enrichment" ||
            file.name == "plugin_code" ||
            file.name.startsWith("plugin_code_p")
    }
}

internal suspend fun runAccountCleanupSteps(operations: List<suspend () -> Unit>) {
    var failure: Exception? = null
    for (operation in operations) {
        try {
            operation()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (failure == null) failure = error else if (failure !== error) failure.addSuppressed(error)
        }
    }
    failure?.let { throw it }
}
