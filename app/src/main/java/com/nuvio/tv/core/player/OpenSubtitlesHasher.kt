package com.nuvio.tv.core.player

import com.nuvio.tv.ui.screens.player.PlayerMediaSourceFactory
import com.nuvio.tv.ui.screens.player.PlayerPlaybackNetworking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.InputStream

/**
 * Calculates the OpenSubtitles file hash for a video stream.
 * Algorithm: hash = fileSize + sum of first 64KB longs + sum of last 64KB longs (little-endian)
 * https://trac.opensubtitles.org/projects/opensubtitles/wiki/HashSourceCodes
 */
object OpenSubtitlesHasher {

    private const val CHUNK_SIZE = 65536L // 64 KB
    private const val LONG_SIZE = 8

    data class Result(val hash: String?, val fileSize: Long)

    suspend fun inspect(
        url: String,
        headers: Map<String, String>,
        requiresHash: Boolean,
        knownFileSize: Long?,
        mimeType: String?,
        client: OkHttpClient = PlayerPlaybackNetworking.createHttpClient(headers, streamUrl = url)
    ): Result? = withContext(Dispatchers.IO) {
        if (isAdaptiveManifest(mimeType) || (!requiresHash && knownFileSize != null)) return@withContext null
        try {
            val fileSize = getContentLength(url, headers, client, requiresHash) ?: return@withContext null
            if (!requiresHash) return@withContext Result(null, fileSize)
            if (fileSize < CHUNK_SIZE * 2) return@withContext null

            var hash = fileSize
            hash += readChunkSum(url, headers, offset = 0, length = CHUNK_SIZE, client = client)
            hash += readChunkSum(url, headers, offset = fileSize - CHUNK_SIZE, length = CHUNK_SIZE, client = client)

            Result(
                hash = "%016x".format(hash),
                fileSize = fileSize
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun getContentLength(
        url: String,
        headers: Map<String, String>,
        client: OkHttpClient,
        requiresHash: Boolean
    ): Long? {
        // Query the static probeInfoCache in PlayerMediaSourceFactory to bypass connection if possible
        try {
            val cacheInfo = PlayerMediaSourceFactory.getProbeInfo(url, headers)
            if (cacheInfo != null) {
                // If the stream doesn't accept range requests, we cannot calculate OpenSubtitles hash (which requires reading the end of the file).
                // Abort early to avoid throwing exceptions and wasting network calls.
                if (requiresHash && !cacheInfo.acceptsRanges) {
                    return null
                }
                if (cacheInfo.contentLength > 0L) {
                    return cacheInfo.contentLength
                }
            }
        } catch (_: Exception) {
            // Fallback to active network request if package/class is unresolved in tests or background scenarios
        }

        val requestBuilder = Request.Builder()
            .url(url)
            .head()
            .header("Accept-Encoding", "identity")
        headers.forEach { (k, v) ->
            if (!k.equals("Range", ignoreCase = true)) {
                requestBuilder.header(k, v)
            }
        }
        if (headers.none { it.key.equals("User-Agent", ignoreCase = true) }) {
            requestBuilder.header("User-Agent", PlayerMediaSourceFactory.DEFAULT_USER_AGENT)
        }

        return try {
            client.newCall(requestBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) return null
                if (isAdaptiveManifest(response.header("Content-Type"))) return null
                val encoding = response.header("Content-Encoding")
                if (encoding != null && !encoding.equals("identity", true)) return null
                // An origin may return a partial response to HEAD. Only its document total is
                // the file size. An encoded representation or an HLS/DASH manifest is not the film.
                if (response.code == 206 || response.header("Content-Range") != null) {
                    val match = contentRange.matchEntire(response.header("Content-Range").orEmpty()) ?: return null
                    val start = match.groupValues[1].toLongOrNull() ?: return null
                    val end = match.groupValues[2].toLongOrNull() ?: return null
                    val total = match.groupValues[3].toLongOrNull() ?: return null
                    return total.takeIf { end >= start && end < it }
                }
                response.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0 }
            }
        } catch (_: Exception) {
            null
        }
    }

    private val contentRange = Regex("""bytes (\d+)-(\d+)/(\d+)""", RegexOption.IGNORE_CASE)

    private fun isAdaptiveManifest(mimeType: String?): Boolean {
        val type = mimeType?.substringBefore(';')?.trim() ?: return false
        return type.endsWith("mpegurl", ignoreCase = true) || type.equals("application/dash+xml", true)
    }

    private fun readChunkSum(
        url: String,
        headers: Map<String, String>,
        offset: Long,
        length: Long,
        client: OkHttpClient
    ): Long {
        val requestBuilder = Request.Builder()
            .url(url)
            .get()
            .header("Range", "bytes=$offset-${offset + length - 1}")
        headers.forEach { (k, v) ->
            if (!k.equals("Range", ignoreCase = true)) {
                requestBuilder.header(k, v)
            }
        }
        if (headers.none { it.key.equals("User-Agent", ignoreCase = true) }) {
            requestBuilder.header("User-Agent", PlayerMediaSourceFactory.DEFAULT_USER_AGENT)
        }

        val request = requestBuilder.build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful && response.code != 206) return 0L
            val stream: InputStream = response.body?.byteStream() ?: return 0L
            val buf = ByteArray(LONG_SIZE)
            var sum = 0L
            var remaining = length
            while (remaining >= LONG_SIZE) {
                var read = 0
                while (read < LONG_SIZE) {
                    val n = stream.read(buf, read, LONG_SIZE - read)
                    if (n < 0) break
                    read += n
                }
                if (read < LONG_SIZE) break
                sum += buf.toLongLE()
                remaining -= LONG_SIZE
            }
            return sum
        }
    }

    private fun ByteArray.toLongLE(): Long {
        var v = 0L
        for (i in 0 until LONG_SIZE) v = v or ((this[i].toLong() and 0xFF) shl (i * 8))
        return v
    }
}
