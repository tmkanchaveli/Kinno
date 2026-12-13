package com.nuvio.tv.ui.screens.stream

import com.nuvio.tv.domain.model.Stream
import java.text.Normalizer

internal data class StreamPickerProviderLine(
    val source: String,
    val service: String,
    val size: String,
    val backupCount: Int?,
    val releaseLabels: List<String> = emptyList()
)

// Aggregators can prefix their source details with a marked source and debrid provider.
// A marked debrid service and a leading size distinguish this format from ordinary captions.
private val streamPickerProviderPrefix = Regex(
    """^[\s\p{Zs}]*(?:[🧲🔍☄][\uFE0E\uFE0F]?[\s\p{Zs}]*)?([\p{L}\d][\p{L}\d ._+()'-]{0,47})[\s\p{Zs}]*[•·][\s\p{Zs}]*""" +
        """[⚡💎][\uFE0E\uFE0F]?[\s\p{Zs}]*([\p{L}\d][\p{L}\d ._+()'-]{0,47})[\s\p{Zs}]*[•·][\s\p{Zs}]*""" +
        """(?:💾\uFE0F?[\s\p{Zs}]*)?([\s\S]+)$"""
)
// Accept unmarked provider captions for display only. Playback grouping still requires
// the original marked format so a presentation choice cannot manufacture a backup.
private val plainPickerProviderPrefix = Regex(
    """^([\p{L}\d][\p{L}\d ._+()'-]{0,47})\s*[•·]\s*([\p{L}\d][\p{L}\d ._+()'-]{0,47})\s*[•·]\s*([\s\S]+)$"""
)
private val streamPickerLeadingSize = Regex(
    """^\d+(?:[.,]\d+)?\s*[KMGT]i?B\b""",
    RegexOption.IGNORE_CASE
)
private val streamPickerDetailsSeparator = Regex("[•·]")
private val streamPickerBackupCount = Regex("""\+([1-9]\d*)\s+backups?""", RegexOption.IGNORE_CASE)
private val editionSeparators = Regex("""[._-]+""")
private val displayableReleaseLabel = Regex("""[\p{L}\p{N}\p{So}][\p{L}\p{N}\p{So}\p{Zs}\uFE0F._(),'’+\-]{0,79}""")

// Only promote a complete provider field. Film names can also contain words like "final cut".
private val editionField = Regex(
    """(?i)\b(?:theatrical(?: cut| edition| version)?|extended(?: cut| edition| version)?|director(?:['’]?s)? cut|collector['’]?s edition|final cut|festival cut|special edition|unrated(?: cut| edition)?|uncut|remastered(?: edition)?|imax(?: enhanced)?|open matte)\b"""
)

internal fun Stream.declaredPickerEdition(): String? {
    val fields = sequenceOf(clientResolve?.stream?.raw?.parsed?.edition, title, description).filterNotNull()
        .flatMap { it.split('•', '·', '\n').asSequence() }
        .map(String::trim)
    var framing: String? = null
    for (field in fields) {
        if (!editionField.matches(field)) continue
        if (!field.isPickerFraming()) return field
        if (framing == null) framing = field
    }
    return framing
}

internal fun Stream.pickerRowEdition(
    provider: StreamPickerProviderLine?,
    mediaTitles: Set<String>,
    fields: List<String>,
): String? {
    val fieldsWithoutTitle = (provider?.releaseLabels.orEmpty() + fields)
        .filterNot { field -> mediaTitles.any { it.equals(field, ignoreCase = true) } }
    return sequenceOf(declaredPickerEdition()).filterNotNull()
        .filterNot { edition -> mediaTitles.any { it.equals(edition, ignoreCase = true) } }
        .plus(fieldsWithoutTitle.asSequence().filter(editionField::matches))
        .plus((fieldsWithoutTitle + listOfNotNull(pickerDisplayFilename())).asSequence().mapNotNull {
            it.pickerReleaseMetadata(mediaTitles)?.replace(editionSeparators, " ")
                ?.let { suffix -> editionField.findAll(suffix).firstOrNull { match -> !match.value.isPickerFraming() }?.value }
        })
        .firstOrNull { !it.isPickerFraming() }
}

internal fun streamPickerProviderLine(text: String?): StreamPickerProviderLine? {
    val parts = text?.let(streamPickerProviderPrefix::matchEntire) ?: return null
    return pickerProviderFields(parts.destructured)
}

private fun pickerProviderFields(parts: MatchResult.Destructured): StreamPickerProviderLine? {
    val (source, service, details) = parts
    val fields = streamPickerDetailsSeparator.split(details)
    val size = Normalizer.normalize(fields.first().trim(), Normalizer.Form.NFKC)
    if (!streamPickerLeadingSize.matches(size)) return null
    val detailsFields = fields.drop(1).map { Normalizer.normalize(it.trim(), Normalizer.Form.NFKC) }
    val backupCount = detailsFields.firstNotNullOfOrNull { value ->
        streamPickerBackupCount.matchEntire(value)?.groupValues?.get(1)?.toIntOrNull()
    }
    return StreamPickerProviderLine(source.trim(), service.trim(), size, backupCount,
        detailsFields.filter { displayableReleaseLabel.matches(it) || isPickerLanguageDeclaration(it) })
}

internal fun Stream.pickerProviderLine(): StreamPickerProviderLine? =
    streamPickerProviderLine(getDisplayDescription()) ?: streamPickerProviderLine(getDisplayNameOrNull())

internal fun Stream.pickerDisplayProviderLine(): StreamPickerProviderLine? =
    pickerProviderLine() ?: sequenceOf(getDisplayDescription(), getDisplayNameOrNull()).filterNotNull()
        .mapNotNull { plainPickerProviderPrefix.matchEntire(it.trim())?.let { match -> pickerProviderFields(match.destructured) } }
        .firstOrNull { qualityBadges(it.releaseLabels).isNotEmpty() || it.releaseLabels.any(String::isPickerPresentationFormat) }

internal fun StreamPickerProviderLine.sameProvider(other: StreamPickerProviderLine?): Boolean =
    source.equals(other?.source, ignoreCase = true) && service.equals(other?.service, ignoreCase = true)

internal fun groupStreamsByProvider(streams: List<Stream>): List<Stream> =
    streams.groupBy { it.addonName }.values.flatMap { addonStreams ->
        addonStreams.groupBy { it.pluginSourceName?.takeIf(String::isNotBlank) ?: it.addonName }
            .entries.sortedBy { it.key.lowercase() }
            .flatMap { (_, pluginStreams) ->
                pluginStreams.groupBy { stream ->
                    stream.pickerProviderLine()?.let { it.source.lowercase() to it.service.lowercase() }
                }.values.flatten()
            }
    }

internal fun streamProviderHeader(
    stream: Stream,
    previous: Stream? = null,
    groupByAddon: Boolean = false
): String? {
    val differentAddon = previous?.addonName != stream.addonName
    val differentPlugin = previous?.pluginSourceName != stream.pluginSourceName
    val addon = stream.addonName.takeIf { groupByAddon && it.isNotBlank() && differentAddon }
    val provider = stream.pluginSourceName?.takeIf {
        it.isNotBlank() && it != stream.addonName && (differentAddon || differentPlugin)
    }
    val previousLine = previous?.takeUnless { differentAddon || differentPlugin }?.pickerDisplayProviderLine()
    val pair = stream.pickerDisplayProviderLine()?.takeUnless { it.sameProvider(previousLine) }
    return listOfNotNull(addon, provider, pair?.source, pair?.service)
        .distinctBy { it.lowercase() }
        .joinToString(" · ")
        .takeIf(String::isNotEmpty)
}
