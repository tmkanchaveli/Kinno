package com.nuvio.tv.core.livetv

import java.io.ByteArrayInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Sensitive playback locations remain encrypted; this object is never a diagnostic payload. */
data class LiveTvSnapshot(
    val configSignature: String,
    val savedAtMillis: Long,
    val channels: List<LiveTvChannel>,
    val programs: Map<String, List<LiveTvProgram>>,
    val lastSuccessfulRefreshMillis: Long? = savedAtMillis,
    // Derived from schema-1 programmes before read-time pruning; never encoded separately.
    val guideCoverageEndMillis: Long? = programs.values.asSequence().flatten().maxOfOrNull { it.endMillis },
    val skippedPlaylistEntries: Map<String, Int> = emptyMap(),
) {
    override fun toString() = "LiveTvSnapshot(channels=${channels.size}, guides=${programs.size}, savedAtMillis=$savedAtMillis)"
}

interface PreparedLiveTvSnapshot {
    /** Atomic publication only; serialization and encryption have already completed. */
    fun commit(): Boolean
    fun discard()
}

interface LiveTvSnapshotCache {
    fun read(profileId: Int, signature: String, nowMillis: Long): LiveTvSnapshot?
    fun prepareWrite(profileId: Int, snapshot: LiveTvSnapshot): PreparedLiveTvSnapshot?
    fun removeProfile(profileId: Int)
    fun clear()
}

internal const val LIVE_TV_SNAPSHOT_SCHEMA = 3
private const val SOURCE_CONFIG_SIGNATURE_VERSION = 1
private const val SNAPSHOT_MAGIC = 0x4e4c5456
private const val IV_BYTES = 12
private const val SNAPSHOT_CIPHER_CHUNK_BYTES = 64 * 1024
private const val MAX_HEADERS = 64
private const val GUIDE_PAST_MILLIS = 3 * 60 * 60 * 1000L
private const val GUIDE_FUTURE_MILLIS = 48 * 60 * 60 * 1000L
private val snapshotSignaturePattern = Regex("[a-f0-9]{64}")
private val snapshotTemporaryPattern = Regex("profile-[1-9][0-9]*-[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}\\.tmp")
private val snapshotTargetPattern = Regex("profile-[1-9][0-9]*\\.bin")

internal data class LiveTvSnapshotLimits(
    val maxFileBytes: Int = 16 * 1024 * 1024,
    val maxChannels: Int = 50_000,
    val maxPrograms: Int = 100_000,
    val maxTextBytes: Int = 64 * 1024,
    val maxAgeMillis: Long = 7 * 24 * 60 * 60 * 1000L,
) {
    init {
        require(maxFileBytes in 128..16 * 1024 * 1024)
        require(maxChannels in 1..50_000 && maxPrograms in 1..100_000)
        require(maxTextBytes in 1..64 * 1024 && maxAgeMillis in 1..7 * 24 * 60 * 60 * 1000L)
    }
}

/** Includes ordering and credentials, while leaving favorites/recent independent of cache freshness. */
fun liveTvSnapshotSignature(sources: List<LiveTvSource>, epgSources: List<LiveTvEpgSource>): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val sink = object : OutputStream() { override fun write(value: Int) = Unit }
    DataOutputStream(DigestOutputStream(sink, digest)).use { output ->
        fun field(value: String) {
            // Length-delimited UTF-16 code units avoid ambiguous concatenation and large byte copies.
            output.writeInt(value.length)
            value.forEach { output.writeChar(it.code) }
        }
        output.writeInt(SOURCE_CONFIG_SIGNATURE_VERSION)
        output.writeInt(sources.size)
        sources.forEach { source ->
            field(source.id); field(source.name); field(source.type.name); field(source.url)
            field(source.username); field(source.password); field(source.macAddress)
            output.writeBoolean(source.enabled)
        }
        output.writeInt(epgSources.size)
        epgSources.forEach { source ->
            field(source.id); field(source.name); field(source.url); output.writeBoolean(source.enabled)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/**
 * Streaming binary codec and encrypted file engine, with injectable key/atomic rename for JVM tests.
 * No plaintext temporary files, compression, URLs in filenames, or exception logging.
 */
internal class EncryptedFileLiveTvSnapshotCache(
    private val directory: File,
    private val keyProvider: () -> SecretKey,
    private val atomicReplace: (File, File) -> Unit,
    private val limits: LiveTvSnapshotLimits = LiveTvSnapshotLimits(),
) : LiveTvSnapshotCache {
    private val lock = Any()
    private var resetEpoch = 0L
    private val profileEpochs = mutableMapOf<Int, Long>()
    private val publications = mutableMapOf<Int, Long>()
    private val unavailableProfiles = mutableSetOf<Int>()
    private var initialized = false

    override fun read(profileId: Int, signature: String, nowMillis: Long): LiveTvSnapshot? {
        if (profileId <= 0 || !snapshotSignaturePattern.matches(signature) || nowMillis < 0) return null
        val target = target(profileId)
        val opened = try {
            synchronized(lock) {
                initializeLocked()
                if (profileId in unavailableProfiles || !target.isFile) return null
                val length = target.length()
                if (length !in 37..limits.maxFileBytes.toLong()) {
                    unavailableProfiles += profileId
                    deleteQuietly(target)
                    return null
                }
                OpenSnapshot(FileInputStream(target), length,
                    resetEpoch to profileEpochs.getOrDefault(profileId, 0L), publications.getOrDefault(profileId, 0L))
            }
        } catch (_: Exception) {
            return null
        }
        try {
            val result = opened.input.use { file ->
                val boundedFile = LimitedInputStream(file, limits.maxFileBytes.toLong())
                val header = DataInputStream(boundedFile)
                require(header.readInt() == SNAPSHOT_MAGIC)
                val schema = header.readInt()
                require(schema in 1..LIVE_TV_SNAPSHOT_SCHEMA)
                require(header.readUnsignedByte() == IV_BYTES)
                val iv = ByteArray(IV_BYTES).also(header::readFully)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                    init(Cipher.DECRYPT_MODE, keyProvider(), GCMParameterSpec(128, iv))
                    updateAAD(aad(profileId, schema))
                }
                val plaintext = decryptAuthenticatedSnapshot(boundedFile, cipher, opened.length)
                try {
                    CacheInputStream(LimitedInputStream(ByteArrayInputStream(plaintext), plaintext.size.toLong())).use { input ->
                        val decoded = decode(input, nowMillis, schema)
                        require(input.read() == -1)
                        // Older guides were merged across providers. Keep station identities for bookmark migration.
                        if (schema == 1) decoded.copy(programs = emptyMap(), guideCoverageEndMillis = null,
                            lastSuccessfulRefreshMillis = null) else decoded
                    }
                } finally {
                    plaintext.fill(0)
                }
            }
            require(result.configSignature == signature)
            require(result.savedAtMillis > 0 && result.savedAtMillis <= nowMillis)
            require(nowMillis - result.savedAtMillis <= limits.maxAgeMillis)
            require(result.lastSuccessfulRefreshMillis == null || result.lastSuccessfulRefreshMillis in 1..result.savedAtMillis)
            return synchronized(lock) { result.takeIf { readStillCurrent(profileId, opened) } }
        } catch (_: Exception) {
            synchronized(lock) {
                // A failed old read must never delete a replacement committed during decoding.
                if (readStillCurrent(profileId, opened)) {
                    unavailableProfiles += profileId
                    deleteQuietly(target)
                }
            }
            return null
        }
    }

    private data class OpenSnapshot(val input: FileInputStream, val length: Long, val epoch: Pair<Long, Long>, val publication: Long)

    override fun prepareWrite(profileId: Int, snapshot: LiveTvSnapshot): PreparedLiveTvSnapshot? {
        if (profileId <= 0) return null
        val captured = synchronized(lock) {
            initializeLocked()
            resetEpoch to profileEpochs.getOrDefault(profileId, 0L)
        }
        var temporary: File? = null
        try {
            require(snapshotSignaturePattern.matches(snapshot.configSignature) && snapshot.savedAtMillis > 0)
            require(snapshot.lastSuccessfulRefreshMillis == null || snapshot.lastSuccessfulRefreshMillis in 1..snapshot.savedAtMillis)
            require(snapshot.channels.size <= limits.maxChannels && snapshot.programs.size <= limits.maxChannels)
            require(snapshot.programs.values.sumOf { it.size.toLong() } <= limits.maxPrograms)
            if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cache unavailable")
            temporary = File(directory, "profile-$profileId-${UUID.randomUUID()}.tmp")
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, keyProvider())
                updateAAD(aad(profileId))
            }
            val iv = cipher.iv
            require(iv.size == IV_BYTES)
            FileOutputStream(temporary).use { file ->
                val limited = LimitedOutputStream(file, limits.maxFileBytes.toLong())
                val header = DataOutputStream(limited)
                header.writeInt(SNAPSHOT_MAGIC); header.writeInt(LIVE_TV_SNAPSHOT_SCHEMA)
                header.writeByte(iv.size); header.write(iv)
                // Closing the cipher writes the GCM tag without closing the file before fsync.
                val nonClosing = object : FilterOutputStream(limited) {
                    override fun write(bytes: ByteArray, offset: Int, length: Int) = out.write(bytes, offset, length)
                    override fun close() = flush()
                }
                DataOutputStream(BufferedOutputStream(CipherOutputStream(nonClosing, cipher))).use { encode(it, snapshot) }
                file.fd.sync()
            }
            val preparedFile = requireNotNull(temporary)
            return synchronized(lock) {
                if (!epochMatches(profileId, captured)) {
                    deleteQuietly(preparedFile)
                    null
                } else PreparedFile(profileId, captured, preparedFile)
            }
        } catch (_: Exception) {
            temporary?.let(::deleteQuietly)
            return null
        }
    }

    override fun removeProfile(profileId: Int) = synchronized(lock) {
        if (profileId <= 0) return@synchronized
        profileEpochs[profileId] = profileEpochs.getOrDefault(profileId, 0L) + 1
        unavailableProfiles += profileId
        deleteQuietly(target(profileId))
        files().filter { it.name.startsWith("profile-$profileId-") && snapshotTemporaryPattern.matches(it.name) }.forEach(::deleteQuietly)
    }

    override fun clear() = synchronized(lock) {
        resetEpoch++
        profileEpochs.clear()
        files().filter { snapshotTargetPattern.matches(it.name) || snapshotTemporaryPattern.matches(it.name) }.forEach { file ->
            file.name.removePrefix("profile-").substringBefore('-').substringBefore('.').toIntOrNull()?.let { unavailableProfiles += it }
            deleteQuietly(file)
        }
    }

    private inner class PreparedFile(
        private val profileId: Int,
        private val epoch: Pair<Long, Long>,
        private val temporary: File,
    ) : PreparedLiveTvSnapshot {
        private var consumed = false
        override fun commit(): Boolean = synchronized(lock) {
            if (consumed) return@synchronized false
            consumed = true
            try {
                if (!epochMatches(profileId, epoch) || !temporary.isFile) return@synchronized false
                atomicReplace(temporary, target(profileId))
                publications[profileId] = publications.getOrDefault(profileId, 0L) + 1
                unavailableProfiles -= profileId
                true
            } catch (_: Exception) {
                false
            } finally {
                deleteQuietly(temporary)
            }
        }

        override fun discard() = synchronized(lock) {
            consumed = true
            deleteQuietly(temporary)
        }
    }

    private fun encode(output: DataOutputStream, snapshot: LiveTvSnapshot) {
        output.text(snapshot.configSignature)
        output.writeLong(snapshot.savedAtMillis)
        output.writeLong(snapshot.lastSuccessfulRefreshMillis ?: -1L)
        output.writeInt(snapshot.channels.size)
        val channelIds = HashSet<String>()
        snapshot.channels.forEach { channel ->
            require(channelIds.add(channel.id) && channel.headers.size <= MAX_HEADERS)
            output.text(channel.id); output.text(channel.name); output.text(channel.streamUrl)
            output.nullableText(channel.logoUrl); output.nullableText(channel.group); output.nullableText(channel.sourceId)
            output.writeInt(channel.headers.size)
            channel.headers.forEach { (key, value) -> output.text(key); output.text(value) }
            output.nullableText(channel.epgId); output.nullableText(channel.stalkerCommand); output.nullableText(channel.streamType)
        }
        output.writeInt(snapshot.programs.size)
        snapshot.programs.forEach { (id, programs) ->
            require(id in channelIds)
            output.text(id); output.writeInt(programs.size)
            programs.forEach { program ->
                output.text(program.title); output.writeLong(program.startMillis); output.writeLong(program.endMillis)
                output.nullableText(program.description); output.nullableText(program.category); output.nullableText(program.imageUrl)
            }
        }
        // Added in schema 3 so a warm start can explain partial playlist imports.
        require(snapshot.skippedPlaylistEntries.size <= limits.maxChannels)
        output.writeInt(snapshot.skippedPlaylistEntries.size)
        snapshot.skippedPlaylistEntries.forEach { (id, count) ->
            require(count > 0)
            output.text(id)
            output.writeInt(count)
        }
    }

    private fun decode(input: CacheInputStream, nowMillis: Long, schema: Int): LiveTvSnapshot {
        val signature = input.text()
        val savedAt = input.readLong()
        val lastRefresh = input.readLong().takeUnless { it == -1L }
        val channels = ArrayList<LiveTvChannel>()
        val channelIds = HashSet<String>()
        repeat(input.count(limits.maxChannels)) {
            val id = input.text()
            require(channelIds.add(id))
            val name = input.text(); val streamUrl = input.text()
            val logo = input.nullableText(); val group = input.nullableText(); val source = input.nullableText()
            val headers = linkedMapOf<String, String>()
            repeat(input.count(MAX_HEADERS)) { require(headers.put(input.text(), input.text()) == null) }
            channels += LiveTvChannel(id, name, streamUrl, logo, group, source, headers,
                input.nullableText(), input.nullableText(), input.nullableText())
        }
        var programCount = 0
        var guideCoverageEndMillis: Long? = null
        val programs = linkedMapOf<String, List<LiveTvProgram>>()
        val seenGuideIds = HashSet<String>()
        val from = (nowMillis - GUIDE_PAST_MILLIS).coerceAtLeast(0)
        val until = if (nowMillis > Long.MAX_VALUE - GUIDE_FUTURE_MILLIS) Long.MAX_VALUE else nowMillis + GUIDE_FUTURE_MILLIS
        repeat(input.count(limits.maxChannels)) {
            val id = input.text()
            require(id in channelIds && seenGuideIds.add(id))
            val count = input.count(limits.maxPrograms - programCount)
            programCount += count
            val entries = ArrayList<LiveTvProgram>()
            repeat(count) {
                val title = input.text(); val starts = input.readLong(); val ends = input.readLong()
                val description = input.nullableText(); val category = input.nullableText(); val image = input.nullableText()
                guideCoverageEndMillis = maxOf(guideCoverageEndMillis ?: Long.MIN_VALUE, ends)
                if (ends > starts && ends > from && starts <= until) {
                    entries += LiveTvProgram(title, starts, ends, description, category, image)
                }
            }
            if (entries.isNotEmpty()) programs[id] = entries.sortedBy { it.startMillis }
        }
        val skipped = buildMap {
            if (schema >= 3) repeat(input.count(limits.maxChannels)) {
                val id = input.text()
                val count = input.readInt()
                require(count > 0 && put(id, count) == null)
            }
        }
        return LiveTvSnapshot(signature, savedAt, channels, programs, lastRefresh, guideCoverageEndMillis, skipped)
    }

    private fun DataOutputStream.text(value: String) {
        val count = utf8ByteCount(value, limits.maxTextBytes)
        writeInt(count)
        write(value.toByteArray(Charsets.UTF_8))
    }
    private fun DataOutputStream.nullableText(value: String?) {
        writeBoolean(value != null)
        if (value != null) text(value)
    }
    private fun CacheInputStream.text(): String {
        val length = count(limits.maxTextBytes)
        require(length <= remaining)
        val bytes = ByteArray(length)
        readFully(bytes)
        return Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    }
    private fun CacheInputStream.nullableText(): String? = if (readBoolean()) text() else null
    private fun CacheInputStream.count(maximum: Int): Int = readInt().also { require(it in 0..maximum) }
    private fun target(profileId: Int) = File(directory, "profile-$profileId.bin")
    private fun initializeLocked() {
        if (initialized) return
        // A killed process cannot discard its prepared ciphertext; reap only our UUID temp names.
        files().filter { snapshotTemporaryPattern.matches(it.name) }.forEach(::deleteQuietly)
        initialized = true
    }
    private fun files(): List<File> = runCatching { directory.listFiles()?.toList().orEmpty() }.getOrDefault(emptyList())
    private fun deleteQuietly(file: File) { runCatching { file.delete() } }
    private fun epochMatches(profileId: Int, epoch: Pair<Long, Long>) =
        epoch.first == resetEpoch && epoch.second == profileEpochs.getOrDefault(profileId, 0L)
    private fun readStillCurrent(profileId: Int, opened: OpenSnapshot) =
        epochMatches(profileId, opened.epoch) && publications.getOrDefault(profileId, 0L) == opened.publication && profileId !in unavailableProfiles
    private fun aad(profileId: Int, schema: Int = LIVE_TV_SNAPSHOT_SCHEMA): ByteArray = ByteBuffer.allocate(12)
        .putInt(SNAPSHOT_MAGIC).putInt(schema).putInt(profileId).array()
}

/**
 * CipherInputStream feeds 512-byte updates and repeatedly grows its output buffer
 * while AndroidKeyStore GCM withholds plaintext until authentication. Feed larger
 * chunks directly instead, retaining bounded output without decoding it before
 * doFinal has authenticated the complete ciphertext. The schema/AAD are unchanged.
 */
private fun decryptAuthenticatedSnapshot(input: InputStream, cipher: Cipher, fileLength: Long): ByteArray {
    val expectedPlaintextBytes = Math.toIntExact(fileLength - 37L)
    var remainingCiphertextBytes = fileLength - 21L
    val chunk = ByteArray(SNAPSHOT_CIPHER_CHUNK_BYTES)
    val parts = ArrayList<ByteArray>()
    var totalOutputBytes = 0
    fun retain(bytes: ByteArray?) {
        if (bytes == null || bytes.isEmpty()) return
        if (bytes.size > expectedPlaintextBytes - totalOutputBytes) {
            bytes.fill(0)
            throw IOException("Cache size limit")
        }
        totalOutputBytes += bytes.size
        parts += bytes
    }
    try {
        while (remainingCiphertextBytes > 0) {
            val count = input.read(chunk, 0, minOf(chunk.size.toLong(), remainingCiphertextBytes).toInt())
            if (count <= 0) throw IOException("Incomplete cache")
            remainingCiphertextBytes -= count
            retain(cipher.update(chunk, 0, count))
        }
        require(input.read() == -1)
        retain(cipher.doFinal()) // No payload decoding or publication before tag verification.
        require(totalOutputBytes == expectedPlaintextBytes)
        // AndroidKeyStore and SunJCE GCM normally return one authenticated final
        // array. Other providers may return interim output, kept private above.
        if (parts.size == 1) return parts.removeAt(0)
        return ByteArray(totalOutputBytes).also { result ->
            var offset = 0
            parts.forEach { bytes -> bytes.copyInto(result, offset); offset += bytes.size }
        }
    } finally {
        chunk.fill(0)
        parts.forEach { it.fill(0) }
    }
}

private class LimitedOutputStream(output: OutputStream, private val limit: Long) : FilterOutputStream(output) {
    private var count = 0L
    override fun write(value: Int) { reserve(1); out.write(value) }
    override fun write(bytes: ByteArray, offset: Int, length: Int) { reserve(length); out.write(bytes, offset, length) }
    private fun reserve(length: Int) {
        if (length < 0 || count > limit - length) throw IOException("Cache size limit")
        count += length
    }
}

private class LimitedInputStream(input: InputStream, private val limit: Long) : FilterInputStream(input) {
    private var count = 0L
    val remaining: Long get() = limit - count
    override fun read(): Int {
        val value = `in`.read()
        if (value >= 0) reserve(1)
        return value
    }
    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
        val read = `in`.read(bytes, offset, length)
        if (read > 0) reserve(read)
        return read
    }
    private fun reserve(length: Int) {
        if (count > limit - length) throw IOException("Cache size limit")
        count += length
    }
}

private class CacheInputStream(private val limited: LimitedInputStream) : DataInputStream(limited) {
    val remaining: Long get() = limited.remaining
}

private fun utf8ByteCount(value: String, maximum: Int): Int {
    var bytes = 0
    var index = 0
    while (index < value.length) {
        val character = value[index++]
        bytes += when {
            character.code < 0x80 -> 1
            character.code < 0x800 -> 2
            character.isHighSurrogate() -> { require(index < value.length && value[index++].isLowSurrogate()); 4 }
            character.isLowSurrogate() -> throw IOException("Invalid cache text")
            else -> 3
        }
        require(bytes <= maximum)
    }
    return bytes
}
