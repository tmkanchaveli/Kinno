package com.nuvio.tv.ui.screens.player.autosync

import android.media.MediaDataSource
import android.os.SystemClock
import com.nuvio.tv.ui.screens.player.ForwardedStreamHeaders
import com.nuvio.tv.ui.screens.player.subtitleHttpClient
import okhttp3.HttpUrl
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** A small seekable window over the media, independent of the player's position and buffer. */
internal class AutoSyncAudioDataSource(
    private val url: HttpUrl,
    headers: Map<String, String>,
    private val deadlineMs: Long,
    private val checkActive: () -> Unit,
) : MediaDataSource() {
    private val blocks = LinkedHashMap<Long, ByteArray>(8, 0.75f, true)
    private var remainingBytes = 48 * 1024 * 1024
    private var length = -1L
    private val request = Request.Builder().url(url)
        .apply {
            val forwarded = headers.filterKeys { key ->
                key.lowercase() !in setOf("range", "host", "content-length", "accept-encoding", "connection")
            }
            forwarded.forEach { (name, value) -> header(name, value) }
            tag(
                ForwardedStreamHeaders::class.java,
                ForwardedStreamHeaders(url, forwarded.keys, forwarded.keys),
            )
        }
        .header("Accept-Encoding", "identity")
        .build()

    override fun getSize(): Long {
        if (length < 0) block(0L)
        return length
    }

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size == 0) return 0
        if (position < 0 || (length >= 0 && position >= length)) return -1
        val start = position - position % BLOCK_BYTES
        val bytes = block(start)
        val begin = (position - start).toInt()
        val count = minOf(size, bytes.size - begin)
        if (count <= 0) return -1
        bytes.copyInto(buffer, offset, begin, begin + count)
        return count
    }

    private fun block(start: Long): ByteArray {
        checkActive()
        blocks[start]?.let { return it }
        val remainingMs = deadlineMs - SystemClock.elapsedRealtime()
        val wanted = minOf(remainingBytes, BLOCK_BYTES)
        if (remainingMs <= 0 || wanted <= 0) throw IOException("Audio sample budget exhausted")
        val end = start + wanted - 1
        val ranged = request.newBuilder().header("Range", "bytes=$start-$end").build()
        val call = subtitleHttpClient.newCall(ranged)
        call.timeout().timeout(minOf(remainingMs, 2_500), TimeUnit.MILLISECONDS)
        val bytes = call.execute().use { response ->
            val range = response.header("Content-Range")?.let(RANGE::matchEntire)
            if (response.code != 206 || range == null) throw IOException("Media ranges unavailable")
            val (first, last, total) = range.destructured.toList().map(String::toLong)
            if (first != start || last !in start..end || last >= total || (length >= 0 && length != total)) {
                throw IOException("Unexpected media range")
            }
            val expected = (last - first + 1L).toInt()
            val result = ByteArray(expected)
            val input = response.body?.byteStream() ?: throw IOException("Missing media bytes")
            var read = 0
            while (read < expected) {
                checkActive()
                val count = input.read(result, read, expected - read)
                if (count <= 0) throw IOException("Incomplete media range")
                read += count
            }
            length = total
            remainingBytes -= read
            result
        }
        blocks[start] = bytes
        if (blocks.size > 6) blocks.remove(blocks.keys.first())
        return bytes
    }

    override fun close() = blocks.clear()

    private companion object {
        const val BLOCK_BYTES = 384 * 1024
        val RANGE = Regex("""bytes (\d+)-(\d+)/(\d+)""")
    }
}
