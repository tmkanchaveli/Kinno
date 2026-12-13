package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.debrid.withPreparedStream
import com.nuvio.tv.core.streams.StreamBadgeUpdates
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.ui.navigation.pickerReturnKey
import com.nuvio.tv.ui.screens.stream.groupStreamPickerRows
import com.nuvio.tv.ui.screens.stream.withPickerSidecarsFrom
import kotlinx.coroutines.Job

internal data class PlayerStreamChoice(
    val stream: Stream,
    val key: String,
    val backupNumber: Int = 0,
    val backupCount: Int = 0
)

/** Repository rows retain their original delivery identity after decoration or link preparation. */
class PlayerStreamResults private constructor(
    private val pageSize: Int,
    private val pageLimit: Int,
    private val owner: Job?,
    internal val originals: List<Stream>,
    private val preparedLinks: Map<Stream, Stream>,
    val streams: List<Stream>,
    val selectedAddon: String?
) {
    private val filtered = if (selectedAddon == null) streams else streams.filter { it.addonName == selectedAddon }
    val visible: List<Stream> = if (filtered.size <= pageLimit) filtered else filtered.subList(0, pageLimit)

    internal fun pickerChoices(): List<PlayerStreamChoice> {
        val keys = visibleKeys()
        return buildList {
            for (row in groupStreamPickerRows(visible)) {
                add(PlayerStreamChoice(visible[row.primaryIndex], keys[row.primaryIndex]))
                row.backupIndices.forEachIndexed { number, index ->
                    add(PlayerStreamChoice(visible[index], keys[index], number + 1, row.backupIndices.size))
                }
            }
        }
    }

    internal fun playable(choice: PlayerStreamChoice): Stream = choice.stream.withPickerSidecarsFrom(filtered)

    /** A resolved URL or badge update must keep the original lazy-list node and its D-pad focus. */
    internal fun visibleKeys(): List<String> {
        val seen = mutableMapOf<String, Int>()
        return originals.asSequence()
            .filter { selectedAddon == null || it.addonName == selectedAddon }
            .take(pageLimit)
            .map { stream ->
                val base = stream.pickerReturnKey()
                val occurrence = seen.getOrDefault(base, 0)
                seen[base] = occurrence + 1
                if (occurrence == 0) base else "$base:$occurrence"
            }.toList()
    }

    internal fun begin(request: Job, clear: Boolean): PlayerStreamResults =
        if (clear) PlayerStreamResults(pageSize, pageSize, request, emptyList(), emptyMap(), emptyList(), null)
        else PlayerStreamResults(pageSize, pageLimit, request, originals, preparedLinks, streams, selectedAddon)

    internal fun owns(request: Job): Boolean = owner === request && request.isActive

    internal fun receive(incoming: List<Stream>, resume: Boolean): PlayerStreamResults {
        val merged = if (resume) mergeSourceStreams(originals, incoming) else incoming
        return withRows(StreamBadgeUpdates.fromCache(originals).applyTo(merged), preparedLinks)
    }

    internal fun applyBadges(updates: StreamBadgeUpdates): PlayerStreamResults =
        withRows(updates.applyTo(originals), preparedLinks)

    internal fun prepared(original: Stream, playable: Stream): PlayerStreamResults =
        withRows(originals, preparedLinks + (original to playable))

    private fun withRows(rows: List<Stream>, links: Map<Stream, Stream>): PlayerStreamResults {
        if (rows == originals && links == preparedLinks) return this
        val presented = links.entries.fold(rows) { current, (original, prepared) ->
            current.withPreparedStream(original, prepared, onlyUnresolved = true)
        }
        return PlayerStreamResults(pageSize, pageLimit, owner, rows, links, presented, selectedAddon)
    }

    internal fun selectAddon(addonName: String?): PlayerStreamResults =
        PlayerStreamResults(pageSize, pageSize, owner, originals, preparedLinks, streams, addonName)

    internal fun nextPage(): PlayerStreamResults {
        if (visible.size >= filtered.size) return this
        return PlayerStreamResults(pageSize, pageLimit + pageSize, owner, originals, preparedLinks, streams, selectedAddon)
    }

    companion object {
        private val emptySources = empty(100)
        private val emptyEpisodes = empty(Int.MAX_VALUE)
        internal fun sources() = emptySources
        internal fun episodes() = emptyEpisodes
        private fun empty(pageSize: Int) =
            PlayerStreamResults(pageSize, pageSize, null, emptyList(), emptyMap(), emptyList(), null)
    }
}

/**
 * Merge fresh stream results with previously cached streams.
 * Refresh each delivery in place. A torrent may have several independent HTTP mirrors.
 */
internal fun mergeSourceStreams(cached: List<Stream>, fresh: List<Stream>): List<Stream> {
    val merged = LinkedHashMap<Pair<SourceDelivery, Int>, Stream>()
    fun add(rows: List<Stream>) {
        val occurrences = mutableMapOf<SourceDelivery, Int>()
        rows.forEach { stream ->
            val delivery = SourceDelivery(stream.addonName, stream.pluginSourceName,
                stream.getStreamUrl() ?: stream.externalUrl ?: stream.ytId ?: stream.getEffectiveInfoHash() ?: stream.stableKey(),
                stream.getEffectiveFileIdx(), stream.behaviorHints?.filename, stream.behaviorHints?.proxyHeaders,
                stream.clientResolve?.service)
            val index = occurrences[delivery] ?: 0
            occurrences[delivery] = index + 1
            merged[delivery to index] = stream
        }
    }
    add(cached)
    add(fresh)
    return merged.values.toList()
}

private data class SourceDelivery(
    val addon: String, val plugin: String?, val route: String, val fileIndex: Int?,
    val filename: String?, val headers: com.nuvio.tv.domain.model.ProxyHeaders?, val service: String?
)
