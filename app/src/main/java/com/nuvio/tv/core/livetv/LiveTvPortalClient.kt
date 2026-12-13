/*
 * Adapted from LiveTvPortalProviders.kt in luqmanfadlli/NuvioMobile-Enhanced
 * (GPL-3.0), commit 30da4fe36902b014416bede9d0c7e986d28cfb06.
 * Native TV adaptation: injected transport, bounded pagination, no global auth cache.
 */
package com.nuvio.tv.core.livetv

import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val portalJson = Json { ignoreUnknownKeys = true; isLenient = true }
private val portalRequestHeaders = mapOf("Accept" to "application/json, text/plain, */*", "User-Agent" to "NuvioFork/1.0")
private val streamRequestHeaders = mapOf("User-Agent" to LIVE_TV_STREAM_USER_AGENT, "Accept" to "*/*")
private val stalkerStreamHeaders = mapOf(
    "User-Agent" to "Mozilla/5.0 (QtEmbedded; U; Linux; MAG254; en) AppleWebKit/533.3 MAG200 stbapp ver: 4 rev: 2721 Mobile Safari/533.3",
    "X-User-Agent" to "Model: MAG254; Link: Ethernet",
    "Accept" to "*/*",
)

class LiveTvPortalClient(private val http: LiveTvHttp, private val maxStalkerPages: Int = 200) {
    init { require(maxStalkerPages > 0) }

    suspend fun load(source: LiveTvSource): LiveTvSourceResult = safely {
        if (!source.enabled) return@safely LiveTvSourceResult(emptyList())
        when (source.type) {
            LiveTvSourceType.M3U_URL -> {
                val response = http.get(source.url, streamRequestHeaders, LIVE_TV_MAX_BYTES)
                parseM3uSource(response.checkedText(), source.id, source.name, source.url, response.finalUrl ?: source.url)
            }
            LiveTvSourceType.M3U_FILE -> throw LiveTvException("Load the selected playlist file from device storage.")
            LiveTvSourceType.XTREAM -> loadXtream(source)
            LiveTvSourceType.STALKER -> loadStalker(source)
        }
    }

    internal suspend fun prepare(channel: LiveTvChannel, source: LiveTvSource,
        onPortalAuthorization: (PortalMediaAuthorization) -> Unit = {}): LiveTvChannel = safely {
        if (!source.enabled) throw LiveTvException("This Live TV source is disabled.")
        if (channel.sourceId != null && channel.sourceId != source.id) throw LiveTvException("The channel belongs to a different source.")
        if (source.type != LiveTvSourceType.STALKER) return@safely channel
        val command = channel.stalkerCommand?.takeIf(String::isNotBlank)
            ?: return@safely channel.copy(headers = stalkerStreamHeaders)
        // Reauthenticate for each playback preparation. Tokens never cross sources or profiles.
        val token = stalkerToken(source)
        val result = stalkerRequest(source, token, "itv", "create_link", mapOf("cmd" to command)).unwrapObject()
        val url = (result.string("cmd") ?: result.string("url") ?: result.string("stream_url"))?.playableUrl()
        if (url.isNullOrBlank() || !isWebUrl(url)) throw LiveTvException("The portal did not return a playable stream.")
        val portal = stalkerEndpoint(source.url)
        if (url.toHttpUrlOrNull()?.hasSameOrigin(portal) == true) {
            onPortalAuthorization(PortalMediaAuthorization(portal, stalkerCredentials(source, token)))
        }
        // All players and manifests may use these headers anywhere. Portal credentials stay in memory.
        channel.copy(streamUrl = url, headers = stalkerStreamHeaders)
    }

    private suspend fun loadXtream(source: LiveTvSource): LiveTvSourceResult {
        if (source.username.isBlank() || source.password.isBlank()) throw LiveTvException("Enter the Xtream username and password.")
        val base = xtreamBase(source.url)
        val login = xtreamRequest(source, base, null) as? JsonObject
            ?: throw LiveTvException("The Xtream service returned an invalid account response.")
        val user = login["user_info"] as? JsonObject
        if (user?.string("auth") in setOf("0", "false") || user?.string("status")?.lowercase(Locale.ROOT) in setOf("expired", "banned", "disabled")) {
            throw LiveTvException("Xtream did not accept this account. Check the credentials and subscription.")
        }
        val formats = (user?.get("allowed_output_formats") as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.lowercase(Locale.ROOT) }
        val extension = if (formats.isNotEmpty() && "ts" !in formats && "m3u8" in formats) "m3u8" else "ts"
        val categories = xtreamRequest(source, base, "get_live_categories").requireArray().mapNotNull { value ->
            val item = value as? JsonObject ?: return@mapNotNull null
            val id = item.string("category_id") ?: item.string("id") ?: return@mapNotNull null
            id to (item.string("category_name") ?: item.string("name") ?: id)
        }.toMap()
        val channels = xtreamRequest(source, base, "get_live_streams").requireArray().mapNotNull { value ->
            currentCoroutineContext().ensureActive()
            val item = value as? JsonObject ?: return@mapNotNull null
            val id = item.string("stream_id") ?: item.string("id") ?: return@mapNotNull null
            val name = item.string("name") ?: return@mapNotNull null
            // direct_source may be an upstream URL inaccessible to subscribers; use the panel.
            val streamUrl = base.newBuilder().addPathSegment("live").addPathSegment(source.username)
                .addPathSegment(source.password).addPathSegment("$id.$extension").build().toString()
            LiveTvChannel(
                id = liveTvChannelId(source.id, "xtream", id), name = name, streamUrl = streamUrl,
                logoUrl = (item.string("stream_icon") ?: item.string("logo"))?.let { base.resolve(it)?.toString() },
                group = item.string("category_id")?.let(categories::get), sourceId = source.id,
                headers = streamRequestHeaders, epgId = item.string("epg_channel_id"), streamType = extension,
            )
        }.distinctBy { it.id }
        if (channels.size > 50_000) throw LiveTvException("The service returned too many channels.")
        val epgUrl = base.newBuilder().addPathSegment("xmltv.php")
            .addQueryParameter("username", source.username).addQueryParameter("password", source.password).build().toString()
        return LiveTvSourceResult(channels, listOf(epgUrl))
    }

    private suspend fun xtreamRequest(source: LiveTvSource, base: HttpUrl, action: String?): JsonElement {
        val url = base.newBuilder().addPathSegment("player_api.php")
            .addQueryParameter("username", source.username).addQueryParameter("password", source.password)
            .apply { action?.let { addQueryParameter("action", it) } }.build()
        return getJson(url.toString(), portalRequestHeaders)
    }

    private suspend fun loadStalker(source: LiveTvSource): LiveTvSourceResult {
        val token = stalkerToken(source)
        val genres = stalkerRequest(source, token, "itv", "get_genres").unwrap().requireArray().mapNotNull { value ->
            val item = value as? JsonObject ?: return@mapNotNull null
            val id = item.string("id") ?: item.string("alias") ?: return@mapNotNull null
            id to (item.string("title") ?: item.string("name") ?: id)
        }.toMap()
        val channels = linkedMapOf<String, LiveTvChannel>()
        for (page in 1..maxStalkerPages) {
            currentCoroutineContext().ensureActive()
            val response = stalkerRequest(source, token, "itv", "get_ordered_list", mapOf("p" to page.toString())).unwrap()
            val data = response.requireArray()
            if (data.isEmpty()) break
            val previousSize = channels.size
            data.forEach { value ->
                val item = value as? JsonObject ?: return@forEach
                val remoteId = item.string("id") ?: return@forEach
                val command = item.string("cmd") ?: item.string("mc_cmd") ?: item.string("url") ?: return@forEach
                val name = item.string("name") ?: item.string("title") ?: return@forEach
                val id = liveTvChannelId(source.id, "stalker", remoteId)
                channels[id] = LiveTvChannel(
                    id = id, name = name, streamUrl = command.playableUrl(),
                    logoUrl = (item.string("logo") ?: item.string("logo_url"))?.let { source.url.toHttpUrlOrNull()?.resolve(it)?.toString() },
                    group = (item.string("tv_genre_id") ?: item.string("genre_id"))?.let(genres::get),
                    sourceId = source.id, headers = streamRequestHeaders, stalkerCommand = command,
                    epgId = item.string("xmltv_id"),
                )
            }
            if (channels.size > 50_000) throw LiveTvException("The portal returned too many channels.")
            val total = (response as? JsonObject)?.string("total_items")?.toIntOrNull()
            if (channels.size == previousSize || (total != null && channels.size >= total)) break
            if (page == maxStalkerPages) throw LiveTvException("The portal channel list exceeds the supported page limit.")
        }
        // Guide failure does not prevent channel playback. No token/session is retained.
        val guide = try {
            loadStalkerGuide(source, token)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
        return LiveTvSourceResult(channels.values.toList(), guide = guide, guideFailed = guide == null)
    }

    private suspend fun loadStalkerGuide(source: LiveTvSource, token: String): LiveTvEpgGuide {
        val response = stalkerRequest(source, token, "itv", "get_epg_info", mapOf("period" to "48")).unwrapObject()
        val failed = when (val error = response["error"]) {
            is JsonPrimitive -> error.contentOrNull?.trim()?.lowercase(Locale.ROOT).orEmpty() !in setOf("", "0", "false")
            is JsonObject -> error.isNotEmpty()
            is JsonArray -> error.isNotEmpty()
            null -> false
        }
        if (failed) throw LiveTvException("The portal could not provide its guide.")
        val data = response["data"] as? JsonObject ?: throw LiveTvException("The portal returned an invalid guide response.")
        val programs = data.mapNotNull { (remoteId, value) ->
            val entries = (value as? JsonArray).orEmpty().mapNotNull { entry ->
                val item = entry as? JsonObject ?: return@mapNotNull null
                val title = item.string("name") ?: item.string("title") ?: return@mapNotNull null
                val start = item.string("start_timestamp")?.secondsToMillis() ?: return@mapNotNull null
                val stop = item.string("stop_timestamp")?.secondsToMillis() ?: return@mapNotNull null
                if (stop <= start) return@mapNotNull null
                LiveTvProgram(title, start, stop, item.string("descr"), item.string("category"))
            }
            if (entries.isEmpty()) null else liveTvChannelId(source.id, "stalker", remoteId) to finalizeEpgPrograms(entries)
        }.toMap()
        return LiveTvEpgGuide(programsByChannelId = programs)
    }

    private suspend fun stalkerToken(source: LiveTvSource): String {
        if (!Regex("^[0-9a-fA-F]{2}(:[0-9a-fA-F]{2}){5}$").matches(source.macAddress.trim())) throw LiveTvException("Enter a valid portal MAC address.")
        return stalkerRequest(source, null, "stb", "handshake").unwrapObject().string("token")
            ?: throw LiveTvException("The portal did not authorize this device.")
    }

    private suspend fun stalkerRequest(source: LiveTvSource, token: String?, type: String, action: String, extra: Map<String, String> = emptyMap()): JsonElement {
        val endpoint = stalkerEndpoint(source.url).newBuilder()
            .setQueryParameter("type", type).setQueryParameter("action", action).setQueryParameter("JsHttpRequest", "1-xml")
        token?.let { endpoint.setQueryParameter("token", it) }
        if (source.username.isNotBlank()) endpoint.setQueryParameter("login", source.username)
        if (source.password.isNotBlank()) endpoint.setQueryParameter("password", source.password)
        extra.forEach { (key, value) -> endpoint.setQueryParameter(key, value) }
        val response = http.getPortal(endpoint.build().toString(), stalkerStreamHeaders + stalkerCredentials(source, token), LIVE_TV_MAX_BYTES)
        return portalJson.parseToJsonElement(response.checkedText())
    }

    private suspend fun getJson(url: String, headers: Map<String, String>): JsonElement =
        portalJson.parseToJsonElement(getText(url, headers))

    private suspend fun getText(url: String, headers: Map<String, String>): String {
        currentCoroutineContext().ensureActive()
        return http.get(url, headers, LIVE_TV_MAX_BYTES).checkedText()
    }

    private fun LiveTvHttpResponse.checkedText(): String {
        if (statusCode !in 200..299) throw LiveTvException("Live TV request failed (HTTP ${statusCode}).")
        if (body.size > LIVE_TV_MAX_BYTES) throw LiveTvException("The Live TV response exceeds the size limit.")
        return text()
    }

    private suspend fun <T> safely(block: suspend () -> T): T = try {
        block()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (error: LiveTvException) {
        throw error
    } catch (_: Exception) {
        throw LiveTvException("The Live TV source returned an invalid response. Check its settings and try again.")
    }
}

private fun xtreamBase(address: String): HttpUrl {
    val url = address.trim().toHttpUrlOrNull() ?: throw LiveTvException("Enter a valid HTTP or HTTPS server address.")
    val path = url.pathSegments.takeWhile { it !in setOf("player_api.php", "get.php", "xmltv.php") }.filter(String::isNotBlank)
    return url.newBuilder().encodedPath("/").query(null).fragment(null).apply { path.forEach(::addPathSegment) }.build()
}

private fun stalkerEndpoint(address: String): HttpUrl {
    val url = address.trim().toHttpUrlOrNull() ?: throw LiveTvException("Enter a valid HTTP or HTTPS portal address.")
    val path = url.pathSegments.filter(String::isNotBlank).toMutableList()
    if (path.lastOrNull() == "c") path.removeAt(path.lastIndex)
    if (path.lastOrNull() !in setOf("portal.php", "load.php")) path += "portal.php"
    return url.newBuilder().encodedPath("/").fragment(null).apply { path.forEach(::addPathSegment) }.build()
}

private fun stalkerCredentials(source: LiveTvSource, token: String?): Map<String, String> {
    val endpoint = stalkerEndpoint(source.url)
    val path = endpoint.pathSegments.toMutableList().apply {
        if (lastOrNull() == "load.php") { removeAt(lastIndex); if (lastOrNull() == "server") removeAt(lastIndex) }
        else if (lastOrNull() == "portal.php") removeAt(lastIndex)
    }
    val referer = endpoint.newBuilder().encodedPath("/").query(null).apply { path.filter(String::isNotBlank).forEach(::addPathSegment); addPathSegment("c"); addPathSegment("") }.build().toString()
    return buildMap {
        put("Referer", referer)
        put("Cookie", "mac=${source.macAddress.trim().uppercase(Locale.ROOT)}; stb_lang=en; timezone=UTC")
        token?.let { put("Authorization", "Bearer $it") }
    }
}

private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotBlank)
private fun JsonElement.unwrap(): JsonElement = (this as? JsonObject)?.get("js") ?: this
private fun JsonElement.unwrapObject(): JsonObject = unwrap() as? JsonObject ?: throw LiveTvException("The portal returned an invalid response.")
private fun JsonElement.requireArray(): List<JsonElement> = when (this) {
    is JsonArray -> toList()
    is JsonObject -> (this["data"] as? JsonArray)?.toList() ?: throw LiveTvException("The service returned an invalid channel list.")
    else -> throw LiveTvException("The service returned an invalid channel list.")
}
private fun String.playableUrl(): String = trim().replaceFirst(Regex("^(?:ffmpeg|auto)\\s+", RegexOption.IGNORE_CASE), "").substringBefore(' ').trim('"', '\'')
private fun String.secondsToMillis(): Long? = toLongOrNull()?.takeIf { it in 0..Long.MAX_VALUE / 1000 }?.times(1000)
