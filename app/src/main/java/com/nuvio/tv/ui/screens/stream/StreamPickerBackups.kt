package com.nuvio.tv.ui.screens.stream

import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.ui.util.LANGUAGE_NAME_ALIASES
import com.nuvio.tv.ui.util.LANGUAGE_OVERRIDES
import com.nuvio.tv.ui.util.languageCodeToName
import java.util.Locale

internal data class StreamPickerRow(
    val streamIndices: List<Int>,
    val backupIndices: List<Int>
) {
    val primaryIndex: Int get() = streamIndices.first()
}

internal fun groupStreamPickerRows(
    streams: List<Stream>,
    keepSeparate: (Stream) -> Boolean = { false }
): List<StreamPickerRow> {
    // A filename or hash unique in this result set cannot have a matching backup.
    // Most picker rows are distinct releases. Only parse full release metadata for
    // possible mirrors; their equality and original display order still decide the groups.
    val seenFiles = HashSet<String?>()
    val repeatedFiles = HashSet<String?>()
    val fileKeys = streams.map { stream ->
        val key = stream.behaviorHints?.videoHash?.trim()?.takeIf(String::isNotEmpty)
            ?: stream.getEffectiveInfoHash()?.trim()?.takeIf(String::isNotEmpty)
            ?: stream.behaviorHints?.filename?.trim()?.substringAfterLast('/')?.substringAfterLast('\\')
        key?.lowercase(Locale.ROOT).also { if (!seenFiles.add(it)) repeatedFiles.add(it) }
    }
    if (repeatedFiles.isEmpty()) return streams.indices.map { StreamPickerRow(listOf(it), emptyList()) }
    val formatTags = mutableMapOf<String, String?>()
    fun formatTag(label: String): String? {
        if (!formatTags.containsKey(label)) {
            formatTags[label] = qualityBadges(listOf(label)).firstOrNull()?.label?.lowercase()
        }
        return formatTags[label]
    }
    val matchingRows = mutableMapOf<StreamPickerMatch, MutableList<Int>>()
    val rows = mutableListOf<MutableList<Int>>()
    streams.forEachIndexed { index, stream ->
        val match = if (fileKeys[index] in repeatedFiles && !keepSeparate(stream)) stream.pickerMatch(::formatTag) else null
        val indices = if (match == null) mutableListOf<Int>().also { rows += it }
            else matchingRows.getOrPut(match) { mutableListOf<Int>().also { rows += it } }
        indices += index
    }
    return rows.map { indices ->
        val distinct = indices.distinctBy { index ->
            val stream = streams[index]
            stream.url to stream.behaviorHints?.proxyHeaders
        }
        StreamPickerRow(indices, distinct.drop(1))
    }
}

internal fun Stream.isMatchingPickerBackup(candidate: Stream): Boolean =
    pickerMatch()?.let { it == candidate.pickerMatch() } == true

/** Keep every sidecar offered for the selected transport, including two tracks in one language.
 * A mirror with different request headers may need a different caption authorization.
 */
internal fun Stream.withPickerSidecarsFrom(candidates: List<Stream>): Stream {
    if (url == null || subtitles.isEmpty()) return this
    val siblings = candidates.filter {
        it !== this && it.url == url && it.subtitles.isNotEmpty() && it.subtitles != subtitles &&
            it.behaviorHints?.proxyHeaders == behaviorHints?.proxyHeaders && it.addonName == addonName
    }
    if (siblings.isEmpty()) return this
    val match = pickerMatch() ?: return this
    val tracks = subtitles.toMutableSet()
    val initialCount = tracks.size
    for (sibling in siblings) {
        if (sibling.pickerMatch() == match) tracks.addAll(sibling.subtitles)
    }
    return if (tracks.size == initialCount) this else copy(subtitles = tracks.toList())
}

private data class StreamPickerMatch(
    val addon: String,
    val plugin: String?,
    val source: String,
    val service: String,
    val size: String,
    val badges: Set<StreamPickerBadge>,
    val videoHash: String?,
    val torrentHash: String?,
    val fileIndex: Int?,
    val exactBytes: Long?,
    val filename: String?,
    val variants: Set<String>,
    val sourceTags: Set<String>,
    val subtitleLanguages: Set<String>,
    val audioDelay: Pair<Int?, String?>,
)

private val regionFlag = Regex("""[\x{1F1E6}-\x{1F1FF}]{2}""")
private val isoLanguages = Locale.getISOLanguages().toSet()
private val releaseWord = Regex("""(?<![\p{L}\p{N}])[\p{L}]+(?![\p{L}\p{N}])""")
private val releaseMetadataStart = Regex("""(?i)(?<![\p{L}\p{N}])(?:19\d{2}|20\d{2}|\d{3,4}p|[248]k|s\d{1,2}e\d{1,3})(?![\p{L}\p{N}])""")
private val filenameSeparators = Regex("""[^\p{L}\p{N}]+""")
private val languageDeclaration = Regex("""(?i)^(?:audio(?:\s+languages?)?|languages?|langs?)\s*[:=]\s*(.{1,128})$""")
private val languageListSeparator = Regex("""\s*[,;+&/|]\s*""")
private val languageFieldPrefix = Regex("""^[\s\p{So}\uFE0F]+""")
private val subtitleDeclaration = Regex("""(?i)\b(?:subtitles?|subs?)\s*[:=]""")
private val languageTag = Regex("""(?i)[a-z]{2,3}(?:[-_][a-z0-9]{2,8})*""")
private val nonLanguageFormats = setOf("aac", "pcm", "dts", "ddp", "hdr", "sdr", "mkv", "avc")
private val languageFlags = mapOf(
    "🇬🇧" to "en", "🇺🇸" to "en", "🇫🇷" to "fr", "🇪🇸" to "es", "🇩🇪" to "de",
    "🇮🇹" to "it", "🇯🇵" to "ja", "🇰🇷" to "ko", "🇮🇱" to "he", "🇧🇷" to "pt-BR"
)
private val editionOrLayout = Regex(
    """(?i)\b(?:director['’]?s[ ._-]+cut|extended(?:[ ._-]+(?:cut|edition))?|theatrical|unrated|remastered|uncut|dubbed|subbed|multi|dual[ ._-]+audio|mono|stereo|surround|binaural|[1-9]\.[0-2](?:\.[1-8])?)\b"""
)
// Match whole metadata tokens. A catalog title containing "imax" or "commentary"
// is not evidence that its particular file has that framing or audio track.
private val presentationVariant = Regex(
    """(?i)\b(?:imax(?: enhanced)?|open matte|(?:director(?:s| s)? |audio )?commentary|audio description|audio described|descriptive audio|sign language)\b"""
)

private fun declaredLanguage(value: String): String? {
    val token = value.trim().lowercase(Locale.ROOT)
    if (token in nonLanguageFormats || token == "und") return null
    LANGUAGE_NAME_ALIASES[token]?.let { return it }
    LANGUAGE_OVERRIDES[token]?.let { return it }
    if (!languageTag.matches(token)) return null
    val normalized = token.replace('_', '-')
    val language = normalized.substringBefore('-')
    return normalized.takeIf { language in isoLanguages ||
        Locale.forLanguageTag(language).getDisplayLanguage(Locale.ENGLISH) != language }
}

internal fun isPickerLanguageDeclaration(field: String): Boolean =
    languageDeclaration.matches(field)

private fun releaseLanguage(value: String): String? {
    val token = value.lowercase(Locale.ROOT)
    return LANGUAGE_NAME_ALIASES[token] ?: LANGUAGE_OVERRIDES[token]?.takeIf { token.length == 3 }
}

private fun Stream.filenameReleaseDetails(): String {
    val filename = filenameSeparators.replace(pickerDisplayFilename().orEmpty(), " ").trim()
    val titlePrefix = listOfNotNull(name, title)
        .map { filenameSeparators.replace(it, " ").trim() }
        .filter { it.isNotEmpty() && filename.startsWith("$it ", ignoreCase = true) }
        .maxByOrNull(String::length)
    if (titlePrefix != null) return filename.substring(titlePrefix.length)
    val start = releaseMetadataStart.find(filename) ?: return ""
    return filename.substring(start.range.last + 1)
}

internal fun Stream.pickerLanguages(
    provider: StreamPickerProviderLine?,
    mediaTitles: Set<String> = emptySet(),
    captions: List<String> = emptyList(),
): List<String> {
    val declared = clientResolve?.stream?.raw?.parsed?.languages.orEmpty()
        .flatMap { it.split(languageListSeparator) }.mapNotNull(::declaredLanguage)
    if (declared.isNotEmpty()) return declared.map(::languageCodeToName).distinct()

    val codes = linkedSetOf<String>()
    for (rawField in provider?.releaseLabels.orEmpty() + badges.map { it.name } + captions) {
        if (mediaTitles.any { it.equals(rawField, ignoreCase = true) }) continue
        val field = rawField.replaceFirst(languageFieldPrefix, "")
        val declaration = languageDeclaration.matchEntire(field)?.groupValues?.get(1)
        val flagField = declaration ?: rawField
        val flags = regionFlag.findAll(flagField).toList()
        if (flags.isNotEmpty() && regionFlag.replace(flagField, "").all { it.isWhitespace() || it in ",;+&/|\uFE0F" }) {
            flags.mapNotNullTo(codes) { languageFlags[it.value] }
            continue
        }
        if (declaration != null) {
            declaration.split(languageListSeparator).mapNotNullTo(codes, ::declaredLanguage)
        } else {
            val languages = field.split(languageListSeparator).map { releaseLanguage(it.trim()) }
            if (languages.all { it != null }) languages.filterNotNullTo(codes)
        }
    }
    // Scan only the release portion of a filename. A title can contain words such as
    // "French" or "It", and DV and AV1 are video formats even when capitalized.
    val suffixes = if (captions.isEmpty() && mediaTitles.isEmpty()) {
        listOf(filenameReleaseDetails())
    } else {
        (captions + listOfNotNull(pickerDisplayFilename())).mapNotNull { it.pickerReleaseMetadata(mediaTitles) }
    }
    for (suffix in suffixes) {
        val audioMetadata = subtitleDeclaration.find(suffix)?.let { suffix.substring(0, it.range.first) } ?: suffix
        for (word in releaseWord.findAll(audioMetadata)) releaseLanguage(word.value)?.let(codes::add)
    }
    return codes.map(::languageCodeToName).distinct()
}

internal fun Stream.pickerAccessibilityLabels(
    provider: StreamPickerProviderLine?,
    mediaTitles: Set<String>,
    captions: List<String>,
): List<String> =
    (captions + provider?.releaseLabels.orEmpty() + badges.map { it.name } + listOfNotNull(pickerDisplayFilename()))
        .asSequence()
        .filterNot { field -> mediaTitles.any { it.equals(field, ignoreCase = true) } }
        .map { it.pickerReleaseMetadata(mediaTitles) ?: it }
        .map { filenameSeparators.replace(it, " ").trim() }
        .mapNotNull { field ->
            val flag = presentationVariant.matchEntire(field) ?: presentationVariant.find(field)?.takeIf {
                releaseMetadataStart.containsMatchIn(field)
            }
            when (flag?.value?.lowercase(Locale.ROOT)) {
                "audio description", "audio described", "descriptive audio" -> "Audio Description"
                "sign language" -> "Sign Language"
                "commentary", "director commentary", "directors commentary", "director s commentary", "audio commentary" -> "Commentary"
                else -> null
            }
        }
        .distinct().toList()

/** Release flags, editions and speaker layouts supplement explicitly or conventionally identified languages. */
internal fun Stream.pickerVariantLabels(provider: StreamPickerProviderLine): List<String> {
    val sourceTitles = listOfNotNull(name, title).filterNot { it.contains('•') || it.contains('·') }
    val metadata = provider.releaseLabels + sourceTitles + listOfNotNull(behaviorHints?.filename) +
        badges.map { it.name }
    val variants = pickerLanguages(provider).toCollection(linkedSetOf())
    declaredPickerEdition()?.let(variants::add)
    for (field in metadata) {
        regionFlag.findAll(field).forEach { variants += it.value }
        editionOrLayout.findAll(field).forEach { variants += it.value.replace('_', ' ').replace('-', ' ') }
    }
    for (field in provider.releaseLabels + badges.map { it.name } + filenameReleaseDetails()) {
        val words = filenameSeparators.replace(field, " ").trim()
        presentationVariant.findAll(words).forEach { variants += it.value }
    }
    return variants.toList()
}

internal fun Stream.pickerBackupDescription(primary: Stream): String? {
    val primaryLabels = primary.pickerProviderLine()?.releaseLabels.orEmpty()
    val differentLabels = pickerProviderLine()?.releaseLabels.orEmpty().filter { label ->
        primaryLabels.none { it.equals(label, ignoreCase = true) }
    }
    if (differentLabels.isNotEmpty()) return differentLabels.distinct().joinToString(" · ")
    return pickerDisplayFilename()?.takeUnless { it == primary.pickerDisplayFilename() }
}

internal fun Stream.pickerDisplayFilename(): String? = behaviorHints?.filename
    ?.takeUnless { "://" in it || it.any { c -> c.isISOControl() || c in "?#@=" } }
    ?.substringAfterLast('/')?.substringAfterLast('\\')?.trim()?.takeIf(String::isNotEmpty)

internal val headlineFormats = setOf(StreamPickerBadgeKind.RESOLUTION, StreamPickerBadgeKind.HDR,
    StreamPickerBadgeKind.DOLBY_VISION, StreamPickerBadgeKind.AUDIO)

internal fun Stream.pickerHeadline(
    provider: StreamPickerProviderLine,
    watchFormats: List<StreamPickerBadge>,
    hiddenFormats: List<StreamPickerBadge> = emptyList()
): String {
    val formats = watchFormats.map { it.label }
    val renderedFormats = formats + hiddenFormats.map { it.label }
    val labels = pickerVariantLabels(provider).map { label ->
        if (label.startsWith("extended", ignoreCase = true)) label.replace('.', ' ') else label
    }
    val hasNamedExtendedCut = labels.any { it.startsWith("extended ", ignoreCase = true) }
    val variants = (listOfNotNull(declaredPickerEdition()) + labels).filterNot { label ->
        (hasNamedExtendedCut && label.equals("extended", ignoreCase = true)) ||
            renderedFormats.any { it.contains(label, ignoreCase = true) }
    }
    val edition = declaredPickerEdition()?.takeIf { it in variants }
    return (listOfNotNull(edition) + formats + variants)
        .distinctBy { filenameSeparators.replace(it, " ").trim().lowercase(Locale.ROOT) }
        .joinToString(" · ")
}

private fun Stream.pickerMatch(
    formatTag: (String) -> String? = { qualityBadges(listOf(it)).firstOrNull()?.label?.lowercase() }
): StreamPickerMatch? {
    val directUrl = url ?: return null
    if (!directUrl.startsWith("https://", true) && !directUrl.startsWith("http://", true)) return null
    if (serverTarget != null || clientResolve != null || getStreamUrl() != directUrl) return null
    val provider = pickerProviderLine() ?: return null
    val formats = pickerQualityBadges(provider).toSet().takeIf { it.isNotEmpty() } ?: return null
    val hints = behaviorHints
    val videoHash = hints?.videoHash?.trim()?.lowercase()?.takeIf(String::isNotEmpty)
    val torrentHash = getEffectiveInfoHash()?.trim()?.lowercase()?.takeIf(String::isNotEmpty)
    val filename = hints?.filename?.trim()?.replace('\\', '/')
    val fileIndex = getEffectiveFileIdx()?.takeIf { it >= 0 }
    val onlyOneFormatWithoutFileEvidence =
        formats.size == 1 && filename.isNullOrBlank() && videoHash == null && torrentHash == null
    // Unconfigured clients still see explicit format labels. Those labels and a rounded size
    // alone are too little evidence to offer an alternate as the same release.
    if (badges.isEmpty() && videoHash == null && torrentHash == null && filename.isNullOrBlank()) return null
    // Unindexed pack members can share a basename under different, case-sensitive paths.
    val nameIdentity = when {
        videoHash != null -> null
        torrentHash == null -> filename?.substringAfterLast('/')?.lowercase()
        fileIndex == null -> filename
        else -> null
    }
    if (torrentHash != null && videoHash == null && fileIndex == null && nameIdentity.isNullOrBlank()) return null
    return StreamPickerMatch(
        addonName, pluginSourceName, provider.source.lowercase(), provider.service.lowercase(),
        provider.size.lowercase().filterNot(Char::isWhitespace).replace(',', '.'), formats,
        videoHash, torrentHash, fileIndex, hints?.videoSize?.takeIf { it > 0 }, nameIdentity,
        // Preserve opaque provider labels when a rounded size and one format are all
        // that corroborate a release. A short ISO tag can also distinguish audio tracks.
        pickerVariantLabels(provider).map { it.lowercase(Locale.ROOT) }.toSet() +
            provider.releaseLabels.map { it.lowercase(Locale.ROOT) }.filter { it in isoLanguages || onlyOneFormatWithoutFileEvidence },
        // A headline shows the preferred codec, while equivalence must retain every stated audio variant.
        badges.mapTo(mutableSetOf()) { badge ->
            formatTag(badge.name) ?: badge.name.trim().lowercase()
        } + provider.releaseLabels.mapNotNull(formatTag),
        subtitles.mapTo(mutableSetOf()) { it.lang.lowercase() }, hints?.audioDelayMs to hints?.audioDelayLanguage
    )
}
