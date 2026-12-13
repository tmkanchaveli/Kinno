package com.nuvio.tv.ui.navigation

import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamClientResolveParsed
import okio.ByteString.Companion.encodeUtf8

internal const val SOURCE_SELECTION_RESTORE_STATE_KEY = "restoreSourceSelection"

internal fun shouldArmSourceSelectionRestore(
    autoPlayNavigation: Boolean,
    previousRoute: String?
): Boolean {
    return !autoPlayNavigation && previousRoute.orEmpty().startsWith("stream/")
}

internal fun sourceSelectionRestoreTarget(
    focusedStreamIndex: Int,
    streamCount: Int
): Int? {
    if (streamCount <= 0) return null
    return focusedStreamIndex.coerceIn(0, streamCount - 1)
}

/** Only this digest enters saved UI state. Source links and request headers stay in memory. */
internal fun Stream.pickerReturnKey(): String {
    val hints = behaviorHints
    val resolver = clientResolve
    val raw = resolver?.stream?.raw
    val parts = listOf(
        stableKey(), pluginSourceName, url, externalUrl, infoHash, ytId, serverTarget?.key(),
        hints?.filename, hints?.videoHash, hints?.videoSize?.toString(), hints?.bingeGroup,
        hints?.audioDelayMs?.toString(), hints?.audioDelayLanguage, hints?.notWebReady?.toString(),
        hints?.countryWhitelist.orEmpty().sorted().identityFields(), hints?.proxyHeaders?.request.headerIdentity(),
        hints?.proxyHeaders?.response.headerIdentity(), badges.map { it.name }.distinct().sorted().identityFields(),
        resolver?.type, resolver?.infoHash, resolver?.fileIdx?.toString(), resolver?.magnetUri,
        resolver?.sources.orEmpty().sorted().identityFields(), resolver?.filename, resolver?.torrentName,
        raw?.filename, raw?.torrentName, raw?.size?.toString(), raw?.parsed?.releaseIdentity(),
        resolver?.mediaType, resolver?.mediaId, resolver?.mediaOnlyId, resolver?.title, resolver?.season?.toString(),
        resolver?.episode?.toString(), resolver?.service, resolver?.serviceIndex?.toString(), resolver?.serviceExtension,
        subtitles.map { track ->
            listOf(track.id, track.url, track.lang, track.addonName, track.isStreamProvided.toString(),
                track.headers.headerIdentity()).identityFields()
        }.distinct().sorted().identityFields()
    )
    return "v2:" + parts.identityFields().encodeUtf8().sha256().hex()
}

private fun List<String?>.identityFields(): String = joinToString("") { if (it == null) "-:" else "${it.length}:$it" }

private fun Map<String, String>?.headerIdentity(): String = orEmpty().map { (name, value) ->
    listOf(name.lowercase(), value).identityFields()
}.sorted().identityFields()

private fun StreamClientResolveParsed.releaseIdentity() = listOf(
    rawTitle, parsedTitle, year?.toString(), resolution, quality, codec, edition, group, network,
    hdr.orEmpty().sorted().identityFields(), audio.orEmpty().sorted().identityFields(),
    channels.orEmpty().sorted().identityFields(), languages.orEmpty().sorted().identityFields(),
    seasons.orEmpty().sorted().joinToString(","), episodes.orEmpty().sorted().joinToString(","),
    duration?.toString(), bitDepth, extended?.toString(), theatrical?.toString(), remastered?.toString(), unrated?.toString()
).identityFields()

internal fun Stream.previousPickerReturnKey(): String {
    val hints = behaviorHints
    val parts = mutableListOf(stableKey(), pluginSourceName.orEmpty(), hints?.filename.orEmpty(),
        hints?.videoHash.orEmpty(), hints?.videoSize?.toString().orEmpty())
    for (headers in listOf(hints?.proxyHeaders?.request, hints?.proxyHeaders?.response)) {
        parts += headers.orEmpty().size.toString()
        headers.orEmpty().toSortedMap().forEach { (name, value) ->
            parts.add(name)
            parts.add(value)
        }
    }
    return parts.joinToString("") { "${it.length}:$it" }.encodeUtf8().sha256().hex()
}

internal fun List<Stream>.pickerReturnIndex(index: Int, key: String?, allowPositionFallback: Boolean = true): Int? {
    val fallback = sourceSelectionRestoreTarget(index, size) ?: return null
    if (key == null) return fallback
    val current = key.startsWith("v2:")
    fun matches(stream: Stream) = (if (current) stream.pickerReturnKey() else stream.previousPickerReturnKey()) == key
    if (matches(this[fallback])) return fallback
    return indexOfFirst(::matches).takeIf { it >= 0 } ?: fallback.takeIf { allowPositionFallback }
}
