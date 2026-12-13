package com.nuvio.tv.ui.screens.player.autosync

import android.content.Context
import okio.ByteString.Companion.encodeUtf8

/** Stores only a digest, a timestamp and the speech alignment for an exact video route and subtitle body. */
internal class SavedSubtitleOffset(
    context: Context,
    source: String,
    headers: Map<String, String>,
    audioLanguage: String?,
    subtitleUrl: String,
) {
    private val preferences = context.getSharedPreferences("subtitle-offsets-v1", Context.MODE_PRIVATE)
    private val key = (
        listOf(source, audioLanguage.orEmpty(), subtitleUrl) +
            headers.toSortedMap().flatMap { (name, value) -> listOf(name, value) }
        ).joinToString("") { "${it.length}:$it" }.encodeUtf8().sha256().hex()

    private val saved = preferences.getString(key, null)?.split(':', limit = 6)
        ?.takeIf { it.size == 6 }
        ?.takeIf {
            val timestamp = it[0].toLongOrNull() ?: return@takeIf false
            System.currentTimeMillis() - timestamp in 0..MAX_AGE_MS
        }

    val hasSavedOffset: Boolean get() = saved != null

    fun find(body: String): AutoSyncDelayOnlyAlignment? {
        val parts = saved ?: return null
        if (parts[1] != body.encodeUtf8().sha256().hex()) return null
        return AutoSyncDelayOnlyAlignment(
            offsetMs = parts[2].toDoubleOrNull() ?: return null,
            score = parts[3].toDoubleOrNull() ?: return null,
            margin = parts[4].toDoubleOrNull() ?: return null,
            segmentsPassed = parts[5].toIntOrNull() ?: return null,
        )
    }

    fun save(body: String, timeline: AutoSyncTimelineRetimeResult) = synchronized(lock) {
        val timestamp = System.currentTimeMillis()
        val digest = body.encodeUtf8().sha256().hex()
        val record = listOf(timestamp, digest, timeline.alignmentInterceptMs, timeline.activityScore,
            timeline.activityMargin, timeline.coverageSegmentsPassed).joinToString(":")
        val edit = preferences.edit().putString(key, record)
        val entries = preferences.all
        if (entries.size >= MAX_ENTRIES && key !in entries) {
            entries.entries.sortedBy { it.value.toString().substringBefore(':').toLongOrNull() ?: 0L }
                .take(entries.size - MAX_ENTRIES + 1).forEach { edit.remove(it.key) }
        }
        edit.apply()
    }

    private companion object {
        val lock = Any()
        const val MAX_ENTRIES = 64
        const val MAX_AGE_MS = 14L * 24 * 60 * 60 * 1_000
    }
}
