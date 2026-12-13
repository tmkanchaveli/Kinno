/*
 * Adapted from LiveTvRepository.kt and LiveTvStreamHeaders.kt in
 * luqmanfadlli/NuvioMobile-Enhanced (GPL-3.0),
 * commit 30da4fe36902b014416bede9d0c7e986d28cfb06.
 * Native TV adaptation adds stable source-scoped IDs and header validation.
 */
package com.nuvio.tv.core.livetv

import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Locale
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal const val LIVE_TV_STREAM_USER_AGENT = "VLC/3.0.0 LibVLC/3.0.0"
private val m3uJson = Json { ignoreUnknownKeys = true; isLenient = true }
private const val MAX_PLAYLIST_CHANNELS = 50_000

fun detectM3uEpgUrls(content: String): List<String> = detectM3uEpgUrls(content, null)

private fun detectM3uEpgUrls(content: String, base: HttpUrl?): List<String> {
    val header = content.removePrefix("\uFEFF").lineSequence().map(String::trim).firstOrNull(String::isNotBlank)
        ?.takeIf { it.startsWith("#EXTM3U", true) } ?: return emptyList()
    return listOf("url-tvg", "x-tvg-url", "tvg-url").mapNotNull { readM3uAttribute(header, it) }
        .flatMap { it.split(',') }.mapNotNull { m3uResourceUrl(it.trim(), base) }.distinct()
}

fun parseM3uPlaylist(content: String, sourceId: String, sourceName: String? = null): List<LiveTvChannel> =
    parseM3uSource(content, sourceId, sourceName).channels

private val uriScheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")

private fun m3uResourceUrl(value: String, base: HttpUrl?): String? {
    if (value.isBlank() || value.startsWith('#') || '\\' in value || value.any(Char::isISOControl)) return null
    // Retain the original spelling of absolute transports for signed URLs and existing bookmarks.
    if (isWebUrl(value)) return value.takeIf { it.toHttpUrlOrNull() != null }
    if (uriScheme.containsMatchIn(value)) return null
    return base?.resolve(value)?.toString()
}

internal fun parseM3uSource(content: String, sourceId: String, sourceName: String? = null,
    playlistUrl: String? = null, finalUrl: String? = playlistUrl): LiveTvSourceResult {
    if (content.length > LIVE_TV_MAX_BYTES) throw LiveTvException("The playlist exceeds the size limit.")
    val lines = content.removePrefix("\uFEFF").lineSequence().map(String::trim).filter(String::isNotBlank)
    val hasHeader = lines.firstOrNull()?.startsWith("#EXTM3U", true) == true
    val base = finalUrl?.toHttpUrlOrNull()?.newBuilder()?.username("")?.password("")?.build()
    if (hasHeader && playlistUrl != null && base != null && lines.any { it.startsWith("#EXT-X-TARGETDURATION:", true) || it.startsWith("#EXT-X-STREAM-INF:", true) }) {
        // An HLS manifest is one station. Its segment or rendition paths are internal to the player.
        val channel = LiveTvChannel("", sourceName?.takeIf(String::isNotBlank) ?: "Channel 1", playlistUrl,
            sourceId = sourceId, headers = mapOf("User-Agent" to LIVE_TV_STREAM_USER_AGENT), streamType = "hls")
        val id = m3uStationIds(sourceId, listOf(channel)).single().second
        return LiveTvSourceResult(listOf(channel.copy(id = id)))
    }
    val channels = LinkedHashMap<Pair<String, String>, LiveTvChannel>()
    var skipped = 0
    var info: M3uInfo? = null
    var awaitingTransport = false
    val headers = linkedMapOf<String, String>()
    var streamType: String? = null
    lines.forEach { line ->
        when {
            line.startsWith("#EXTINF", true) -> {
                // A malformed entry without a URL must not lend its credentials to the next entry.
                if (awaitingTransport) skipped++
                awaitingTransport = true
                headers.clear()
                streamType = null
                info = parseExtInf(line, base)
                info?.headers?.forEach { (key, value) -> headers.putM3uHeader(key, value) }
            }
            line.startsWith("#EXTVLCOPT", true) -> {
                val option = line.substringAfter(':', "")
                val key = option.substringBefore('=', "").trim()
                if (key.lowercase(Locale.ROOT) in setOf("http-user-agent", "http-referer", "http-referrer", "http-origin", "http-cookie")) {
                    headers.putM3uHeader(key, option.substringAfter('=', "").trim().trim('"', '\''))
                }
            }
            line.startsWith("#EXTHTTP", true) -> {
                val objectValue = runCatching { m3uJson.parseToJsonElement(line.substringAfter(':', "")) as? JsonObject }.getOrNull()
                objectValue?.forEach { (key, value) -> (value as? JsonPrimitive)?.contentOrNull?.let { headers.putM3uHeader(key, it) } }
            }
            line.startsWith("#KODIPROP", true) -> {
                val property = line.substringAfter(':', "")
                val key = property.substringBefore('=', "").trim().lowercase(Locale.ROOT)
                val value = property.substringAfter('=', "").trim()
                when (key) {
                    "inputstream.adaptive.stream_headers", "inputstream.adaptive.common_headers", "inputstream.adaptive.manifest_headers" ->
                        parseM3uHeaders(value).forEach { (k, v) -> headers.putM3uHeader(k, v) }
                    "inputstream.adaptive.manifest_type" -> streamType = when (value.lowercase(Locale.ROOT)) {
                        "mpd", "dash" -> "dash"
                        "hls", "m3u8" -> "hls"
                        "ism", "isml", "smoothstreaming" -> "ss"
                        else -> null
                    }
                    "mimetype" -> streamType = when {
                        value.contains("mpegurl", true) -> "hls"
                        value.contains("dash", true) -> "dash"
                        else -> streamType
                    }
                }
            }
            line.startsWith("#EXTGRP:", true) -> if (info?.group.isNullOrBlank()) info = (info ?: M3uInfo()).copy(group = line.substringAfter(':').trim())
            line.startsWith('#') -> Unit
            else -> {
                val url = m3uResourceUrl(line.substringBefore('|').trim(), base.takeIf { hasHeader || info != null })
                if (url != null) {
                    parseM3uHeaders(line.substringAfter('|', "")).forEach { (key, value) -> headers.putM3uHeader(key, value) }
                    val effectiveHeaders = mapOf("User-Agent" to LIVE_TV_STREAM_USER_AGENT) + headers
                    val transport = url to m3uHeaderKey(effectiveHeaders)
                    if (channels.size >= MAX_PLAYLIST_CHANNELS && transport !in channels) throw LiveTvException("The playlist contains too many channels.")
                    channels.putIfAbsent(transport, LiveTvChannel(
                        id = "",
                        name = info?.name.orEmpty(),
                        streamUrl = url,
                        logoUrl = info?.logoUrl,
                        group = info?.group,
                        sourceId = sourceId,
                        headers = effectiveHeaders,
                        epgId = info?.epgId,
                        streamType = streamType,
                    ))
                } else skipped++
                info = null
                awaitingTransport = false
                headers.clear()
                streamType = null
            }
        }
    }
    val stations = m3uStationIds(sourceId, channels.values).mapIndexed { index, (channel, id) ->
        channel.copy(id = id, name = channel.name.ifBlank { "Channel ${index + 1}" })
    }
    return LiveTvSourceResult(stations, detectM3uEpgUrls(content, base), skippedEntries = skipped + if (awaitingTransport) 1 else 0)
}

private val generatedChannelName = Regex("Channel [0-9]+")
private val signingParameters = setOf("token", "sig", "signature", "expires", "exp", "hdnts", "hdnea", "policy", "key-pair-id")

private fun m3uHeaderKey(headers: Map<String, String>): String = headers.entries
    .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.key })
    .joinToString("\n") { "${it.key.lowercase(Locale.ROOT)}:${it.value}" }

private fun variantLocator(url: String): String {
    val location = url.substringBefore('#')
    val selectors = location.substringAfter('?', "").split('&').filter { argument ->
        val name = argument.substringBefore('=').lowercase(Locale.ROOT)
        name.isNotBlank() && name !in signingParameters && !name.startsWith("x-amz-") && !name.startsWith("x-goog-")
    }.sorted()
    return location.substringBefore('?') + if (selectors.isEmpty()) "" else selectors.joinToString("&", prefix = "?")
}

/** Station metadata survives rotating playback links. Use the transport only to distinguish variants or unnamed entries. */
private fun m3uStationIds(sourceId: String, channels: Collection<LiveTvChannel>, fromSnapshot: Boolean = false): List<Pair<LiveTvChannel, String>> {
    val stationKeys = channels.map { channel ->
        val name = channel.name.takeUnless { fromSnapshot && generatedChannelName.matches(it) && channel.epgId.isNullOrBlank() }.orEmpty()
        if (name.isBlank() && channel.epgId.isNullOrBlank()) "url:" + variantLocator(channel.streamUrl)
        else listOf(channel.epgId.orEmpty(), name, channel.group.orEmpty()).joinToString("\u0000") { it.trim().lowercase(Locale.ROOT) }
    }
    val stationCounts = stationKeys.groupingBy { it }.eachCount()
    if (stationCounts.size == channels.size) {
        return channels.zip(stationKeys) { channel, key -> channel to liveTvChannelId(sourceId, "m3u-station", key) }
    }
    val keys = channels.zip(stationKeys) { channel, station ->
        if (stationCounts.getValue(station) == 1) station else "$station\u0000${variantLocator(channel.streamUrl)}"
    }
    val headerVariants = channels.zip(keys).groupBy({ it.second }, { it.first.headers })
        .filterValues { variants -> variants.size > 1 && variants.distinctBy(::m3uHeaderKey).size > 1 }.keys
    val transportKeys = channels.zip(keys) { channel, key ->
        if (key in headerVariants) "$key\u0000headers\u0000${m3uHeaderKey(channel.headers)}" else key
    }
    val keyCounts = transportKeys.groupingBy { it }.eachCount()
    return channels.zip(transportKeys) { channel, key ->
        // Two otherwise indistinguishable transports must remain independently selectable.
        val identity = if (keyCounts.getValue(key) == 1) key else "$key\u0000${channel.streamUrl}"
        channel to liveTvChannelId(sourceId, "m3u-station", identity)
    }
}

/** Recover only bookmarks with a known station. Unmatched IDs remain in settings for later playlists. */
internal fun m3uBookmarkAliases(
    sourceId: String,
    saved: Set<String>,
    previous: List<LiveTvChannel>,
    current: List<LiveTvChannel>,
): Map<String, String> {
    if (saved.isEmpty()) return emptyMap()
    val ids = current.mapTo(hashSetOf()) { it.id }
    val missing = saved - ids
    if (missing.isEmpty()) return emptyMap()
    val aliases = mutableMapOf<String, String>()
    val selected = previous.filter { it.id in missing }
    if (selected.isNotEmpty()) {
        val byLocator = current.groupBy { variantLocator(it.streamUrl) }
        val previousByLocator = previous.groupBy { variantLocator(it.streamUrl) }
        val stableIds = m3uStationIds(sourceId, previous, fromSnapshot = true).associate { (channel, id) -> channel.id to id }
        for (channel in selected) {
            val locator = variantLocator(channel.streamUrl)
            val candidates = byLocator[locator].orEmpty()
            val previousVariants = previousByLocator.getValue(locator)
            val previousHeaders = m3uHeaderKey(channel.headers)
            val id = stableIds[channel.id]?.takeIf { it in ids }
                ?: candidates.singleOrNull { it.streamUrl == channel.streamUrl && m3uHeaderKey(it.headers) == previousHeaders }?.id
                ?: candidates.singleOrNull { m3uHeaderKey(it.headers) == previousHeaders }
                    ?.takeIf { previousVariants.count { m3uHeaderKey(it.headers) == previousHeaders } == 1 }?.id
                ?: candidates.singleOrNull()?.takeIf { previousVariants.size == 1 }?.id
            if (id != null) aliases[channel.id] = id
        }
    }
    // When no old snapshot is available, the current URL can still identify a legacy bookmark.
    val unknown = missing - selected.map { it.id }.toSet()
    if (unknown.isNotEmpty()) {
        for ((url, variants) in current.groupBy { it.streamUrl }) {
            val legacy = liveTvChannelId(sourceId, "m3u", url)
            if (legacy in unknown && variants.size == 1) aliases[legacy] = variants.single().id
        }
    }
    return aliases
}

private data class M3uInfo(val name: String = "", val logoUrl: String? = null, val group: String? = null,
    val epgId: String? = null, val headers: Map<String, String> = emptyMap())

private fun parseExtInf(line: String, base: HttpUrl?): M3uInfo {
    var quote: Char? = null
    val comma = line.indices.firstOrNull { index ->
        val c = line[index]
        if (c == '"' || c == '\'') { if (quote == c) quote = null else if (quote == null) quote = c }
        c == ',' && quote == null
    }
    return M3uInfo(
        name = comma?.let { line.substring(it + 1).trim() }?.takeIf(String::isNotBlank) ?: readM3uAttribute(line, "tvg-name").orEmpty(),
        logoUrl = readM3uAttribute(line, "tvg-logo")?.let { m3uResourceUrl(it, base) },
        group = readM3uAttribute(line, "group-title"),
        epgId = readM3uAttribute(line, "tvg-id"),
        headers = buildMap {
            (readM3uAttribute(line, "http-user-agent") ?: readM3uAttribute(line, "user-agent"))?.let { put("User-Agent", it) }
            listOf("http-referrer", "http-referer", "referrer", "referer").firstNotNullOfOrNull { readM3uAttribute(line, it) }?.let { put("Referer", it) }
        },
    )
}

private fun readM3uAttribute(line: String, key: String): String? {
    val pattern = Regex("(?:^|\\s)${Regex.escape(key)}\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s,]+))", RegexOption.IGNORE_CASE)
    val match = pattern.find(line) ?: return null
    return match.groupValues.drop(1).firstOrNull(String::isNotBlank)?.trim()
}

private fun parseM3uHeaders(query: String): Map<String, String> = buildMap {
    query.split('&').forEach { part ->
        val key = part.substringBefore('=', "").decodeM3uComponent()
        val value = part.substringAfter('=', "").trim().trim('"', '\'').decodeM3uComponent()
        putM3uHeader(key, value)
    }
}

private fun String.decodeM3uComponent(): String = runCatching { URLDecoder.decode(replace("+", "%2B"), "UTF-8") }.getOrDefault(this)

private fun MutableMap<String, String>.putM3uHeader(rawKey: String, rawValue: String) {
    val value = rawValue.trim()
    if (value.isBlank() || value.any { it == '\r' || it == '\n' || it == '\u0000' }) return
    val key = when (rawKey.trim().lowercase(Locale.ROOT)) {
        "user-agent", "useragent", "http-user-agent" -> "User-Agent"
        "referer", "referrer", "http-referer", "http-referrer" -> "Referer"
        "origin", "http-origin" -> "Origin"
        "cookie", "http-cookie" -> "Cookie"
        else -> rawKey.trim()
    }
    if (key.isBlank() || key.any { !it.isLetterOrDigit() && it !in "!#$%&'*+-.^_`|~" }) return
    keys.firstOrNull { it.equals(key, true) }?.let(::remove)
    put(key, value)
}

internal fun liveTvChannelId(sourceId: String, provider: String, remoteId: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest("$sourceId\u0000$provider\u0000$remoteId".toByteArray())
    return "livetv:" + digest.take(16).joinToString("") { "%02x".format(it) }
}

internal fun isWebUrl(value: String): Boolean = value.startsWith("https://", true) || value.startsWith("http://", true)
