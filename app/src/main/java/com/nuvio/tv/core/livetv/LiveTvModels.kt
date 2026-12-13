/*
 * Adapted from luqmanfadlli/NuvioMobile-Enhanced Live TV (GPL-3.0),
 * commit 30da4fe36902b014416bede9d0c7e986d28cfb06.
 * Native TV adaptation: source-scoped identities and redacted diagnostics.
 */
package com.nuvio.tv.core.livetv

import kotlinx.serialization.Serializable

@Serializable
data class LiveTvChannel(
    val id: String,
    val name: String,
    val streamUrl: String,
    val logoUrl: String? = null,
    val group: String? = null,
    val sourceId: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val epgId: String? = null,
    val stalkerCommand: String? = null,
    val streamType: String? = null,
) {
    override fun toString(): String = "LiveTvChannel(stream=[redacted], headers=[redacted])"
}

@Serializable
data class LiveTvProgram(
    val title: String,
    val startMillis: Long,
    val endMillis: Long,
    val description: String? = null,
    val category: String? = null,
    val imageUrl: String? = null,
) {
    fun isAiringAt(timeMillis: Long): Boolean = timeMillis >= startMillis && timeMillis < endMillis
    fun progressAt(timeMillis: Long): Float = if (endMillis <= startMillis) 0f else
        ((timeMillis.toDouble() - startMillis) / (endMillis.toDouble() - startMillis)).toFloat().coerceIn(0f, 1f)
    override fun toString(): String = "LiveTvProgram(startMillis=$startMillis, endMillis=$endMillis, image=[redacted])"
}

@Serializable
enum class LiveTvSourceType { M3U_URL, M3U_FILE, XTREAM, STALKER }

@Serializable
data class LiveTvSource(
    val id: String,
    val name: String,
    val type: LiveTvSourceType,
    val url: String,
    val username: String = "",
    val password: String = "",
    val macAddress: String = "",
    val enabled: Boolean = true,
) {
    override fun toString(): String = "LiveTvSource(type=$type, enabled=$enabled, connection=[redacted])"
}

@Serializable
data class LiveTvEpgSource(val id: String, val name: String, val url: String, val enabled: Boolean = true) {
    override fun toString(): String = "LiveTvEpgSource(enabled=$enabled, url=[redacted])"
}

data class LiveTvEpgGuide(
    val programsByChannelId: Map<String, List<LiveTvProgram>> = emptyMap(),
    val displayNamesByChannelId: Map<String, List<String>> = emptyMap(),
) {
    override fun toString(): String = "LiveTvEpgGuide(channels=${programsByChannelId.size})"
}

data class LiveTvNowNext(val now: LiveTvProgram?, val next: LiveTvProgram?)

data class LiveTvSourceResult(
    val channels: List<LiveTvChannel>,
    val epgUrls: List<String> = emptyList(),
    val guide: LiveTvEpgGuide? = null,
    val guideFailed: Boolean = false,
    val skippedEntries: Int = 0,
) {
    override fun toString(): String = "LiveTvSourceResult(channels=${channels.size}, guides=${epgUrls.size})"
}

/** Messages are fixed descriptions, never provider response bodies, URLs, or nested exceptions. */
class LiveTvException(message: String) : Exception(message)
