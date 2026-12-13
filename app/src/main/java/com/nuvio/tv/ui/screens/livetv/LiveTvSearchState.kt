package com.nuvio.tv.ui.screens.livetv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import com.nuvio.tv.core.livetv.*

internal data class LiveTvChannelSearchState(val channels: List<LiveTvChannel>, val isPending: Boolean)

@Composable
internal fun rememberLiveTvChannelSearch(
    channels: List<LiveTvChannel>,
    query: String,
    contextKey: String,
    includeGroups: Boolean = false,
): LiveTvChannelSearchState {
    // Equal source snapshots can retain their index, but a profile change always replaces it.
    val stableChannels = remember(channels, contextKey) { channels }
    val request by rememberUpdatedState(LiveTvSearchRequest(stableChannels, query, contextKey))
    val result by produceState<LiveTvSearchResult?>(null, includeGroups) {
        searchLiveTvChannels(snapshotFlow { request }, includeGroups).collect { value = it }
    }
    if (query.isBlank()) return LiveTvChannelSearchState(stableChannels, false)
    val current = result?.takeIf { it.matches(request) }
    return LiveTvChannelSearchState(current?.channels.orEmpty(), current == null)
}

