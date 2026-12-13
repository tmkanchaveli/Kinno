package com.nuvio.tv.core.tmdb

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/** A deliberately narrow public-data schema: TV id, network ids, and fetch time only. */
internal data class PersistedNetworkMembership(val networkIds: Set<Int>, val storedAt: Long)

internal class TmdbNetworkMembershipDiskCache(private val file: File) {
    fun read(): Map<Int, PersistedNetworkMembership> = try {
        if (!file.isFile || file.length() > 256 * 1024) emptyMap()
        else DataInputStream(file.inputStream().buffered()).use { input ->
            check(input.readInt() == MAGIC)
            val count = input.readInt().also { check(it in 0..500) }
            buildMap {
                repeat(count) {
                    val id = input.readInt().also { check(it > 0) }
                    val storedAt = input.readLong()
                    val networkCount = input.readInt().also { check(it in 0..64) }
                    val networks = buildSet {
                        repeat(networkCount) { add(input.readInt().also { check(it > 0) }) }
                    }
                    put(id, PersistedNetworkMembership(networks, storedAt))
                }
                check(input.read() == -1)
            }
        }
    } catch (_: Exception) {
        emptyMap() // A disposable cache must never break network discovery.
    }

    fun write(entries: Map<Int, PersistedNetworkMembership>) {
        val temporary = File(file.parentFile, "${file.name}.tmp")
        try {
            file.parentFile?.mkdirs()
            val bounded = entries.entries.toList().takeLast(500).filter { it.value.networkIds.size <= 64 }
            DataOutputStream(temporary.outputStream().buffered()).use { output ->
                output.writeInt(MAGIC)
                output.writeInt(bounded.size)
                bounded.forEach { (id, entry) ->
                    output.writeInt(id)
                    output.writeLong(entry.storedAt)
                    output.writeInt(entry.networkIds.size)
                    entry.networkIds.sorted().forEach(output::writeInt)
                }
            }
            if (!temporary.renameTo(file)) {
                file.delete()
                temporary.renameTo(file)
            }
        } catch (_: Exception) {
            // Best effort; only the cache can be lost, never settings or credentials.
        } finally {
            temporary.delete()
        }
    }

    fun clear() {
        file.delete()
        File(file.parentFile, "${file.name}.tmp").delete()
    }

    private companion object { const val MAGIC = 0x4E574D31 }
}
