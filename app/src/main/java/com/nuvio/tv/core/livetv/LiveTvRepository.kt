package com.nuvio.tv.core.livetv

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicLong

data class LiveTvState(
    val profileId: Int = 0,
    val storageVersion: Long = 0,
    val ready: Boolean = false,
    val settings: LiveTvSettings = LiveTvSettings(),
    val channels: List<LiveTvChannel> = emptyList(),
    val programs: Map<String, List<LiveTvProgram>> = emptyMap(),
    val refreshing: Boolean = false,
    val failedSourceIds: Set<String> = emptySet(),
    val skippedPlaylistEntries: Map<String, Int> = emptyMap(),
    val guideFailed: Boolean = false,
    val storageFailed: Boolean = false,
    val lastRefreshMillis: Long? = null,
    val refreshNeeded: Boolean = false,
    val guideCoverageEndMillis: Long? = null,
)

/** Profile transitions invalidate in-flight requests before reading any new profile data. */
class LiveTvRepository(
    profiles: Flow<Int>,
    private val store: LiveTvStorage,
    private val http: LiveTvHttp,
    private val readLocalFile: suspend (String) -> String,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private val mutableState = MutableStateFlow(LiveTvState())
    val state = mutableState.asStateFlow()
    private val portal = LiveTvPortalClient(http)
    private val generation = AtomicLong()
    private val edits = Mutex()
    private var refreshJob: Job? = null
    private class PreparedPlayback(val channelId: String, val streamUrl: String, val profileId: Int, val storageVersion: Long,
        val source: LiveTvSource, val authorization: PortalMediaAuthorization?)
    private class RefreshResult(val listing: LiveTvSourceResult?, val programs: Map<String, List<LiveTvProgram>>)
    @Volatile private var preparedPlayback: PreparedPlayback? = null

    init {
        scope.launch {
            combine(profiles.distinctUntilChanged(), store.resetVersion) { id, version -> id to version }
                .collectLatest { (id, version) ->
                val token = generation.incrementAndGet()
                preparedPlayback = null
                refreshJob?.cancel()
                mutableState.value = LiveTvState(profileId = id, storageVersion = version)
                try {
                    val settings = edits.withLock { store.read(id) }
                    if (store.resetVersion.value != version) return@collectLatest
                    val signature = liveTvSnapshotSignature(settings.sources, settings.epgSources)
                    val cached = try {
                        store.readSnapshot(id, signature, version, nowMillis())
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        null
                    }
                    currentCoroutineContext().ensureActive()
                    if (!current(token, id)) return@collectLatest
                    val enabledSources = settings.sources.filter { it.enabled }.map { it.id }.toSet()
                    val channels = orderLiveTvChannels(cached?.channels.orEmpty().filter { it.sourceId in enabledSources }, settings.orderedSources())
                    val channelIds = channels.map { it.id }.toSet()
                    mutableState.value = LiveTvState(profileId = id, storageVersion = version, ready = true,
                        settings = settings, channels = channels,
                        programs = cached?.programs.orEmpty().filterKeys { it in channelIds },
                        skippedPlaylistEntries = cached?.skippedPlaylistEntries.orEmpty().filterKeys { it in enabledSources },
                        lastRefreshMillis = cached?.lastSuccessfulRefreshMillis,
                        guideCoverageEndMillis = cached?.guideCoverageEndMillis,
                        refreshNeeded = enabledSources.isNotEmpty() && (channels.isEmpty() || !isFreshLiveTvSnapshot(cached, nowMillis())))
                    refreshIfStale()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // Do not overwrite a profile that could not be decrypted or decoded.
                    mutableState.value = LiveTvState(profileId = id, storageVersion = version, storageFailed = true)
                }
            }
        }
    }

    @Synchronized
    fun refreshIfStale() {
        val snapshot = state.value
        if (!snapshot.ready || snapshot.settings.sources.none { it.enabled } || refreshJob?.isActive == true) return
        val now = nowMillis()
        val lastRefresh = snapshot.lastRefreshMillis
        if (snapshot.channels.isEmpty() || snapshot.refreshNeeded || lastRefresh == null || lastRefresh > now ||
            now - lastRefresh >= LIVE_TV_SNAPSHOT_FRESH_MILLIS ||
            snapshot.guideCoverageEndMillis?.let { it <= now } == true) {
            refresh(snapshot.profileId, snapshot.storageVersion)
        }
    }

    @Synchronized
    fun refresh(profileId: Int = state.value.profileId, storageVersion: Long = state.value.storageVersion) {
        val snapshot = state.value
        if (!snapshot.ready || snapshot.profileId != profileId || snapshot.storageVersion != storageVersion ||
            snapshot.storageVersion != store.resetVersion.value) return
        val token = generation.incrementAndGet()
        refreshJob?.cancel()
        refreshJob = scope.launch {
            mutableState.update { if (current(token, snapshot.profileId)) it.copy(refreshing = true) else it }
            val channels = mutableListOf<LiveTvChannel>()
            val programs = mutableMapOf<String, List<LiveTvProgram>>()
            val guideOwners = linkedMapOf<String, MutableSet<String>>()
            val failures = mutableSetOf<String>()
            val guideRecoverySources = mutableSetOf<String>()
            var guideFailed = false
            val sources = snapshot.settings.sources.filter { it.enabled }
            val skipped = mutableMapOf<String, Int>()
            val results = try {
                // Two active sources let one stalled provider coexist with a healthy one on a small TV.
                val slots = Semaphore(2)
                coroutineScope {
                    sources.map { source ->
                        async {
                            slots.withPermit {
                                val result = try {
                                    if (source.type == LiveTvSourceType.M3U_FILE) parseM3uSource(readLocalFile(source.url), source.id, source.name)
                                    else portal.load(source)
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (_: Exception) {
                                    null
                                }
                                val sourceGuide = result?.guide?.let { matchEpgToChannels(it, result.channels) }.orEmpty()
                                publishSource(snapshot, token, source, result, sourceGuide)
                                RefreshResult(result?.copy(guide = null), sourceGuide)
                            }
                        }
                    }.awaitAll()
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                mutableState.update { if (current(token, snapshot.profileId)) it.copy(refreshing = false, refreshNeeded = true, storageFailed = true) else it }
                return@launch
            }
            if (!current(token, snapshot.profileId)) return@launch
            // Configured source order continues to determine guide precedence, regardless of response order.
            sources.zip(results).forEach { (source, loaded) ->
                val result = loaded.listing
                if (result != null && result.skippedEntries > 0) skipped[source.id] = result.skippedEntries
                if (result != null && result.channels.isNotEmpty()) {
                    if (result.guideFailed) {
                        guideFailed = true
                        guideRecoverySources += source.id
                    }
                    channels += result.channels
                    result.epgUrls.forEach { url -> guideOwners.getOrPut(url) { mutableSetOf() }.add(source.id) }
                    programs.putAll(loaded.programs)
                } else {
                    failures += source.id
                    guideRecoverySources += source.id
                    // Refresh failures retain this profile's previous working channels.
                    channels += snapshot.channels.filter { it.sourceId == source.id }
                }
            }
            val uniqueChannels = channels.distinctBy { it.id }
            val globalGuides = snapshot.settings.epgSources.filter { it.enabled }.mapTo(linkedSetOf()) { it.url }
            // Visit every guide the viewer enabled. Cap only unconfigured URLs advertised by
            // playlists, and stream one response at a time to keep TV memory bounded.
            val excessAdvertised = (guideOwners.keys - globalGuides).drop(16).toSet()
            val epgUrls = (guideOwners.keys + globalGuides) - excessAdvertised
            val now = nowMillis()
            val refreshContext = currentCoroutineContext()
            var recoverGlobalGuide = false
            fun markGuideFailure(url: String) {
                guideFailed = true
                if (url in globalGuides) recoverGlobalGuide = true else guideRecoverySources += guideOwners[url].orEmpty()
            }
            excessAdvertised.forEach(::markGuideFailure)
            epgUrls.forEach { url ->
                try {
                    val owners = guideOwners[url].orEmpty()
                    val guideChannels = if (url in globalGuides) uniqueChannels else uniqueChannels.filter { it.sourceId in owners }
                    val guide = http.readStream(url, maxBytes = LIVE_TV_EPG_MAX_BYTES) { stream ->
                        parseXmlTvStream(stream, channels = guideChannels,
                            windowStartMillis = now - 3 * 60 * 60 * 1000L, windowEndMillis = now + 48 * 60 * 60 * 1000L,
                            checkCancelled = { refreshContext.ensureActive() })
                    }
                    // Match and release each feed before fetching another, keeping TV memory bounded.
                    matchEpgToChannels(guide, guideChannels).forEach { (id, entries) ->
                        programs[id] = (programs[id].orEmpty() + entries)
                            .distinctBy { it.startMillis to it.title }.sortedBy { it.startMillis }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    markGuideFailure(url)
                }
            }
            if (guideFailed || failures.isNotEmpty()) {
                val oldest = now - 3 * 60 * 60 * 1000L
                for (channel in uniqueChannels) {
                    if (!recoverGlobalGuide && channel.sourceId !in guideRecoverySources) continue
                    val cached = snapshot.programs[channel.id] ?: continue
                    programs[channel.id] = retainMissingGuideCoverage(programs[channel.id].orEmpty(), cached, oldest)
                }
            }
            val completedAt = nowMillis()
            mutableState.update {
                if (current(token, snapshot.profileId)) it.copy(channels = orderLiveTvChannels(uniqueChannels, it.settings.orderedSources()), programs = programs, refreshing = false,
                    failedSourceIds = failures, skippedPlaylistEntries = skipped, guideFailed = guideFailed, storageFailed = false, lastRefreshMillis = completedAt,
                    guideCoverageEndMillis = programs.values.asSequence().flatten().maxOfOrNull { entry -> entry.endMillis },
                    refreshNeeded = failures.isNotEmpty() || guideFailed) else it
            }
            // A partial/failed refresh must never renew the age of retained old data.
            if (uniqueChannels.isNotEmpty() && failures.isEmpty() && !guideFailed && current(token, snapshot.profileId)) {
                try {
                    store.writeSnapshot(snapshot.profileId, LiveTvSnapshot(
                        configSignature = liveTvSnapshotSignature(snapshot.settings.sources, snapshot.settings.epgSources),
                        savedAtMillis = completedAt, channels = uniqueChannels, programs = programs,
                        lastSuccessfulRefreshMillis = completedAt, skippedPlaylistEntries = skipped,
                    ), snapshot.storageVersion) { current(token, snapshot.profileId) }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // Cache is optional: network data remains usable even when local storage is full.
                }
            }
        }
    }

    private suspend fun publishSource(snapshot: LiveTvState, token: Long, source: LiveTvSource, result: LiveTvSourceResult?,
        sourceGuide: Map<String, List<LiveTvProgram>>) = edits.withLock {
        if (!current(token, snapshot.profileId)) return@withLock
        val before = state.value
        val skipped = before.skippedPlaylistEntries.toMutableMap().apply {
            remove(source.id)
            if (result != null && result.skippedEntries > 0) put(source.id, result.skippedEntries)
        }
        if (result == null || result.channels.isEmpty()) {
            // Keep this source's previous working channels when its refresh fails.
            mutableState.update { if (current(token, snapshot.profileId)) it.copy(failedSourceIds = it.failedSourceIds + source.id, skippedPlaylistEntries = skipped) else it }
            return@withLock
        }
        val settings = before.settings
        val channels = before.channels.filterNot { it.sourceId == source.id } + result.channels.distinctBy { it.id }
        val channelIds = channels.mapTo(hashSetOf()) { it.id }
        val saved = settings.favorites + settings.recent
        val aliases = if (saved.isNotEmpty() && (source.type == LiveTvSourceType.M3U_URL || source.type == LiveTvSourceType.M3U_FILE)) {
            m3uBookmarkAliases(source.id, saved - channelIds, snapshot.channels.filter { it.sourceId == source.id }, result.channels)
        } else emptyMap()
        val migrated = if (aliases.isEmpty()) settings else settings.copy(
            favorites = settings.favorites.mapTo(linkedSetOf()) { aliases[it] ?: it },
            recent = settings.recent.map { aliases[it] ?: it }.distinct(),
        )
        if (migrated != settings) store.write(snapshot.profileId, migrated, snapshot.storageVersion)
        mutableState.update {
            if (current(token, snapshot.profileId)) it.copy(settings = migrated,
                channels = orderLiveTvChannels(channels, migrated.orderedSources()),
                failedSourceIds = it.failedSourceIds - source.id, skippedPlaylistEntries = skipped,
                programs = it.programs.filterKeys { id -> id in channelIds } + sourceGuide) else it
        }
    }

    suspend fun saveSource(source: LiveTvSource, profileId: Int, storageVersion: Long = state.value.storageVersion) {
        require(source.name.isNotBlank())
        validateLiveTvSource(source)
        if (edit(profileId, storageVersion) { settings ->
            // Editing connection fields must not undo a separate enable action from an open editor.
            val saved = source.copy(enabled = settings.sources.firstOrNull { it.id == source.id }?.enabled ?: source.enabled)
            settings.copy(sources = settings.sources.upsertAtExistingPosition(saved) { it.id })
        }) {
            refresh(profileId, storageVersion)
        }
    }

    suspend fun removeSource(id: String, profileId: Int, storageVersion: Long = state.value.storageVersion) {
        if (edit(profileId, storageVersion) { it.copy(sources = it.sources.filterNot { source -> source.id == id }, sourceOrder = it.sourceOrder - id) }) {
            refresh(profileId, storageVersion)
        }
    }

    suspend fun saveEpgSource(source: LiveTvEpgSource, profileId: Int, storageVersion: Long = state.value.storageVersion) {
        require(source.name.isNotBlank() && isLiveTvHttpUrl(source.url))
        if (edit(profileId, storageVersion) { settings ->
            val saved = source.copy(enabled = settings.epgSources.firstOrNull { it.id == source.id }?.enabled ?: source.enabled)
            settings.copy(epgSources = settings.epgSources.upsertAtExistingPosition(saved) { it.id })
        }) {
            refresh(profileId, storageVersion)
        }
    }

    suspend fun removeEpgSource(id: String, profileId: Int, storageVersion: Long = state.value.storageVersion) {
        if (edit(profileId, storageVersion) { it.copy(epgSources = it.epgSources.filterNot { source -> source.id == id }, epgOrder = it.epgOrder - id) }) {
            refresh(profileId, storageVersion)
        }
    }

    suspend fun setSourceEnabled(id: String, enabled: Boolean, profileId: Int, storageVersion: Long = state.value.storageVersion) =
        edit(profileId, storageVersion) { settings ->
            settings.copy(sources = settings.sources.map { if (it.id == id) it.copy(enabled = enabled) else it })
        }

    suspend fun setEpgEnabled(id: String, enabled: Boolean, profileId: Int, storageVersion: Long = state.value.storageVersion) =
        edit(profileId, storageVersion) { settings ->
            settings.copy(epgSources = settings.epgSources.map { if (it.id == id) it.copy(enabled = enabled) else it })
        }

    suspend fun moveSource(id: String, direction: Int, profileId: Int, storageVersion: Long = state.value.storageVersion) =
        edit(profileId, storageVersion) {
            val ordered = it.orderedSources()
            val moved = ordered.moveAdjacent(id, direction) { it.id }
            if (moved == ordered) it else it.copy(sourceOrder = moved.map { it.id })
        }

    suspend fun moveEpgSource(id: String, direction: Int, profileId: Int, storageVersion: Long = state.value.storageVersion) =
        edit(profileId, storageVersion) {
            val ordered = it.orderedEpgSources()
            val moved = ordered.moveAdjacent(id, direction) { it.id }
            if (moved == ordered) it else it.copy(epgOrder = moved.map { it.id })
        }

    suspend fun toggleFavorite(channelId: String, profileId: Int, storageVersion: Long = state.value.storageVersion) = edit(profileId, storageVersion) {
        it.copy(favorites = if (channelId in it.favorites) it.favorites - channelId else it.favorites + channelId)
    }

    suspend fun preparePlayback(channel: LiveTvChannel, profileId: Int, storageVersion: Long = state.value.storageVersion): LiveTvChannel {
        val snapshot = state.value
        check(snapshot.ready && snapshot.profileId == profileId && snapshot.storageVersion == storageVersion && storageVersion == store.resetVersion.value)
        check(channel in snapshot.channels)
        val source = snapshot.settings.sources.first { it.id == channel.sourceId && it.enabled }
        var authorization: PortalMediaAuthorization? = null
        val prepared = portal.prepare(channel, source) { authorization = it }
        check(state.value.profileId == profileId && snapshot.storageVersion == store.resetVersion.value && channel in state.value.channels &&
            state.value.settings.sources.any { it == source && it.enabled })
        preparedPlayback = PreparedPlayback(channel.id, prepared.streamUrl, profileId, storageVersion, source, authorization)
        return prepared
    }

    /** Bind the first confirmed playback signal to the channel and profile that launched this player. */
    internal fun onPlaybackStarted(profileId: Int, channelId: String, streamUrl: String): (() -> Unit)? {
        val prepared = preparedPlayback ?: return null
        if (prepared.profileId != profileId || prepared.channelId != channelId || prepared.streamUrl != streamUrl) return null
        return {
            scope.launch {
                try {
                    edit(profileId, prepared.storageVersion) { settings ->
                        if (preparedPlayback !== prepared || !isPlaybackCurrent(channelId, profileId, prepared.storageVersion, prepared.source)) settings
                        else settings.copy(recent = (listOf(channelId) + settings.recent).distinct().take(30))
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (preparedPlayback === prepared && isPlaybackCurrent(channelId, profileId, prepared.storageVersion, prepared.source)) {
                        mutableState.update { it.copy(storageFailed = true) }
                    }
                }
            }
            Unit
        }
    }

    internal fun portalMediaClient(profileId: Int, channelId: String, streamUrl: String): okhttp3.OkHttpClient? {
        val playback = preparedPlayback ?: return null
        if (playback.profileId != profileId || playback.channelId != channelId || playback.streamUrl != streamUrl) return null
        return playback.authorization?.client {
            val current = state.value
            preparedPlayback === playback && current.profileId == profileId && current.storageVersion == playback.storageVersion &&
                store.resetVersion.value == playback.storageVersion && playback.source in current.settings.sources
        }
    }

    fun isPlaybackCurrent(channelId: String, profileId: Int, storageVersion: Long, source: LiveTvSource): Boolean {
        val current = state.value
        return current.ready && current.profileId == profileId && current.storageVersion == storageVersion &&
            storageVersion == store.resetVersion.value && current.channels.any { it.id == channelId } &&
            current.settings.sources.any { it == source && it.enabled }
    }

    private suspend fun edit(profileId: Int, storageVersion: Long, transform: (LiveTvSettings) -> LiveTvSettings) = edits.withLock {
        val before = state.value
        check(before.ready && before.profileId == profileId && before.storageVersion == storageVersion && storageVersion == store.resetVersion.value)
        val updated = transform(before.settings)
        if (updated == before.settings) return@withLock false
        store.write(profileId, updated, before.storageVersion)
        val guideChanged = before.settings.epgSources != updated.epgSources
        val sourcesChanged = before.settings.sources != updated.sources
        val configChanged = guideChanged || sourcesChanged
        if (configChanged) {
            // Invalidate before publishing the new configuration: an old completion can run
            // immediately when StateFlow collectors observe it, before refresh() is called.
            generation.incrementAndGet()
            refreshJob?.cancel()
            if (preparedPlayback?.source !in updated.sources) preparedPlayback = null
        }
        val retainedSources = updated.sources.filter { it.enabled && it in before.settings.sources }.map { it.id }.toSet()
        mutableState.update { current ->
            if (current.profileId == profileId && before.storageVersion == store.resetVersion.value) {
                val channels = if (sourcesChanged || before.settings.sourceOrder != updated.sourceOrder)
                    orderLiveTvChannels(current.channels.filter { it.sourceId in retainedSources }, updated.orderedSources())
                    else current.channels
                val channelIds = channels.map { it.id }.toSet()
                current.copy(settings = updated, channels = channels,
                    programs = if (guideChanged) emptyMap() else if (sourcesChanged) current.programs.filterKeys { it in channelIds } else current.programs,
                    failedSourceIds = current.failedSourceIds.intersect(retainedSources),
                    skippedPlaylistEntries = current.skippedPlaylistEntries.filterKeys { it in retainedSources },
                    guideFailed = if (guideChanged) false else current.guideFailed,
                    refreshing = if (configChanged) false else current.refreshing,
                    refreshNeeded = current.refreshNeeded || configChanged)
            } else current
        }
        true
    }

    private fun current(token: Long, profileId: Int) =
        generation.get() == token && state.value.profileId == profileId && state.value.storageVersion == store.resetVersion.value
}

private fun <T> List<T>.upsertAtExistingPosition(value: T, id: (T) -> String): List<T> =
    if (any { id(it) == id(value) }) map { if (id(it) == id(value)) value else it } else this + value

private fun <T> List<T>.moveAdjacent(valueId: String, direction: Int, id: (T) -> String): List<T> {
    require(direction == -1 || direction == 1)
    val from = indexOfFirst { id(it) == valueId }
    val to = from + direction
    if (from < 0 || to !in indices) return this
    return toMutableList().apply { add(to, removeAt(from)) }
}

private fun orderLiveTvChannels(channels: List<LiveTvChannel>, sources: List<LiveTvSource>): List<LiveTvChannel> {
    val order = sources.mapIndexed { index, source -> source.id to index }.toMap()
    return channels.sortedBy { order[it.sourceId] ?: Int.MAX_VALUE }
}

internal fun isLiveTvHttpUrl(value: String): Boolean = runCatching {
    val uri = java.net.URI(value.trim())
    (uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) && !uri.host.isNullOrBlank()
}.getOrDefault(false)

internal fun validateLiveTvSource(source: LiveTvSource) {
    require(if (source.type == LiveTvSourceType.M3U_FILE) source.url.startsWith("content://") else isLiveTvHttpUrl(source.url))
    if (source.type == LiveTvSourceType.XTREAM) require(source.username.isNotBlank() && source.password.isNotBlank())
    if (source.type == LiveTvSourceType.STALKER) require(Regex("(?i)[0-9a-f]{2}(:[0-9a-f]{2}){5}").matches(source.macAddress.trim()))
}
