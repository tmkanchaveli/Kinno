package com.nuvio.tv.core.tmdb

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.security.KeyStore
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TmdbApiKeyPersistenceTest {
    @Test fun syntheticKeyRoundTripIsEncryptedAndCorruptionFailsClosed() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val suffix = UUID.randomUUID().toString()
        val preferencesName = "tmdb-key-test-$suffix"
        val alias = "nuviofork.tmdb.test.$suffix"
        val preferences = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
        val persistence = AndroidTmdbApiKeyPersistence(context, preferencesName, alias)
        val synthetic = "33333333333333333333333333333333"
        try {
            val store = TmdbApiKeyStore(persistence)
            store.saveKey(synthetic)
            val ciphertext = preferences.getString("application_api_key", null)!!
            assertTrue(ciphertext.startsWith("v1."))
            assertFalse(ciphertext.contains(synthetic))
            val reloaded = TmdbApiKeyStore(persistence)
            reloaded.ensureLoaded()
            assertTrue(reloaded.snapshot().key == synthetic)
            assertTrue(reloaded.state.value.isConfigured)

            val corrupt = "v1.invalid.invalid"
            assertTrue(preferences.edit().putString("application_api_key", corrupt).commit())
            val damaged = TmdbApiKeyStore(persistence, synthetic)
            damaged.ensureLoaded()
            assertTrue(damaged.state.value.storageError)
            assertFalse(damaged.state.value.isConfigured)
            assertEquals(corrupt, preferences.getString("application_api_key", null))
            damaged.clearKey()
            assertFalse(preferences.contains("application_api_key"))
        } finally {
            // Exact test-owned preferences/alias only; never touch the application's actual key.
            preferences.edit().clear().commit()
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)
        }
    }
}
