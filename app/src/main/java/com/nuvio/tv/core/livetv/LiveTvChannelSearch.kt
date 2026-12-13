/*
 * Search ordering informed by NuvioPlusIPTV-Mobile (GPL-3.0),
 * commit 5bcbe67c6213665509997664efaf9d324d30c761,
 * features/livetv/ui/LiveTvViewState.kt. Kinno keeps its own models and scopes.
 */
package com.nuvio.tv.core.livetv

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext

internal data class LiveTvSearchRequest(
    val channels: List<LiveTvChannel>,
    val query: String,
    val contextKey: String,
)

internal data class LiveTvSearchResult(
    val request: LiveTvSearchRequest,
    val channels: List<LiveTvChannel>,
) {
    /** A result belongs to one source snapshot, profile and query, even during a rebuild. */
    fun matches(current: LiveTvSearchRequest): Boolean =
        request.channels === current.channels && request.query == current.query &&
            request.contextKey == current.contextKey
}

/** One immutable name index per current channel snapshot, never a cache of previous profiles. */
internal class LiveTvChannelSearchIndex private constructor(private val entries: List<Entry>) {
    private data class Entry(
        val channel: LiveTvChannel,
        val position: Int,
        val name: String,
        val identityName: String,
        val matchName: String,
        val group: String,
        val quality: Int,
    )

    fun search(query: String, includeGroups: Boolean = false, checkCancelled: () -> Unit = {}): List<LiveTvChannel> {
        if (query.isBlank()) return entries.map { it.channel }
        val queryName = normalize(query)
        if (queryName.isEmpty()) return emptyList()
        val cleanedQuery = removeQuality(queryName).ifEmpty { queryName }
        val ranked = ArrayList<Pair<Entry, Int>>()
        entries.forEachIndexed { index, entry ->
            if (index % 64 == 0) checkCancelled()
            val rawMatch = entry.name.contains(queryName)
            val cleanedMatch = entry.matchName.contains(cleanedQuery)
            val tier = when {
                !rawMatch && !cleanedMatch -> if (includeGroups && entry.group.contains(queryName)) 4 else -1
                entry.matchName == cleanedQuery || entry.name == queryName -> 0
                entry.matchName.startsWith(cleanedQuery) -> 1
                entry.matchName.contains(" $cleanedQuery") -> 2
                else -> 3
            }
            if (tier >= 0) ranked += entry to tier
        }
        var comparisons = 0
        ranked.sortWith { left, right ->
            if (comparisons++ % 256 == 0) checkCancelled()
            val tier = left.second.compareTo(right.second)
            val identity = left.first.identityName.compareTo(right.first.identityName)
            when {
                tier != 0 -> tier
                identity != 0 -> identity
                left.first.quality != right.first.quality -> left.first.quality.compareTo(right.first.quality)
                else -> left.first.position.compareTo(right.first.position)
            }
        }
        checkCancelled()
        return ranked.map { it.first.channel }
    }

    companion object {
        private val qualityWords = setOf("hd", "fhd", "uhd", "sd", "4k", "hevc", "h265", "backup", "1080p", "720p", "2160p")

        fun build(channels: List<LiveTvChannel>, checkCancelled: () -> Unit = {}): LiveTvChannelSearchIndex {
            val entries = ArrayList<Entry>(channels.size)
            channels.forEachIndexed { position, channel ->
                if (position % 64 == 0) checkCancelled()
                val name = normalize(channel.name)
                val identity = removeQuality(name).ifEmpty { name }
                // A short provider region prefix is presentation, but is kept in identityName:
                // US: TNT and UK: TNT never quality-sort as if they were the same channel.
                val delimiter = channel.name.indexOfFirst { it == ':' || it == '|' }
                val prefix = channel.name.take(delimiter.coerceAtLeast(0)).trim()
                val displayName = if (delimiter >= 0 && prefix.length == 2 && prefix.all(Char::isLetter)) {
                    channel.name.substring(delimiter + 1)
                } else channel.name
                val match = removeQuality(normalize(displayName)).ifEmpty { name }
                val words = name.split(' ').toSet()
                val quality = when {
                    "backup" in words -> 5
                    words.any { it == "4k" || it == "uhd" || it == "2160p" } -> 0
                    words.any { it == "fhd" || it == "1080p" } -> 1
                    words.any { it == "hd" || it == "720p" || it == "hevc" || it == "h265" } -> 2
                    "sd" in words -> 4
                    else -> 3
                }
                entries += Entry(channel, position, name, identity, match, normalize(channel.group.orEmpty()), quality)
            }
            checkCancelled()
            return LiveTvChannelSearchIndex(entries)
        }

        private fun normalize(value: String): String = buildString(value.length) {
            var separator = false
            for (character in value.lowercase()) {
                if (character.isLetterOrDigit()) {
                    if (separator && isNotEmpty()) append(' ')
                    append(character)
                    separator = false
                } else separator = true
            }
        }

        private fun removeQuality(value: String): String =
            value.split(' ').filter { it.isNotEmpty() && it !in qualityWords }.joinToString(" ")
    }
}

/** Both indexing and sorting run off the UI thread; new queries cancel old work cooperatively. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun searchLiveTvChannels(
    requests: Flow<LiveTvSearchRequest>,
    includeGroups: Boolean = false,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
): Flow<LiveTvSearchResult> = flow {
    var indexedChannels: List<LiveTvChannel>? = null
    var indexedContext: String? = null
    var index: LiveTvChannelSearchIndex? = null
    emitAll(requests.mapLatest { request ->
        withContext(dispatcher) {
            val context = currentCoroutineContext()
            if (indexedChannels !== request.channels || indexedContext != request.contextKey) {
                // Release the previous profile before building a new index.
                index = null
                indexedChannels = null
                indexedContext = null
            }
            val result = if (request.query.isBlank()) request.channels else {
                val currentIndex = index ?: LiveTvChannelSearchIndex.build(request.channels) { context.ensureActive() }.also {
                    index = it
                    indexedChannels = request.channels
                    indexedContext = request.contextKey
                }
                currentIndex.search(request.query, includeGroups) { context.ensureActive() }
            }
            context.ensureActive()
            LiveTvSearchResult(request, result)
        }
    })
}

