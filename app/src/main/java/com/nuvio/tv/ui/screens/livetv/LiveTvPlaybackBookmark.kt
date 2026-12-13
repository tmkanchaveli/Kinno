package com.nuvio.tv.ui.screens.livetv

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Browsing coordinates only. Playback URLs, headers and provider credentials belong to the player. */
@Serializable
internal data class LiveTvPlaybackBookmark(
    val profileId: Int,
    val channelId: String,
    val storageVersion: Long? = null,
    val group: String = "all",
    val query: String = "",
    val searching: Boolean = false,
    val listingNext: Boolean = false,
    val channelIndex: Int = 0,
    val firstChannelId: String? = null,
    val firstIndex: Int = 0,
    val scrollOffset: Int = 0,
    val channelGuide: Boolean = false,
    val timeline: GuidePosition? = null,
    val firstCategoryId: String? = null,
    val categoryScrollOffset: Int = 0,
) {
    fun encode(): String = Json.encodeToString(serializer(), this)

    fun matches(profile: Int, version: Long) = profileId == profile && (storageVersion == null || storageVersion == version)

    fun groupFor(groups: List<String>): String =
        if (group.startsWith("group:") && group.removePrefix("group:") !in groups) "all" else group

    fun positionIn(channelIds: List<String>): LiveTvReturnPosition? {
        if (channelIds.isEmpty()) return null
        val selected = channelIds.indexOf(channelId).takeIf { it >= 0 } ?: channelIndex.coerceIn(channelIds.indices)
        val anchored = firstChannelId?.let(channelIds::indexOf)?.takeIf { it >= 0 }
        return LiveTvReturnPosition(selected, anchored ?: firstIndex.coerceIn(channelIds.indices),
            if (anchored != null) scrollOffset.coerceAtLeast(0) else 0)
    }

    companion object {
        fun decode(value: String?): LiveTvPlaybackBookmark? =
            value?.let { runCatching { Json.decodeFromString(serializer(), it) }.getOrNull() }
    }
}

internal data class LiveTvReturnPosition(val selected: Int, val firstVisible: Int, val scrollOffset: Int)
