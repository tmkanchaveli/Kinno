package com.nuvio.tv.ui.screens.player

import android.content.Context
import com.nuvio.tv.domain.model.Stream
import okio.ByteString.Companion.encodeUtf8

/** Observations apply to an exact route within an equivalent picker group. */
internal class StreamStartupHistory(context: Context) {
    private val preferences = context.getSharedPreferences("vod-startup-history-v1", Context.MODE_PRIVATE)

    fun rank(streams: List<Stream>): List<Stream> {
        val now = System.currentTimeMillis()
        return streams.sortedByDescending { score(streamStartupHistoryKey(it), now) }
    }

    fun record(stream: Stream, succeeded: Boolean) = synchronized(lock) {
        val now = System.currentTimeMillis()
        val key = streamStartupHistoryKey(stream)
        val previous = score(key, now)
        val updated = previous * 0.75 + if (succeeded) 0.25 else 0.0
        val edit = preferences.edit().putString(key, "$now:$updated")
        val entries = preferences.all
        if (entries.size >= MAX_ENTRIES && key !in entries) {
            entries.entries.sortedBy { it.value.toString().substringBefore(':').toLongOrNull() ?: 0L }
                .take(entries.size - MAX_ENTRIES + 1).forEach { edit.remove(it.key) }
        }
        edit.apply()
    }

    private fun score(key: String, now: Long): Double {
        val entry = preferences.getString(key, null) ?: return 0.5
        val timestamp = entry.substringBefore(':').toLongOrNull() ?: return 0.5
        val stored = entry.substringAfter(':').toDoubleOrNull()?.takeIf { it in 0.0..1.0 } ?: return 0.5
        val age = now - timestamp
        if (age !in 0..MAX_AGE_MS) return 0.5
        return 0.5 + (stored - 0.5) * (1.0 - age.toDouble() / MAX_AGE_MS)
    }

    private companion object {
        val lock = Any()
        const val MAX_ENTRIES = 128
        const val MAX_AGE_MS = 14L * 24 * 60 * 60 * 1_000
    }
}

internal fun streamStartupHistoryKey(stream: Stream): String {
    val headers = stream.behaviorHints?.proxyHeaders
    val parts = buildList<String?> {
        add(stream.addonName)
        add(stream.pluginSourceName)
        add(stream.getStreamUrl())
        add(stream.getEffectiveInfoHash())
        add(stream.getEffectiveFileIdx()?.toString())
        for ((name, value) in headers?.request.orEmpty().toSortedMap()) {
            add(name)
            add(value)
        }
        if (!headers?.response.isNullOrEmpty()) {
            // Null cannot occur in either header map. Keep earlier request-only keys intact.
            add(null)
            for ((name, value) in headers?.response.orEmpty().toSortedMap()) {
                add(name)
                add(value)
            }
        }
    }
    return parts.joinToString("") { if (it == null) "-:" else "${it.length}:$it" }.encodeUtf8().sha256().hex()
}
