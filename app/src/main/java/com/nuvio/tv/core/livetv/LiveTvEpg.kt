/*
 * Adapted from LiveTvEpg.kt in luqmanfadlli/NuvioMobile-Enhanced (GPL-3.0),
 * commit 30da4fe36902b014416bede9d0c7e986d28cfb06.
 * Native TV adaptation uses bounded SAX XML parsing and JVM gzip/time support.
 */
package com.nuvio.tv.core.livetv

import java.io.ByteArrayInputStream
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.PushbackInputStream
import java.io.Reader
import java.io.StringReader
import java.nio.charset.Charset
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale
import java.util.zip.GZIPInputStream
import javax.xml.parsers.SAXParserFactory
import kotlinx.coroutines.CancellationException
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler

private const val DEFAULT_PROGRAM_DURATION = 60L * 60L * 1000L
private const val MAX_GUIDE_PROGRAMS = 100_000
private const val MAX_GUIDE_CHANNELS = 50_000
private const val MAX_RETAINED_TEXT_CHARS = 8 * 1024 * 1024

fun decodeLiveTvEpg(body: ByteArray, maxBytes: Int = LIVE_TV_MAX_BYTES): String {
    require(maxBytes > 0) { "Guide limit must be positive" }
    if (body.size > maxBytes) throw LiveTvException("The guide exceeds the size limit.")
    val isGzip = body.size >= 2 && body[0] == 0x1f.toByte() && body[1] == 0x8b.toByte()
    val bytes = if (isGzip) {
        try {
            GZIPInputStream(ByteArrayInputStream(body)).use { it.readLiveTvBounded(maxBytes) }
        } catch (error: LiveTvException) {
            throw error
        } catch (_: Exception) {
            throw LiveTvException("The compressed guide could not be read.")
        }
    } else body
    return bytes.inputStream().xmlTextReader().use { it.readText().removePrefix("\uFEFF") }
}

fun parseXmlTv(
    content: String,
    windowStartMillis: Long = Long.MIN_VALUE,
    windowEndMillis: Long = Long.MAX_VALUE,
    maxBytes: Int = LIVE_TV_MAX_BYTES,
): LiveTvEpgGuide {
    require(maxBytes > 0 && windowStartMillis <= windowEndMillis) { "Invalid guide limits" }
    if (content.length > maxBytes || content.toByteArray(Charsets.UTF_8).size > maxBytes) {
        throw LiveTvException("The guide exceeds the size limit.")
    }
    return parseXmlTvDocument(XmlTvHandler(windowStartMillis, windowEndMillis, null, {})) { StringReader(content) }
}

/**
 * XMLTV declares channels before programmes. Resolve the small channel directory first,
 * then retain only selected-channel programmes in the requested time window. No feed-sized
 * byte array, decoded string, or irrelevant programme descriptions are retained.
 */
fun parseXmlTvStream(
    input: InputStream,
    channels: List<LiveTvChannel>? = null,
    windowStartMillis: Long = Long.MIN_VALUE,
    windowEndMillis: Long = Long.MAX_VALUE,
    maxBytes: Int = LIVE_TV_EPG_MAX_BYTES,
    checkCancelled: () -> Unit = {},
): LiveTvEpgGuide {
    require(maxBytes > 0 && windowStartMillis <= windowEndMillis) { "Invalid guide limits" }
    val handler = XmlTvHandler(windowStartMillis, windowEndMillis, channels?.let(::EpgChannelSelection), checkCancelled)
    return parseXmlTvDocument(handler) {
        val encoded = PushbackInputStream(LiveTvBoundedInputStream(input, maxBytes, checkCancelled), 2)
        val first = encoded.read()
        val second = encoded.read()
        if (second >= 0) encoded.unread(second)
        if (first >= 0) encoded.unread(first)
        val decoded = if (first == 0x1f && second == 0x8b) GZIPInputStream(encoded) else encoded
        LiveTvBoundedInputStream(decoded, maxBytes, checkCancelled).xmlTextReader()
    }
}

/** Detect the XML byte encoding before applying the character-level declaration guard. */
private fun InputStream.xmlTextReader(): Reader {
    val input = BufferedInputStream(this)
    val headerLimit = 8192
    input.mark(headerLimit + 1)
    val prefix = IntArray(4) { input.read() }
    input.reset()
    val charset = when {
        prefix.contentEquals(intArrayOf(0, 0, 0xfe, 0xff)) || prefix.contentEquals(intArrayOf(0, 0, 0, 0x3c)) -> Charset.forName("UTF-32BE")
        prefix.contentEquals(intArrayOf(0xff, 0xfe, 0, 0)) || prefix.contentEquals(intArrayOf(0x3c, 0, 0, 0)) -> Charset.forName("UTF-32LE")
        prefix[0] == 0xfe && prefix[1] == 0xff || prefix[0] == 0 && prefix[1] == 0x3c -> Charsets.UTF_16BE
        prefix[0] == 0xff && prefix[1] == 0xfe || prefix[0] == 0x3c && prefix[1] == 0 -> Charsets.UTF_16LE
        prefix.contentEquals(intArrayOf(0x3c, 0x3f, 0x78, 0x6d)) -> {
            val declaration = StringBuilder()
            for (expected in "<?xml") {
                if (input.read() != expected.code) break
                declaration.append(expected)
            }
            if (declaration.length == 5 && input.read().toChar().isWhitespace()) {
                declaration.append(' ')
                while (!declaration.endsWith("?>")) {
                    val next = input.read()
                    if (next == -1 || declaration.length >= headerLimit) throw LiveTvException("Invalid XML declaration.")
                    declaration.append(next.toChar())
                }
            }
            xmlEncoding.find(declaration)?.groupValues?.get(2)?.let(Charset::forName) ?: Charsets.UTF_8
        }
        else -> Charsets.UTF_8
    }
    input.reset()
    return InputStreamReader(input, charset)
}

private val xmlEncoding = Regex("""\sencoding\s*=\s*(["'])([A-Za-z][A-Za-z0-9._-]*)\1""")

private fun parseXmlTvDocument(handler: XmlTvHandler, openText: () -> Reader): LiveTvEpgGuide {
    try {
        XmlTvSafeReader(openText()).use { safeText ->
            val factory = SAXParserFactory.newInstance().apply {
                isNamespaceAware = true
                isValidating = false
                listOf(
                    "http://xml.org/sax/features/external-general-entities" to false,
                    "http://xml.org/sax/features/external-parameter-entities" to false,
                    "http://apache.org/xml/features/nonvalidating/load-external-dtd" to false,
                    "http://javax.xml.XMLConstants/feature/secure-processing" to true,
                ).forEach { (name, enabled) -> runCatching { setFeature(name, enabled) } }
            }
            val reader = factory.newSAXParser().xmlReader
            reader.entityResolver = org.xml.sax.EntityResolver { _, _ -> InputSource(StringReader("")) }
            reader.contentHandler = handler
            reader.errorHandler = handler
            reader.parse(InputSource(safeText))
        }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        throw LiveTvException("The guide is invalid or exceeds the supported limits.")
    }
    return handler.guide()
}

/** Reject declarations before SAX consumes them, including tokens crossing read boundaries. */
private class XmlTvSafeReader(private val input: Reader) : Reader() {
    private val entityToken = "<!ENTITY"
    private var matched = 0
    private var first = true
    override fun read(buffer: CharArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        var count = input.read(buffer, offset, length)
        if (first && count > 0) {
            first = false
            if (buffer[offset] == '\uFEFF') {
                buffer.copyInto(buffer, offset, offset + 1, offset + count)
                count--
                if (count == 0) return read(buffer, offset, length)
            }
        }
        for (index in offset until offset + count.coerceAtLeast(0)) {
            val char = buffer[index]
            matched = if (matched == 0) {
                if (char == '<') 1 else 0
            } else {
                if (char.uppercaseChar() == entityToken[matched]) matched + 1 else if (char == '<') 1 else 0
            }
            if (matched == entityToken.length) throw LiveTvException("Guide entity declarations are not supported.")
        }
        return count
    }
    override fun close() = input.close()
}

private class EpgChannelSelection(channels: List<LiveTvChannel>) {
    private val exactIds = channels.flatMap { listOfNotNull(it.id, it.epgId) }
        .map { it.trim().lowercase(Locale.ROOT) }.toSet()
    private val wantedNames = channels.flatMap { listOfNotNull(it.epgId, it.name) }
        .map(::normalizeEpgChannelName).filter(String::isNotBlank).toSet()
    private val selected = hashMapOf<String, Boolean>()
    private var idChars = 0

    fun declare(id: String, names: List<String>): Boolean = matches(id, names).also { remember(id, it) }

    fun includes(id: String): Boolean = selected[id] ?: matches(id, emptyList()).also {
        remember(id, it)
    }

    private fun remember(id: String, matches: Boolean) {
        if (id !in selected) {
            if (selected.size >= MAX_GUIDE_CHANNELS || id.length > 2 * 1024 * 1024 - idChars) {
                throw SAXException("Guide channel limit")
            }
            idChars += id.length
        }
        selected[id] = matches
    }

    private fun matches(id: String, names: List<String>): Boolean =
        id.lowercase(Locale.ROOT) in exactIds || epgChannelAliases(id, names).any { it in wantedNames }
}

private class XmlTvHandler(
    private val from: Long,
    private val until: Long,
    private val selection: EpgChannelSelection?,
    private val checkCancelled: () -> Unit,
) : DefaultHandler() {
    private val names = linkedMapOf<String, MutableList<String>>()
    private val programs = linkedMapOf<String, MutableList<LiveTvProgram>>()
    private var channelId: String? = null
    private var channelNames = mutableListOf<String>()
    private var programChannel: String? = null
    private var start: Long? = null
    private var end: Long? = null
    private var title: String? = null
    private var description: String? = null
    private var category: String? = null
    private var imageUrl: String? = null
    private var textField: String? = null
    private var textDepth = 0
    private val text = StringBuilder()
    private var depth = 0
    private var programCount = 0
    private var channelCount = 0
    private var retainedTextChars = 0

    override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes) {
        checkCancelled()
        depth++
        if (depth > 32) throw SAXException("Guide nesting limit")
        val tag = localName?.takeIf(String::isNotBlank) ?: qName.orEmpty()
        when (tag) {
            "channel" -> {
                channelId = attributes.getValue("id")?.trim()?.takeIf(String::isNotBlank)
                if (++channelCount > MAX_GUIDE_CHANNELS) throw SAXException("Guide channel limit")
                if ((channelId?.length ?: 0) > 2048) throw SAXException("Guide channel id limit")
                channelNames = mutableListOf()
            }
            "programme" -> {
                val id = attributes.getValue("channel")?.trim()?.takeIf(String::isNotBlank)
                if ((id?.length ?: 0) > 2048) throw SAXException("Guide channel id limit")
                programChannel = id?.takeIf { selection?.includes(it) != false }
                start = if (programChannel != null) attributes.getValue("start")?.let(::parseXmlTvTime) else null
                end = if (programChannel != null) attributes.getValue("stop")?.let(::parseXmlTvTime) else null
                if (start == null || start!! > until || (end != null && end!! <= from)) programChannel = null
                title = null
                description = null
                category = null
                imageUrl = null
            }
            "icon" -> if (programChannel != null && imageUrl == null) {
                imageUrl = attributes.getValue("src")?.trim()?.takeIf { value ->
                    isWebUrl(value) && runCatching { !java.net.URI(value).host.isNullOrBlank() }.getOrDefault(false)
                }
            }
            "display-name", "title", "desc", "category" -> if (textField == null &&
                ((tag == "display-name" && channelId != null) || (tag != "display-name" && programChannel != null))) {
                textField = tag
                textDepth = depth
                text.setLength(0)
            }
        }
    }

    override fun characters(ch: CharArray, start: Int, length: Int) {
        if (textField == null) return
        if (length > 65_536 - text.length) throw SAXException("Guide text limit")
        text.append(ch, start, length)
    }

    override fun endElement(uri: String?, localName: String?, qName: String?) {
        val tag = localName?.takeIf(String::isNotBlank) ?: qName.orEmpty()
        if (textField == tag && textDepth == depth) {
            val value = text.toString().trim().takeIf(String::isNotBlank)
            if (value != null) when (tag) {
                "display-name" -> if (channelNames.size < 20) channelNames.add(value.take(2048))
                "title" -> if (title == null) title = value
                "desc" -> if (description == null) description = value
                "category" -> if (category == null) category = value
            }
            textField = null
            text.setLength(0)
        }
        when (tag) {
            "channel" -> {
                channelId?.let { id ->
                    if (selection?.declare(id, channelNames) != false) {
                        retainText(id.length + channelNames.sumOf(String::length))
                        names[id] = channelNames
                    }
                }
                channelId = null
            }
            "programme" -> {
                val key = programChannel
                val begins = start
                val heading = title
                if (key != null && begins != null && heading != null && begins <= until && (end == null || end!! > from)) {
                    if (++programCount > MAX_GUIDE_PROGRAMS) throw SAXException("Guide programme limit")
                    retainText(key.length + heading.length + (description?.length ?: 0) + (category?.length ?: 0) + (imageUrl?.length ?: 0))
                    programs.getOrPut(key) { mutableListOf() }.add(LiveTvProgram(heading, begins, end ?: -1L, description, category, imageUrl))
                }
                programChannel = null
            }
        }
        depth--
    }

    private fun retainText(count: Int) {
        if (count > MAX_RETAINED_TEXT_CHARS - retainedTextChars) throw SAXException("Guide retained text limit")
        retainedTextChars += count
    }

    fun guide(): LiveTvEpgGuide = LiveTvEpgGuide(
        programsByChannelId = programs.mapValues { (_, values) ->
            checkCancelled()
            finalizeEpgPrograms(values, from, until)
        }.filterValues { it.isNotEmpty() },
        displayNamesByChannelId = names.mapValues { it.value.distinct() },
    )
}

internal fun finalizeEpgPrograms(programs: List<LiveTvProgram>, from: Long = Long.MIN_VALUE, until: Long = Long.MAX_VALUE): List<LiveTvProgram> {
    val sorted = programs.sortedBy { it.startMillis }.distinctBy { it.startMillis }
    return sorted.mapIndexed { index, program ->
        if (program.endMillis > program.startMillis) program else program.copy(
            endMillis = sorted.getOrNull(index + 1)?.startMillis ?: program.startMillis + DEFAULT_PROGRAM_DURATION,
        )
    }.filter { it.endMillis > from && it.startMillis <= until }
}

/** XMLTV uses UTC when no explicit timezone is present. Invalid calendar values are rejected. */
fun parseXmlTvTime(value: String): Long? {
    val match = Regex("^(\\d{8}|\\d{10}|\\d{12}|\\d{14})\\s*(Z|UTC|GMT|[+-]\\d{2}:?\\d{2})?$", RegexOption.IGNORE_CASE).matchEntire(value.trim()) ?: return null
    val digits = match.groupValues[1]
    return runCatching {
        val date = LocalDateTime.of(
            digits.substring(0, 4).toInt(), digits.substring(4, 6).toInt(), digits.substring(6, 8).toInt(),
            if (digits.length >= 10) digits.substring(8, 10).toInt() else 0,
            if (digits.length >= 12) digits.substring(10, 12).toInt() else 0,
            if (digits.length >= 14) digits.substring(12, 14).toInt() else 0,
        )
        val zone = match.groupValues[2].uppercase(Locale.ROOT)
        val offset = if (zone.isBlank() || zone in setOf("Z", "UTC", "GMT")) ZoneOffset.UTC else ZoneOffset.of(zone)
        date.toInstant(offset).toEpochMilli()
    }.getOrNull()
}

fun matchEpgToChannels(guide: LiveTvEpgGuide, channels: List<LiveTvChannel>): Map<String, List<LiveTvProgram>> {
    val byId = guide.programsByChannelId.entries.associate { it.key.trim().lowercase(Locale.ROOT) to it.value }
    val nameMatches = linkedMapOf<String, MutableSet<String>>()
    guide.programsByChannelId.keys.forEach { id ->
        epgChannelAliases(id, guide.displayNamesByChannelId[id].orEmpty()).forEach { name -> nameMatches.getOrPut(name) { linkedSetOf() }.add(id) }
    }
    return buildMap {
        channels.forEach { channel ->
            val exact = byId[channel.id.lowercase(Locale.ROOT)] ?: channel.epgId?.trim()?.lowercase(Locale.ROOT)?.let(byId::get)
            val fallback = if (exact == null) listOfNotNull(channel.epgId, channel.name).firstNotNullOfOrNull { alias ->
                val candidates = nameMatches[normalizeEpgChannelName(alias)]
                candidates?.singleOrNull()?.let(guide.programsByChannelId::get)
            } else null
            (exact ?: fallback)?.takeIf { it.isNotEmpty() }?.let { put(channel.id, it) }
        }
    }
}

private fun epgChannelAliases(id: String, names: List<String>): List<String> =
    (names + id + withoutEpgCountrySuffix(id)).map(::normalizeEpgChannelName).filter(String::isNotBlank)

private val EPG_COUNTRY_CODES = buildSet {
    add("uk") // Common XMLTV spelling for the ISO GB country code.
    Locale.getISOCountries().forEach { country ->
        add(country.lowercase(Locale.ROOT))
        add(Locale("", country).isO3Country.lowercase(Locale.ROOT))
    }
}

private fun withoutEpgCountrySuffix(id: String): String =
    if (id.substringAfterLast('.', "").lowercase(Locale.ROOT) in EPG_COUNTRY_CODES) {
        id.substringBeforeLast('.')
    } else id

private val EPG_BRACKETS = Regex("\\([^)]*\\)|\\[[^\\]]*\\]|\\{[^}]*\\}")
private val EPG_COUNTRY_PREFIX = Regex("^[a-z]{2,3}\\s*[:|]\\s*")
private val EPG_SEPARATORS = Regex("[^\\p{L}\\p{N}]+")
private val EPG_QUALITY_WORDS = setOf("hd", "fhd", "uhd", "sd", "4k", "hevc")

/** Both lists come from chronologically ordered channel schedules. Fresh listings take precedence. */
internal fun retainMissingGuideCoverage(fresh: List<LiveTvProgram>, cached: List<LiveTvProgram>, oldest: Long): List<LiveTvProgram> {
    var firstFresh = 0
    val retained = cached.filter { old ->
        while (firstFresh < fresh.size && fresh[firstFresh].endMillis <= old.startMillis) firstFresh++
        old.endMillis > oldest && (firstFresh == fresh.size || fresh[firstFresh].startMillis >= old.endMillis)
    }
    return if (retained.isEmpty()) fresh else (fresh + retained).sortedBy { it.startMillis }
}

fun nowNextPrograms(programs: List<LiveTvProgram>, nowMillis: Long): LiveTvNowNext {
    // Like the grid, the earliest-starting visible programme occupies the overlap, with stable ties.
    val now = programs.asSequence().filter { it.isAiringAt(nowMillis) }.minByOrNull { it.startMillis }
    val after = now?.endMillis ?: nowMillis
    val next = programs.asSequence().filter { it.endMillis > after && it.endMillis > it.startMillis }.minByOrNull { it.startMillis }
    return LiveTvNowNext(now, next)
}

internal fun normalizeEpgChannelName(value: String): String {
    val name = value.lowercase(Locale.ROOT).replace(EPG_BRACKETS, " ").replace(EPG_COUNTRY_PREFIX, "")
    return name.split(EPG_SEPARATORS)
        .filter { it.isNotBlank() && it !in EPG_QUALITY_WORDS }.joinToString("")
}
