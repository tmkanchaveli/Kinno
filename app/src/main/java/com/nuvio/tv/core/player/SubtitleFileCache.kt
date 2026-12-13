package com.nuvio.tv.core.player

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * Downloads subtitle files from remote URLs to local cache and provides
 * content:// URIs via FileProvider so external players can read them.
 */
@Singleton
class SubtitleFileCache @Inject constructor(
    @ApplicationContext private val context: Context,
    // Callers pass addon-provided subtitle URLs, so use the permissive addon client.
    // Keep it that way: anything routed through here inherits permissive TLS.
    @param:Named("addonPermissive") private val okHttpClient: OkHttpClient
) {
    private val cacheDir: File
        get() = File(context.cacheDir, SUBTITLE_CACHE_DIR).also { it.mkdirs() }

    /**
     * Downloads subtitle files and returns updated [SubtitleInput] list with
     * content:// URIs instead of HTTP URLs.
     *
     * Subtitles that fail to download are silently skipped (not included in result).
     * Returns null if no subtitles could be downloaded.
     */
    suspend fun cacheSubtitles(subtitles: List<SubtitleInput>): List<SubtitleInput>? = withContext(Dispatchers.IO) {
        if (subtitles.isEmpty()) return@withContext null
        val directory = cacheDir
        val cutoff = System.currentTimeMillis() - RETENTION_MS
        directory.listFiles()?.filter { it.isFile && it.lastModified() < cutoff }?.forEach { it.delete() }

        subtitles.mapNotNull { input ->
            try {
                downloadToCache(input, directory)?.let { input.copy(url = it.toString()) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // Provider-controlled URLs, labels and exception messages may contain credentials.
                Log.w(TAG, "Subtitle download failed (${error.javaClass.simpleName})")
                null
            }
        }.ifEmpty { null }
    }

    private fun downloadToCache(input: SubtitleInput, directory: File): Uri? {
        val request = Request.Builder().url(input.url).build()
        val text = okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                Log.w(TAG, "Subtitle download failed (HTTP ${response.code})")
                return null
            }
            val bytes = response.body?.bytes() ?: return null
            val decoded = SubtitleCharsetDetector.decode(bytes, languageHint = input.lang)
            com.nuvio.tv.ui.screens.player.SubtitleMojibakeSanitizer.sanitize(decoded).toString()
        }

        // A URI already granted to an external player must keep referring to the same track.
        val file = File.createTempFile("track-", ".${guessExtension(input.url)}", directory)
        try {
            file.writeText(text, Charsets.UTF_8)
            return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        } catch (error: Exception) {
            file.delete()
            throw error
        }
    }

    private fun guessExtension(url: String): String {
        val path = url.substringBefore('?').substringBefore('#').trimEnd('/')
        return when {
            path.endsWith(".vtt", ignoreCase = true) -> "vtt"
            path.endsWith(".ass", ignoreCase = true) -> "ass"
            path.endsWith(".ssa", ignoreCase = true) -> "ssa"
            path.endsWith(".ttml", ignoreCase = true) -> "ttml"
            path.endsWith(".dfxp", ignoreCase = true) -> "dfxp"
            else -> "srt"
        }
    }

    companion object {
        private const val TAG = "SubtitleFileCache"
        private const val SUBTITLE_CACHE_DIR = "subtitles"
        private const val RETENTION_MS = 24L * 60 * 60 * 1000
    }
}
