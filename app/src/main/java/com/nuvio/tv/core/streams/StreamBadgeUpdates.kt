package com.nuvio.tv.core.streams

import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBadge

/** Each match belongs to the precise stream snapshot submitted to the badge rules. */
internal class StreamBadgeUpdates private constructor(private val badges: Map<Stream, List<StreamBadge>>) {
    fun applyTo(streams: List<Stream>): List<Stream> = if (badges.isEmpty()) streams else streams.map { stream ->
        badges[stream]?.let { stream.copy(badges = it) } ?: stream
    }

    companion object {
        fun fromMatches(original: List<Stream>, decorated: List<Stream>): StreamBadgeUpdates {
            val changes = buildMap {
                original.zip(decorated).forEach { (input, result) ->
                    if (input.badges != result.badges) put(input, result.badges)
                }
            }
            return StreamBadgeUpdates(changes)
        }

        /** Repository refreshes can return an otherwise identical row without the previously computed badges. */
        fun fromCache(streams: List<Stream>): StreamBadgeUpdates {
            val rows = mutableMapOf<Stream, List<StreamBadge>>()
            val ambiguous = mutableSetOf<Stream>()
            streams.forEach { stream ->
                if (stream.badges.isEmpty()) return@forEach
                val bare = stream.copy(badges = emptyList())
                val previous = rows.put(bare, stream.badges)
                if (previous != null && previous != stream.badges) ambiguous.add(bare)
            }
            rows.keys.removeAll(ambiguous)
            return StreamBadgeUpdates(rows)
        }
    }
}
