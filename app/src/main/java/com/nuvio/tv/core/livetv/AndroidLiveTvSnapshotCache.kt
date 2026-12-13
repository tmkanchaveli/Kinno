package com.nuvio.tv.core.livetv

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.system.Os
import java.io.File
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** Cache files are excluded from Android backup; keys never leave Android Keystore. */
class AndroidLiveTvSnapshotCache(context: Context) : LiveTvSnapshotCache by EncryptedFileLiveTvSnapshotCache(
    directory = File(context.noBackupFilesDir, "live_tv_snapshots_v1"),
    keyProvider = ::liveTvSnapshotKey,
    atomicReplace = { temporary, target -> Os.rename(temporary.absolutePath, target.absolutePath) },
)

private const val SNAPSHOT_KEY_ALIAS = "nuvio_livetv_snapshot_v1"
private val snapshotKeyLock = Any()

private fun liveTvSnapshotKey(): SecretKey = synchronized(snapshotKeyLock) {
    val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (store.getKey(SNAPSHOT_KEY_ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance(
        KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore"
    ).run {
        init(KeyGenParameterSpec.Builder(SNAPSHOT_KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build())
        generateKey()
    }
}
