package com.nuvio.tv.core.sync

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import okio.ByteString.Companion.encodeUtf8

/** Durable fingerprints, stored separately from user settings so resetting a feature is also an edit. */
internal class ProfileSettingsCheckpoint(private val store: DataStore<Preferences>, private val account: String) {
    companion object {
        const val FEATURE = "tv_settings_sync_checkpoint"
        private val accountKey = stringPreferencesKey("account")
        private val pendingKey = stringSetPreferencesKey("pending_upload_features")

        fun fingerprint(signature: String): String = signature.encodeUtf8().sha256().hex()
    }

    private fun agreed(feature: String) = stringPreferencesKey("agreed_$feature")
    private fun incoming(feature: String) = stringPreferencesKey("incoming_$feature")

    suspend fun dirtyFeatures(current: Map<String, String>): Set<String> {
        val state = store.edit { prefs ->
            if (prefs[accountKey] != account) {
                prefs.clear()
                prefs[accountKey] = account
            }
            for ((feature, hash) in current) {
                // Pre-existing installs have no receipt. Observe their state before the first pull.
                if (prefs[agreed(feature)] == null) prefs[agreed(feature)] = hash
            }
        }
        return state[pendingKey].orEmpty() + current.filter { (feature, hash) ->
            hash != state[agreed(feature)] && hash != state[incoming(feature)]
        }.keys
    }

    suspend fun beginUpload(features: Set<String>) {
        store.edit { prefs ->
            check(prefs[accountKey] == account)
            prefs[pendingKey] = prefs[pendingKey].orEmpty() + features
        }
    }

    /** Rewrites matching receipts after a fingerprint change, preserving queued uploads. */
    suspend fun rebaseFeatureFingerprint(feature: String, previous: String, current: String): Boolean {
        val state = store.edit { prefs ->
            check(prefs[accountKey] == account)
            if (prefs[agreed(feature)] == previous) prefs[agreed(feature)] = current
            if (prefs[incoming(feature)] == previous) prefs[incoming(feature)] = current
        }
        return feature !in state[pendingKey].orEmpty() &&
            (state[agreed(feature)] == current || state[incoming(feature)] == current)
    }

    suspend fun acknowledge(sent: Map<String, String>) {
        store.edit { prefs ->
            check(prefs[accountKey] == account)
            sent.forEach { (feature, hash) ->
                prefs[agreed(feature)] = hash
                prefs.remove(incoming(feature))
            }
            prefs.remove(pendingKey)
        }
    }

    suspend fun discardCorruptFeature(feature: String, hash: String) {
        store.edit { prefs ->
            check(prefs[accountKey] == account)
            prefs[agreed(feature)] = hash
            prefs.remove(incoming(feature))
            prefs[pendingKey] = prefs[pendingKey].orEmpty() - feature
        }
    }

    suspend fun finishImport(feature: String, hash: String) {
        store.edit { prefs ->
            check(prefs[accountKey] == account)
            prefs[agreed(feature)] = hash
            prefs.remove(incoming(feature))
        }
    }

    suspend fun cancelImport(feature: String) {
        store.edit { prefs ->
            check(prefs[accountKey] == account)
            prefs.remove(incoming(feature))
        }
    }

    /** Either state remains a clean baseline if the app stops between this write and the feature edit. */
    suspend fun beginImport(feature: String, hash: String) {
        store.edit { prefs ->
            check(prefs[accountKey] == account)
            prefs[incoming(feature)] = hash
        }
    }
}
