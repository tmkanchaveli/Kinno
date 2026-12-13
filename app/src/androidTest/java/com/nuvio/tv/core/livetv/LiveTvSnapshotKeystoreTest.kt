package com.nuvio.tv.core.livetv

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.system.Os
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.Closeable
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic data and a unique key/directory: never touches saved profiles or their key. */
@RunWith(AndroidJUnit4::class)
class LiveTvSnapshotKeystoreTest {
    @Test(timeout = 120_000)
    fun oneMegabyteAuthenticatedReadComparesOldStreamWithCurrentCache() {
        Fixture().use { fixture ->
            val expected = fixture.snapshot(programCount = 1024)
            assertTrue(fixture.cache.prepareWrite(1, expected)!!.commit())
            val bytes = fixture.file.length()
            assertTrue(bytes > 1024 * 1024)

            val oldStarted = System.nanoTime()
            val oldPlaintextBytes = readWithPreviousCipherStream(fixture.file, fixture.key)
            val oldMillis = (System.nanoTime() - oldStarted) / 1_000_000
            assertEquals(bytes - 37, oldPlaintextBytes)

            val newStarted = System.nanoTime()
            val restored = fixture.cache.read(1, fixture.signature, fixture.now)
            val newMillis = (System.nanoTime() - newStarted) / 1_000_000
            assertEquals(expected, restored)
            assertEquals(listOf("profile-1.bin"), fixture.directory.list()!!.toList())
            // Timing is evidence, not a flaky pass/fail limit. The new timing
            // includes payload decode; the old comparison only drains plaintext.
            Log.i("KinnoCacheBenchmark", "fixture_bytes=$bytes old_decrypt_ms=$oldMillis current_read_decode_ms=$newMillis")
        }
    }

    @Test(timeout = 120_000)
    fun eightMegabyteGuideAuthenticatesAndTamperedTagIsNeverPublished() {
        Fixture().use { fixture ->
            val expected = fixture.snapshot(programCount = 8192)
            assertTrue(fixture.cache.prepareWrite(1, expected)!!.commit())
            val bytes = fixture.file.length()
            assertTrue(bytes > 8 * 1024 * 1024)
            assertTrue(bytes < 16 * 1024 * 1024)
            val started = System.nanoTime()
            assertEquals(expected, fixture.cache.read(1, fixture.signature, fixture.now))
            val millis = (System.nanoTime() - started) / 1_000_000
            Log.i("KinnoCacheBenchmark", "fixture_bytes=$bytes current_read_decode_ms=$millis")

            RandomAccessFile(fixture.file, "rw").use { file ->
                val position = file.length() - 1
                file.seek(position)
                val last = file.read()
                file.seek(position)
                file.write(last xor 1)
            }
            assertNull(fixture.cache.read(1, fixture.signature, fixture.now))
            assertFalse(fixture.file.exists())
        }
    }

    private fun readWithPreviousCipherStream(file: File, key: SecretKey): Long = FileInputStream(file).use { input ->
        val header = DataInputStream(input)
        val magic = header.readInt()
        val schema = header.readInt()
        assertEquals(12, header.readUnsignedByte())
        val iv = ByteArray(12).also(header::readFully)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            updateAAD(ByteBuffer.allocate(12).putInt(magic).putInt(schema).putInt(1).array())
        }
        val buffer = ByteArray(64 * 1024)
        try {
            CipherInputStream(input, cipher).use { plaintext ->
                var total = 0L
                while (true) {
                    val count = plaintext.read(buffer)
                    if (count < 0) break
                    total += count
                }
                total
            }
        } finally {
            buffer.fill(0)
        }
    }

    private class Fixture : Closeable {
        private val context = InstrumentationRegistry.getInstrumentation().targetContext
        private val unique = UUID.randomUUID().toString()
        private val alias = "kinno_test_snapshot_$unique"
        val directory = File(context.cacheDir, "kinno-snapshot-test-$unique").also { check(it.mkdir()) }
        val file = File(directory, "profile-1.bin")
        val key: SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build())
            generateKey()
        }
        val now = System.currentTimeMillis()
        private val source = LiveTvSource("synthetic", "Synthetic", LiveTvSourceType.M3U_URL, "https://fixture.invalid/list.m3u")
        val signature = liveTvSnapshotSignature(listOf(source), emptyList())
        val cache = EncryptedFileLiveTvSnapshotCache(directory, { key }, { from, to -> Os.rename(from.path, to.path) })

        fun snapshot(programCount: Int): LiveTvSnapshot {
            val channel = LiveTvChannel("synthetic-channel", "Synthetic channel", "https://fixture.invalid/live", sourceId = source.id)
            return LiveTvSnapshot(signature, now, listOf(channel), mapOf(channel.id to List(programCount) { index ->
                LiveTvProgram("Synthetic programme $index", now - 60_000, now + 3_600_000, "x".repeat(1024))
            }))
        }

        override fun close() {
            try {
                KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)
            } finally {
                check(directory.canonicalFile.parentFile == context.cacheDir.canonicalFile)
                check(directory.name == "kinno-snapshot-test-$unique")
                directory.deleteRecursively()
            }
        }
    }
}
