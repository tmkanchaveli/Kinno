package com.nuvio.tv.core.livetv

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.concurrent.thread

class LiveTvSnapshotCacheTest {
    @get:Rule val temporaryFolder = TemporaryFolder()
    private val now = 1_800_000_000_000L
    private val hour = 60 * 60 * 1000L
    private val source = LiveTvSource("source", "Private provider", LiveTvSourceType.XTREAM,
        "https://provider.example", "fixture-user", "fixture-password")
    private val signature = liveTvSnapshotSignature(listOf(source), emptyList())
    private val key = newKey()
    private val channel = LiveTvChannel("channel", "News 📺", "https://provider.example/live/fixture-user/fixture-password/1.ts",
        "https://provider.example/logo?token=fixture-logo", "News", source.id,
        mapOf("Authorization" to "Bearer fixture-bearer", "Referer" to "https://provider.example/private/fixture-referrer"),
        "news.epg", "ffmpeg https://provider.example/fixture-command", "video/mp2t")

    private fun snapshot(name: String = channel.name) = LiveTvSnapshot(signature, now,
        listOf(channel.copy(name = name)), mapOf(channel.id to listOf(
            LiveTvProgram("Current programme", now - hour, now + hour, "Programme description", "News", "https://provider.example/art?token=fixture-art")
        )))

    private fun cache(directory: File, limits: LiveTvSnapshotLimits = LiveTvSnapshotLimits(),
        keyProvider: () -> SecretKey = { key },
        replace: (File, File) -> Unit = ::replaceAtomically) =
        EncryptedFileLiveTvSnapshotCache(directory, keyProvider, replace, limits)

    @Test
    fun `round trip preserves channel headers and guide without plaintext files`() {
        val directory = temporaryFolder.newFolder()
        val cache = cache(directory)
        val snapshot = snapshot()
        val prepared = cache.prepareWrite(1, snapshot)!!
        assertNull(cache.read(1, signature, now))
        val pending = directory.listFiles()!!.single()
        assertTrue(pending.name.endsWith(".tmp"))
        assertEncrypted(pending)
        assertTrue(prepared.commit())
        assertEquals(snapshot, cache.read(1, signature, now))
        assertEncrypted(File(directory, "profile-1.bin"))
        assertFalse(prepared.commit())
        assertFalse(snapshot.toString().contains("fixture-"))
    }

    @Test
    fun `wrong profile associated data invalidates only the copied target`() {
        val directory = temporaryFolder.newFolder()
        val cache = cache(directory)
        assertTrue(cache.prepareWrite(1, snapshot())!!.commit())
        Files.copy(File(directory, "profile-1.bin").toPath(), File(directory, "profile-2.bin").toPath())
        assertNull(cache.read(2, signature, now))
        assertFalse(File(directory, "profile-2.bin").exists())
        assertNotNull(cache.read(1, signature, now))
    }

    @Test
    fun `large authenticated guide crosses cipher chunks and tampered final tag publishes nothing`() {
        val directory = temporaryFolder.newFolder()
        val cache = cache(directory)
        val programs = List(1024) { index ->
            LiveTvProgram("Programme $index", now - hour, now + hour, "x".repeat(1024))
        }
        val large = snapshot().copy(programs = mapOf(channel.id to programs))
        assertTrue(cache.prepareWrite(1, large)!!.commit())
        val file = File(directory, "profile-1.bin")
        assertTrue(file.length() > 1024 * 1024)
        assertEquals(large, cache.read(1, signature, now))

        val bytes = file.readBytes()
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        file.writeBytes(bytes)
        assertNull(cache.read(1, signature, now))
        assertFalse(file.exists())
    }

    @Test
    fun `tampering truncation schema mismatch and key loss fail closed`() {
        val directory = temporaryFolder.newFolder()
        var activeKey = key
        val cache = cache(directory, keyProvider = { activeKey })
        val file = File(directory, "profile-1.bin")
        val corruptions: List<(ByteArray) -> ByteArray> = listOf(
            { bytes -> bytes.also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() } },
            { bytes -> bytes.copyOf(bytes.size - 8) },
            { bytes -> bytes.also { it[7] = 99 } },
        )
        corruptions.forEach { corruption ->
            assertTrue(cache.prepareWrite(1, snapshot())!!.commit())
            file.writeBytes(corruption(file.readBytes()))
            assertNull(cache.read(1, signature, now))
            assertFalse(file.exists())
        }
        assertTrue(cache.prepareWrite(1, snapshot())!!.commit())
        activeKey = newKey()
        assertNull(cache.read(1, signature, now))
        assertFalse(file.exists())
    }

    @Test
    fun `configuration mismatch seven day expiry and future timestamps are cache misses`() {
        val directory = temporaryFolder.newFolder()
        val cache = cache(directory)
        assertTrue(cache.prepareWrite(1, snapshot())!!.commit())
        assertTrue(cache.prepareWrite(2, snapshot())!!.commit())
        val changed = liveTvSnapshotSignature(listOf(source.copy(password = "changed-fixture-password")), emptyList())
        assertNull(cache.read(1, changed, now))
        assertNotNull(cache.read(2, signature, now))
        assertTrue(cache.prepareWrite(1, snapshot())!!.commit())
        assertNotNull(cache.read(1, signature, now + 7 * 24 * hour))
        assertNull(cache.read(1, signature, now + 7 * 24 * hour + 1))
        assertTrue(cache.prepareWrite(1, snapshot().copy(savedAtMillis = now + hour, lastSuccessfulRefreshMillis = now + hour))!!.commit())
        assertNull(cache.read(1, signature, now))
    }

    @Test
    fun `restored guides retain recent past and prune obsolete and distant programmes`() {
        val directory = temporaryFolder.newFolder()
        val cache = cache(directory)
        val programs = listOf(
            LiveTvProgram("Obsolete", now - 5 * hour, now - 3 * hour),
            LiveTvProgram("Recent past", now - 2 * hour, now - hour),
            LiveTvProgram("Now", now - hour, now + hour),
            LiveTvProgram("Next", now + hour, now + 2 * hour),
            LiveTvProgram("Far future", now + 49 * hour, now + 50 * hour),
            LiveTvProgram("Invalid", now + hour, now),
        )
        assertTrue(cache.prepareWrite(1, snapshot().copy(programs = mapOf(channel.id to programs)))!!.commit())
        val restored = cache.read(1, signature, now)!!.programs.getValue(channel.id)
        assertEquals(listOf("Recent past", "Now", "Next"), restored.map { it.title })
        assertEquals("Now", nowNextPrograms(restored, now).now?.title)
    }

    @Test
    fun `failed bounded write leaves old cache intact and removes temporary ciphertext`() {
        val directory = temporaryFolder.newFolder()
        val cache = cache(directory, limits = LiveTvSnapshotLimits(maxFileBytes = 2048))
        assertTrue(cache.prepareWrite(1, snapshot())!!.commit())
        val oversized = snapshot().copy(programs = mapOf(channel.id to listOf(
            LiveTvProgram("Large", now, now + hour, "large-description".repeat(1000)))))
        assertNull(cache.prepareWrite(1, oversized))
        assertEquals(snapshot(), cache.read(1, signature, now))
        assertEquals(listOf("profile-1.bin"), directory.list()!!.toList())
        assertNull(cache.prepareWrite(1, snapshot("x".repeat(65_537))))
        assertEquals(snapshot(), cache.read(1, signature, now))
    }

    @Test
    fun `current snapshots retain known coverage when every expired programme is pruned`() {
        val directory = temporaryFolder.newFolder()
        val cache = cache(directory)
        val endedAt = now - 4 * hour
        val oldGuide = mapOf(channel.id to listOf(LiveTvProgram("Ended", now - 5 * hour, endedAt)))
        val saved = LiveTvSnapshot(signature, now - 60_000, listOf(channel), oldGuide)
        assertTrue(cache.prepareWrite(1, saved)!!.commit())
        val restored = cache.read(1, signature, now)!!
        assertTrue(restored.programs.isEmpty())
        assertEquals(endedAt, restored.guideCoverageEndMillis)
        assertFalse(isFreshLiveTvSnapshot(restored, now))
    }

    @Test fun oldSnapshotsRetainStationIdentityButRefreshUnscopedGuideData() {
        val directory = temporaryFolder.newFolder()
        val cache = cache(directory)
        val body = payload {
            writeText(signature); writeLong(now); writeLong(now); writeInt(1)
            writeText(channel.id); writeText(channel.name); writeText(channel.streamUrl)
            repeat(3) { writeBoolean(false) }; writeInt(0); repeat(3) { writeBoolean(false) }
            writeInt(1); writeText(channel.id); writeInt(1)
            writeText("Old schedule"); writeLong(now - 1000); writeLong(now + 60_000)
            repeat(3) { writeBoolean(false) }
        }
        writeAuthenticatedFile(directory, 1, body, schema = 2)
        val previous = cache.read(1, signature, now)!!
        assertEquals("Old schedule", previous.programs.getValue(channel.id).single().title)
        assertTrue(previous.skippedPlaylistEntries.isEmpty())
        val current = previous.copy(skippedPlaylistEntries = mapOf(source.id to 3))
        assertTrue(cache.prepareWrite(1, current)!!.commit())
        assertEquals(current, cache.read(1, signature, now))
        writeAuthenticatedFile(directory, 1, body, schema = 1)
        val old = cache.read(1, signature, now)!!
        assertEquals(channel.id, old.channels.single().id)
        assertTrue(old.programs.isEmpty())
        assertFalse(isFreshLiveTvSnapshot(old, now))
    }

    @Test
    fun `atomic replace failure and discard preserve the previously committed file`() {
        val directory = temporaryFolder.newFolder()
        var failCommit = false
        val cache = cache(directory, replace = { from, to ->
            if (failCommit) throw IOException("Synthetic replacement failure")
            replaceAtomically(from, to)
        })
        assertTrue(cache.prepareWrite(1, snapshot("Old"))!!.commit())
        val pending = cache.prepareWrite(1, snapshot("New"))!!
        assertEquals("Old", cache.read(1, signature, now)!!.channels.single().name)
        pending.discard()
        assertFalse(pending.commit())
        failCommit = true
        assertFalse(cache.prepareWrite(1, snapshot("New"))!!.commit())
        assertEquals("Old", cache.read(1, signature, now)!!.channels.single().name)
        failCommit = false
        assertTrue(cache.prepareWrite(1, snapshot("New"))!!.commit())
        assertEquals("New", cache.read(1, signature, now)!!.channels.single().name)
        assertEquals(listOf("profile-1.bin"), directory.list()!!.toList())
    }

    @Test
    fun `profile removal and reset discard pending writes without touching unrelated files`() {
        val directory = temporaryFolder.newFolder()
        val unrelated = File(directory, "unrelated.txt").apply { writeText("preserve") }
        val cache = cache(directory)
        assertTrue(cache.prepareWrite(1, snapshot())!!.commit())
        val first = cache.prepareWrite(1, snapshot())!!
        val second = cache.prepareWrite(2, snapshot())!!
        cache.removeProfile(1)
        assertFalse(first.commit())
        assertTrue(second.commit())
        assertNull(cache.read(1, signature, now))
        assertNotNull(cache.read(2, signature, now))
        val pending = cache.prepareWrite(2, snapshot())!!
        cache.clear()
        assertFalse(pending.commit())
        assertEquals(listOf(unrelated.name), directory.list()!!.toList())
        assertEquals("preserve", unrelated.readText())
    }

    @Test
    fun `first use after restart removes only orphan ciphertext and preserves committed snapshot`() {
        val directory = temporaryFolder.newFolder()
        val original = cache(directory)
        assertTrue(original.prepareWrite(1, snapshot())!!.commit())
        original.prepareWrite(1, snapshot("Uncommitted"))!!
        val orphan = directory.listFiles()!!.single { it.name.endsWith(".tmp") }
        val unrelated = File(directory, "profile-1-unrelated.tmp").apply { writeText("preserve") }
        val restarted = cache(directory)
        assertTrue("Constructor must not perform disk cleanup", orphan.exists())
        assertEquals(snapshot(), restarted.read(1, signature, now))
        assertFalse(orphan.exists())
        assertTrue(unrelated.exists())
        val newPending = restarted.prepareWrite(1, snapshot("New"))!!
        assertEquals(snapshot(), restarted.read(1, signature, now))
        assertTrue("Once initialized, reads must not delete current prepared writes", newPending.commit())
        assertEquals("New", restarted.read(1, signature, now)!!.channels.single().name)
    }

    @Test
    fun `reset during encryption preparation cannot resurrect a deleted profile`() {
        val directory = temporaryFolder.newFolder()
        lateinit var cache: EncryptedFileLiveTvSnapshotCache
        cache = cache(directory, keyProvider = { cache.removeProfile(1); key })
        assertNull(cache.prepareWrite(1, snapshot()))
        assertTrue(directory.list()!!.isEmpty())
    }

    @Test
    fun `authenticated malformed counts and text lengths are rejected before allocation`() {
        val directory = temporaryFolder.newFolder()
        val cache = cache(directory)
        val maliciousPayloads = listOf(
            payload { writeInt(Int.MAX_VALUE) }, // oversized first string
            payload { writeInt(-1) },
            payload { writeInt(1); writeByte(0xff) }, // invalid UTF-8 must not be silently replaced
            payload { writeText(signature); writeLong(now); writeLong(now); writeInt(50_001) },
            payload {
                writeText(signature); writeLong(now); writeLong(now); writeInt(1)
                writeText(channel.id); writeText("News"); writeText(channel.streamUrl)
                repeat(3) { writeBoolean(false) }; writeInt(0); repeat(3) { writeBoolean(false) }
                writeInt(1); writeText(channel.id); writeInt(100_001)
            },
            payload { writeInt(64 * 1024) }, // allowed field cap, but exceeds remaining payload
        )
        maliciousPayloads.forEach { body ->
            // A fresh engine models reopening a corrupted file after process restart.
            writeAuthenticatedFile(directory, 1, body)
            assertNull(cache(directory).read(1, signature, now))
            assertFalse(File(directory, "profile-1.bin").exists())
        }
    }

    @Test
    fun `oversized encrypted file is removed without decrypting or touching sibling`() {
        val directory = temporaryFolder.newFolder()
        val cache = cache(directory, limits = LiveTvSnapshotLimits(maxFileBytes = 2048))
        assertTrue(cache.prepareWrite(2, snapshot())!!.commit())
        File(directory, "profile-1.bin").writeBytes(ByteArray(2049))
        assertNull(cache.read(1, signature, now))
        assertNotNull(cache.read(2, signature, now))
    }

    @Test
    fun `profile deletion can complete during decoding and invalidates the open snapshot`() {
        val directory = temporaryFolder.newFolder()
        val decoding = CountDownLatch(1)
        val releaseDecode = CountDownLatch(1)
        val deleted = CountDownLatch(1)
        var pauseDecode = false
        val cache = cache(directory, keyProvider = {
            if (pauseDecode) { decoding.countDown(); check(releaseDecode.await(5, TimeUnit.SECONDS)) }
            key
        })
        assertTrue(cache.prepareWrite(1, snapshot())!!.commit())
        pauseDecode = true
        val restored = AtomicReference<LiveTvSnapshot?>()
        val failure = AtomicReference<Throwable?>()
        val reader = thread(name = "snapshot-read-test") {
            try { restored.set(cache.read(1, signature, now)) } catch (error: Throwable) { failure.set(error) }
        }
        var remover: Thread? = null
        try {
            assertTrue(decoding.await(2, TimeUnit.SECONDS))
            remover = thread(name = "snapshot-remove-test") {
                try { cache.removeProfile(1) } finally { deleted.countDown() }
            }
            assertTrue("Deletion must finish while decryption remains paused", deleted.await(2, TimeUnit.SECONDS))
        } finally {
            releaseDecode.countDown()
            reader.join(5_000)
            remover?.join(5_000)
        }
        assertFalse(reader.isAlive)
        assertFalse(remover?.isAlive == true)
        assertNull(failure.get())
        assertNull(restored.get())
        assertNull(cache.read(1, signature, now))
    }

    @Test
    fun `concurrent publication or OS refusal preserves a valid committed cache`() {
        val directory = temporaryFolder.newFolder()
        lateinit var cache: EncryptedFileLiveTvSnapshotCache
        var replaceDuringRead = false
        var published = false
        cache = cache(directory, keyProvider = {
            if (replaceDuringRead) {
                replaceDuringRead = false
                published = cache.prepareWrite(1, snapshot("Replacement"))!!.commit()
                // Some Windows filesystems refuse atomic replacement of an open file.
                if (published) newKey() else key
            } else key
        })
        assertTrue(cache.prepareWrite(1, snapshot("Old"))!!.commit())
        replaceDuringRead = true
        val read = cache.read(1, signature, now)
        if (published) assertNull(read) else assertEquals("Old", read!!.channels.single().name)
        assertEquals(if (published) "Replacement" else "Old", cache.read(1, signature, now)!!.channels.single().name)
    }

    @Test
    fun `signature changes for credentials ordered source settings and EPG settings`() {
        assertEquals(signature, liveTvSnapshotSignature(listOf(source), emptyList()))
        listOf(source.copy(password = "other"), source.copy(username = "other"), source.copy(url = "https://other.example"),
            source.copy(macAddress = "00:11:22:33:44:55"), source.copy(enabled = false), source.copy(name = "Renamed"))
            .forEach { assertNotEquals(signature, liveTvSnapshotSignature(listOf(it), emptyList())) }
        val other = source.copy(id = "other")
        assertNotEquals(liveTvSnapshotSignature(listOf(source, other), emptyList()), liveTvSnapshotSignature(listOf(other, source), emptyList()))
        val guide = LiveTvEpgSource("epg", "Guide", "https://guide.example/epg?token=fixture")
        assertNotEquals(signature, liveTvSnapshotSignature(listOf(source), listOf(guide)))
        assertNotEquals(liveTvSnapshotSignature(listOf(source), listOf(guide)),
            liveTvSnapshotSignature(listOf(source), listOf(guide.copy(enabled = false))))
        assertTrue(signature.matches(Regex("[a-f0-9]{64}")))
    }

    private fun assertEncrypted(file: File) {
        val text = file.readBytes().toString(Charsets.ISO_8859_1)
        listOf("fixture-user", "fixture-password", "fixture-bearer", "provider.example", "Programme description")
            .forEach { assertFalse("Cache must not contain plaintext fixture content", text.contains(it)) }
    }

    private fun writeAuthenticatedFile(directory: File, profile: Int, body: ByteArray, schema: Int = LIVE_TV_SNAPSHOT_SCHEMA) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key)
            updateAAD(ByteBuffer.allocate(12).putInt(0x4e4c5456).putInt(schema).putInt(profile).array())
        }
        DataOutputStream(File(directory, "profile-$profile.bin").outputStream()).use {
            it.writeInt(0x4e4c5456); it.writeInt(schema); it.writeByte(cipher.iv.size)
            it.write(cipher.iv); it.write(cipher.doFinal(body))
        }
    }

    private fun payload(write: DataOutputStream.() -> Unit): ByteArray = ByteArrayOutputStream().use { bytes ->
        DataOutputStream(bytes).use { it.write() }
        bytes.toByteArray()
    }

    private fun DataOutputStream.writeText(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        writeInt(bytes.size); write(bytes)
    }

    private fun replaceAtomically(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    private fun newKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(128) }.generateKey()
}
