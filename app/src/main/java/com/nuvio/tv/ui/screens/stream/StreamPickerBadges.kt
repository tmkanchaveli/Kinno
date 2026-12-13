package com.nuvio.tv.ui.screens.stream

import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBadge
import java.util.Locale

internal enum class StreamPickerBadgeKind {
    RESOLUTION, DOLBY_VISION, HDR, AUDIO, RELEASE, CODEC, CONTAINER, LANGUAGE
}

internal data class StreamPickerBadge(val label: String, val kind: StreamPickerBadgeKind)

private val resolutionNames = mapOf(
    "8K" to "8K", "8K UHD" to "8K", "4320P" to "8K",
    "4K" to "4K", "4K UHD" to "4K", "2160P" to "4K", "UHD" to "4K",
    "1440P" to "1440p", "QHD" to "1440p", "2K" to "2K",
    "1080P" to "1080p", "1080P FHD" to "1080p", "FHD" to "1080p", "FULL HD" to "1080p",
    "720P" to "720p", "720P HD" to "720p", "HD" to "HD",
    "480P" to "480p", "480P SD" to "480p", "SD" to "SD"
)

private val audioNames = listOf(
    "Dolby Atmos" to setOf("DOLBY ATMOS", "ATMOS"),
    "DTS:X" to setOf("DTS:X", "DTS X", "DTS-X"),
    "TrueHD" to setOf("TRUEHD", "DOLBY TRUEHD"),
    "DTS-HD MA" to setOf("DTS-HD MA", "DTS HD MA", "DTS-HD MASTER AUDIO", "DTS-HD MASTER"),
    "DTS-HD" to setOf("DTS-HD", "DTS-HD HRA", "DTS HD"),
    "Dolby Digital Plus" to setOf("DOLBY DIGITAL PLUS", "DD+", "DDP", "E-AC-3", "EAC3", "E-AC3"),
    "Dolby Digital" to setOf("DOLBY DIGITAL", "DD", "AC3", "AC-3"),
    "DTS" to setOf("DTS"),
    "LPCM" to setOf("LPCM", "PCM"),
    "FLAC" to setOf("FLAC"),
    "AAC" to setOf("AAC", "HE-AAC"),
    "Opus" to setOf("OPUS")
)

private val channelsSuffix = Regex("""\s+([1-9][.][0-2](?:[.][1-8])?)$""")
private val audioRankByAlias = buildMap {
    audioNames.forEachIndexed { rank, (_, aliases) -> aliases.forEach { put(it, rank) } }
}
private val spaces = Regex("\\s+")
private val dolbyVision = setOf("DOLBY VISION", "DOLBYVISION", "DOVI", "DV")
private val dolbyVisionWithHdr = setOf("DV+HDR", "DV + HDR", "DOLBY VISION + HDR", "DOLBY VISION+HDR")
private val releaseFormats = mapOf(
    "REMUX" to "Remux", "BLURAY REMUX" to "Remux", "BLU-RAY REMUX" to "Remux",
    "BLURAY" to "Blu-ray", "BLU-RAY" to "Blu-ray", "BDRIP" to "Blu-ray",
    "WEB-DL" to "WEB-DL", "WEB DL" to "WEB-DL", "WEBDL" to "WEB-DL",
    "WEBRIP" to "WEBRip", "WEB-RIP" to "WEBRip", "HDTV" to "HDTV", "DVD" to "DVD"
)
private val videoCodecs = mapOf(
    "HEVC" to "HEVC", "HEVC / X265" to "HEVC", "HEVC (H.265)" to "HEVC",
    "H.265" to "HEVC", "H265" to "HEVC", "X265" to "HEVC",
    "AVC" to "H.264", "AVC / X264" to "H.264", "AVC (H.264)" to "H.264",
    "H.264" to "H.264", "H264" to "H.264", "X264" to "H.264",
    "AV1" to "AV1", "VP9" to "VP9", "VP8" to "VP8"
)
private val containers = mapOf("MKV" to "MKV", "MP4" to "MP4", "WEBM" to "WebM", "AVI" to "AVI")

internal fun streamPickerQualityBadges(badges: List<StreamBadge>): List<StreamPickerBadge> =
    qualityBadges(badges.map { it.name })

/** Provider format fields are available even on a guest profile with no personal badge rules. */
internal fun Stream.pickerQualityBadges(provider: StreamPickerProviderLine?): List<StreamPickerBadge> =
    qualityBadges(badges.map { it.name } + provider?.releaseLabels.orEmpty())

private val framing = mapOf("IMAX" to "IMAX", "IMAX ENHANCED" to "IMAX Enhanced", "OPEN MATTE" to "Open Matte")
internal fun String.isPickerFraming() = uppercase(Locale.ROOT) in framing
private val namedLayouts = mapOf("STEREO" to "Stereo", "MONO" to "Mono", "SURROUND" to "Surround", "BINAURAL" to "Binaural")
private val layoutNumber = """[1-9]\.[0-2](?:\.[1-8])?"""
private val formatWordBreak = Regex("""[ ._-]+""")
private val captionFields = Regex("""[•·|\r\n]+""")
private val releaseStart = Regex("""(?i)(?<![\p{L}\p{N}])(?:19\d{2}|20\d{2}|\d{3,4}p|[248]k|s\d{1,2}e\d{1,3})(?![\p{L}\p{N}])""")
private const val formatPadding = " \t._-+,/()[]"

// Use the same alias table for caption cleanup and chips: a recognized suffix is removed
// from a caption only by the parser that supplies the corresponding badge.
private val formatAliases = resolutionNames.keys + dolbyVision + dolbyVisionWithHdr +
    listOf("HDR10+", "HDR10 PLUS", "HDR10PLUS", "HDR10", "HDR 10", "HLG", "HDR", "SDR") +
    audioRankByAlias.keys + releaseFormats.keys + videoCodecs.keys + containers.keys + framing.keys + namedLayouts.keys
private fun aliasKey(value: String) = formatWordBreak.replace(value.uppercase(Locale.ROOT), "")
private val normalizedAliases = formatAliases.associateBy(::aliasKey)
private fun aliasAlternatives(aliases: Collection<String>) = aliases.sortedByDescending(String::length)
    .joinToString("|") { alias -> formatWordBreak.split(alias).joinToString("""[ ._-]+""") { Regex.escape(it) } }
private val formatToken = Regex(
    """(?i)(?<![\p{L}\p{N}])(?:(${aliasAlternatives(audioRankByAlias.keys)})[ ._-]*($layoutNumber)|($layoutNumber)(?!\s*[KMGT]i?B\b)|${aliasAlternatives(formatAliases)})(?![\p{L}\p{N}])"""
)
private val numericLayout = Regex(layoutNumber)

internal fun String.isPickerPresentationFormat(): Boolean =
    isPickerFraming() || uppercase(Locale.ROOT) in namedLayouts || numericLayout.matches(this)

private fun MatchResult.formatLabel(): String = when {
    groups[1] != null -> "${normalizedAliases.getValue(aliasKey(groupValues[1]))} ${groupValues[2]}"
    groups[3] != null -> groupValues[3]
    else -> normalizedAliases.getValue(aliasKey(value))
}

internal fun String.pickerReleaseMetadata(mediaTitles: Set<String>): String? {
    val normalized = replace(formatWordBreak, " ")
    val catalogPrefix = mediaTitles.asSequence().map { it.replace(formatWordBreak, " ") }
        .filter { normalized.equals(it, true) || normalized.startsWith("$it ", true) }
        .maxByOrNull(String::length)
    if (catalogPrefix != null) {
        val wordCount = formatWordBreak.split(catalogPrefix).size
        return formatWordBreak.findAll(this).drop(wordCount - 1).firstOrNull()
            ?.let { substring(it.range.last + 1) }
    }
    return releaseStart.find(this)?.let { substring(it.range.first) }
}

internal fun Stream.pickerRowBadges(
    provider: StreamPickerProviderLine?,
    mediaTitles: Set<String>,
): List<StreamPickerBadge> {
    val fields = sequenceOf(name, title, description).filterNotNull().distinct()
        .flatMap { captionFields.splitToSequence(it) }.map(String::trim).toList()
    val formats = buildList {
        for (field in fields) {
            if (mediaTitles.any { it.equals(field, ignoreCase = true) } || isPickerLanguageDeclaration(field)) continue
            val metadata = field.pickerReleaseMetadata(mediaTitles)
            if (metadata == null) {
                pickerCaption(field, mediaTitles, this)
            } else {
                formatToken.findAll(metadata).mapTo(this) { it.formatLabel() }
            }
        }
    }
    val quality = pickerDisplayQualityBadges(provider, mediaTitles, formats)
        .filterNot { it.kind == StreamPickerBadgeKind.CONTAINER }
    val edition = pickerRowEdition(provider, mediaTitles, fields)
    val languages = pickerLanguages(provider, mediaTitles, fields)
    return buildList {
        addAll(quality)
        edition?.let { add(StreamPickerBadge(it, StreamPickerBadgeKind.RELEASE)) }
        languages.forEach { add(StreamPickerBadge(it, StreamPickerBadgeKind.LANGUAGE)) }
        pickerAccessibilityLabels(provider, mediaTitles, fields).forEach {
            add(StreamPickerBadge(it, StreamPickerBadgeKind.AUDIO))
        }
    }
}

/** Keep prose and catalog titles intact; only complete technical suffixes are rehomed. */
internal fun pickerCaption(text: String?, mediaTitles: Set<String>, formats: MutableCollection<String>? = null): String? {
    if (text.isNullOrBlank()) return null
    if (mediaTitles.any { it.equals(text, ignoreCase = true) }) return text
    return captionFields.split(text).mapNotNull { part ->
        val field = part.trim()
        val titleLength = mediaTitles.filter { field.startsWith(it, ignoreCase = true) }
            .maxOfOrNull(String::length) ?: 0
        val suffix = field.substring(titleLength)
        var end = suffix.length
        for (token in formatToken.findAll(suffix).toList().asReversed()) {
            if (suffix.substring(token.range.last + 1, end).any { it !in formatPadding }) break
            formats?.add(token.formatLabel())
            end = token.range.first
        }
        val remaining = if (end == suffix.length) field else field.substring(0, titleLength) +
            suffix.substring(0, end).trimEnd { it in formatPadding }
        remaining.takeIf(String::isNotBlank)
    }.joinToString(" · ").ifBlank { null }
}

internal fun Stream.pickerDisplayQualityBadges(
    provider: StreamPickerProviderLine?,
    mediaTitles: Set<String> = emptySet(),
    captionFormats: List<String> = emptyList()
): List<StreamPickerBadge> {
    val parsed = clientResolve?.stream?.raw?.parsed
    val labels = buildList {
        addAll(badges.map { it.name })
        addAll(provider?.releaseLabels.orEmpty())
        addAll(listOfNotNull(quality, parsed?.resolution, parsed?.quality, parsed?.codec, parsed?.edition))
        addAll(parsed?.audio.orEmpty())
        addAll(parsed?.channels.orEmpty())
        addAll(parsed?.hdr.orEmpty())
        addAll(captionFormats)
        if (provider != null) pickerCaption(name, mediaTitles, this)
    }
    val formats = labels.toMutableList()
    // Preserve aliases for exact structured fields while also accepting packed format fields.
    for (label in labels) {
        if (label.uppercase(Locale.ROOT) in formatAliases) continue
        val fields = mutableListOf<String>()
        if (pickerCaption(label, emptySet(), fields) == null) formats.addAll(fields)
    }
    pickerDisplayFilename()?.let { filename ->
        val stem = filename.substringBeforeLast('.', filename)
        val metadata = stem.pickerReleaseMetadata(mediaTitles)
        if (metadata != null) {
            formatToken.findAll(metadata).mapTo(formats) { it.formatLabel() }
        } else {
            pickerCaption(stem, mediaTitles, formats)
        }
        filename.substringAfterLast('.', "").takeIf { it.uppercase(Locale.ROOT) in containers }?.let(formats::add)
    }
    val ordinaryBadges = qualityBadges(formats)
    val audioLabel = ordinaryBadges.firstOrNull { it.kind == StreamPickerBadgeKind.AUDIO }?.label.orEmpty()
    val extraBadges = buildSet {
        for (value in formats) {
            val key = value.trim().uppercase(Locale.ROOT)
            framing[key]?.let { add(StreamPickerBadge(it, StreamPickerBadgeKind.RELEASE)) }
            val layout = namedLayouts[key] ?: key.takeIf(numericLayout::matches) ?:
                key.takeIf { it.substringBeforeLast(' ', "") in audioRankByAlias }?.let { channelsSuffix.find(it)?.groupValues?.get(1) }
            if (layout != null && !audioLabel.contains(layout)) add(StreamPickerBadge(layout, StreamPickerBadgeKind.AUDIO))
        }
    }
    return if (extraBadges.isEmpty()) ordinaryBadges else (ordinaryBadges + extraBadges).sortedBy { it.kind.ordinal }
}

internal fun qualityBadges(labels: List<String>): List<StreamPickerBadge> {
    val names = labels.mapTo(linkedSetOf()) { it.trim().uppercase(Locale.ROOT).replace(spaces, " ") }
    val resolution = names.firstNotNullOfOrNull(resolutionNames::get)
    val hasDolbyVision = names.any { it in dolbyVision || it in dolbyVisionWithHdr }
    val hdr = when {
        "HDR10+" in names || "HDR10 PLUS" in names || "HDR10PLUS" in names -> "HDR10+"
        "HDR10" in names || "HDR 10" in names -> "HDR10"
        "HLG" in names -> "HLG"
        "HDR" in names || names.any(dolbyVisionWithHdr::contains) -> "HDR"
        else -> null
    }
    val dynamicRange = listOfNotNull("Dolby Vision".takeIf { hasDolbyVision }, hdr)
        .joinToString(" + ").ifEmpty { "SDR".takeIf(names::contains).orEmpty() }
    var bestAudioRank = Int.MAX_VALUE
    val layouts = sortedSetOf<String>()
    for (name in names) {
        val suffix = if (name.lastOrNull()?.isDigit() == true) channelsSuffix.find(name) else null
        val rank = audioRankByAlias[if (suffix == null) name else name.substring(0, suffix.range.first)] ?: continue
        if (rank > bestAudioRank) continue
        if (rank < bestAudioRank) layouts.clear()
        bestAudioRank = rank
        suffix?.groupValues?.get(1)?.let(layouts::add)
    }
    val audio = audioNames.getOrNull(bestAudioRank)?.first?.let { label ->
        if (layouts.isEmpty()) label else "$label ${layouts.joinToString("/")}"
    }
    val release = if (names.any { releaseFormats[it] == "Remux" }) "Remux"
        else names.firstNotNullOfOrNull(releaseFormats::get)
    val codec = names.firstNotNullOfOrNull(videoCodecs::get)
    val container = names.firstNotNullOfOrNull(containers::get)
    return listOfNotNull(
        resolution?.let { StreamPickerBadge(it, StreamPickerBadgeKind.RESOLUTION) },
        dynamicRange.takeIf(String::isNotEmpty)?.let {
            val kind = if (hasDolbyVision) StreamPickerBadgeKind.DOLBY_VISION else StreamPickerBadgeKind.HDR
            StreamPickerBadge(it, kind)
        },
        audio?.let { StreamPickerBadge(it, StreamPickerBadgeKind.AUDIO) },
        release?.let { StreamPickerBadge(it, StreamPickerBadgeKind.RELEASE) },
        codec?.let { StreamPickerBadge(it, StreamPickerBadgeKind.CODEC) },
        container?.let { StreamPickerBadge(it, StreamPickerBadgeKind.CONTAINER) }
    )
}
