package com.nuvio.tv.core.tmdb

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** AES-GCM key stays in Android Keystore; only the authenticated ciphertext is persisted. */
internal class AndroidTmdbApiKeyPersistence(
    context: Context,
    preferencesName: String = "tmdb_api_key_protected",
    private val keyAlias: String = "nuviofork.tmdb.api-key.v1"
) : TmdbApiKeyPersistence {
    private val preferences = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)

    override fun read(): String? {
        val value = preferences.getString(ENTRY, null) ?: return null
        try {
            val parts = value.split('.', limit = 3)
            require(parts.size == 3 && parts[0] == "v1")
            val iv = Base64.decode(parts[1], Base64.NO_WRAP)
            require(iv.size == 12)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
            cipher.updateAAD(AAD)
            return cipher.doFinal(Base64.decode(parts[2], Base64.NO_WRAP)).toString(Charsets.UTF_8)
        } catch (_: Exception) {
            throw IOException("Unable to read protected TMDB API key")
        }
    }

    override fun write(value: String?) {
        try {
            val editor = preferences.edit()
            if (value == null) editor.remove(ENTRY)
            else {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, secretKey())
                cipher.updateAAD(AAD)
                val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
                editor.putString(ENTRY, "v1.${encode(cipher.iv)}.${encode(encrypted)}")
            }
            if (!editor.commit()) throw IOException()
        } catch (_: Exception) {
            throw IOException("Unable to persist protected TMDB API key")
        }
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build())
            generateKey()
        }
    }

    private fun encode(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)

    private companion object {
        const val ENTRY = "application_api_key"
        val AAD = "nuviofork:tmdb:application-api-key:v1".toByteArray(Charsets.UTF_8)
    }
}
