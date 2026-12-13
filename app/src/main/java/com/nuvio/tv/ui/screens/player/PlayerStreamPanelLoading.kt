package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.streams.StreamBadgeUpdates
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.player.StreamAutoPlaySelector
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamDebridCacheState
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.ui.components.SourceChipItem
import com.nuvio.tv.ui.components.SourceChipStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private fun Stream.isReadyForDebridPreparation(): Boolean =
    getStreamUrl().isNullOrBlank() &&
        (isDirectDebrid() || (needsLocalDebridResolve() && debridCacheStatus?.state == StreamDebridCacheState.CACHED))

internal fun PlayerRuntimeController.buildSourceRequestKey(type: String, videoId: String, season: Int?, episode: Int?): String {
    return "$type|$videoId|${season ?: -1}|${episode ?: -1}"
}

internal data class SourceStreamsRequest(
    val type: String,
    val videoId: String,
    val season: Int?,
    val episode: Int?
)

internal fun PlayerRuntimeController.currentSourceStreamsRequest(): SourceStreamsRequest? =
    if (contentType in listOf("series", "tv") && currentSeason != null && currentEpisode != null) {
        SourceStreamsRequest(
            type = contentType ?: return null,
            videoId = currentVideoId ?: contentId ?: return null,
            season = currentSeason,
            episode = currentEpisode
        )
    } else {
        SourceStreamsRequest(
            type = contentType ?: "movie",
            videoId = contentId ?: return null,
            season = null,
            episode = null
        )
    }

internal fun PlayerRuntimeController.loadSourceStreams(forceRefresh: Boolean) {
    val request = currentSourceStreamsRequest() ?: return
    val type = request.type
    val vid = request.videoId
    val seasonArg = request.season
    val episodeArg = request.episode

    val requestKey = buildSourceRequestKey(type = type, videoId = vid, season = seasonArg, episode = episodeArg)
    val state = _uiState.value
    val hasCachedPayload = state.sourceAllStreams.isNotEmpty() || state.sourceStreamsError != null

    val fetch = sourcePanelSession.start(requestKey, forceRefresh, hasCachedPayload) ?: return
    streamRepository.setLocalPluginSearchPaused(false)
    val completeCache = fetch.mode == StreamPanelLoad.CACHED
    val isResume = fetch.mode == StreamPanelLoad.RESUME
    _uiState.update { state ->
        val clear = fetch.mode == StreamPanelLoad.FRESH
        fetch.begin(state, clear).copy(
            isLoadingSourceStreams = !completeCache,
            sourceStreamsError = if (completeCache) state.sourceStreamsError else null,
            sourceAvailableAddons = if (clear) emptyList() else state.sourceAvailableAddons,
            sourceChips = if (clear) emptyList() else state.sourceChips
        )
    }
    fetch.launchCollector {
        val installedAddons = streamAddonsFor(vid)
        val installedAddonOrder = installedAddons.map { it.displayName }
        val installedAddonNames = installedAddonOrder.toSet()
        if (completeCache) {
            decorateStreamResults(fetch, state.sourceResults.originals, seasonArg, episodeArg, installedAddonNames)
            return@launchCollector
        }
        val preferredServerNames = serverStreams.preferredSourceNames(type, vid)

        // On resume, skip chip reset — keep existing chip statuses
        if (!isResume) {
            val chips = sourceChipsForFetchStart(type, vid, installedAddons)
            fetch.update(_uiState) { it.copy(sourceChips = chips) }
        }

        streamRepository.getStreamsFromAllAddons(
            type = type,
            videoId = vid,
            season = seasonArg,
            episode = episodeArg,
            forceRefresh = forceRefresh,
            priorityBingeGroup = currentStreamBingeGroup
        ).collect { result ->
            when (result) {
                is NetworkResult.Success -> {
                    val addonStreams = StreamAutoPlaySelector.orderAddonStreams(result.data, installedAddonOrder, preferredServerNames)
                    val allStreams = addonStreams.flatMap { it.streams }
                    val availableAddons = addonStreams.map { it.addonName }
                    fetch.update(_uiState) { current ->
                        val mergedAvailableAddons = if (isResume) (current.sourceAvailableAddons + availableAddons).distinct() else availableAddons
                        current.copy(
                            isLoadingSourceStreams = true,
                            sourceResults = current.sourceResults.receive(allStreams, resume = isResume),
                            sourceAvailableAddons = mergedAvailableAddons,
                            sourceChips = mergeSourceChipStatuses(
                                existing = current.sourceChips,
                                succeededNames = addonStreams.map { group -> group.addonName }
                            ),
                            sourceStreamsError = null
                        )
                    }
                    decorateStreamResults(fetch, allStreams, seasonArg, episodeArg, installedAddonNames)
                }

                is NetworkResult.Error -> {
                    fetch.update(_uiState) {
                        it.copy(
                            isLoadingSourceStreams = false,
                            sourceStreamsError = result.message
                        )
                    }
                }

                NetworkResult.Loading -> {
                    fetch.update(_uiState) { it.copy(isLoadingSourceStreams = true) }
                }
            }
        }
        if (!sourcePanelSession.complete(fetch)) return@launchCollector
        fetch.update(_uiState) { it.copy(isLoadingSourceStreams = false) }
        markRemainingChipsAsError(fetch)
    }
}

internal fun PlayerRuntimeController.filterSourceStreamsByAddon(addonName: String?) {
    _uiState.update { it.copy(sourceResults = it.sourceResults.selectAddon(addonName)) }
}

internal fun PlayerRuntimeController.expandSourceFilteredStreamsIfNeeded() {
    _uiState.update { it.copy(sourceResults = it.sourceResults.nextPage()) }
}

internal fun PlayerRuntimeController.filterEpisodeStreamsByAddon(addonName: String?) {
    _uiState.update { it.copy(episodeResults = it.episodeResults.selectAddon(addonName)) }
}

private suspend fun PlayerRuntimeController.sourceChipsForFetchStart(
    type: String,
    videoId: String,
    installedAddons: List<com.nuvio.tv.domain.model.Addon>
): List<SourceChipItem> {
    val addonNames = installedAddons
        .filter { it.supportsStreamResourceForChip(type, videoId) }
        .map { it.displayName }

    val pluginNames = try {
        if (!serverStreams.isNativeRequest(videoId) && pluginManager.pluginsEnabled.first()) {
            val mediaType = when (type.lowercase()) {
                "series", "tv", "show" -> "tv"
                else -> type.lowercase()
            }
            val groupByRepository = pluginManager.groupStreamsByRepository.first()
            val scrapers = pluginManager.enabledScrapers.first()
                .filter { it.supportsType(mediaType) }
            if (groupByRepository) {
                val repositoriesById = pluginManager.repositories.first().associateBy { it.id }
                scrapers
                    .map { scraper ->
                        repositoriesById[scraper.repositoryId]?.name?.takeIf { it.isNotBlank() } ?: scraper.name
                    }
                    .distinct()
            } else {
                scrapers
                    .map { it.name }
                    .distinct()
            }
        } else {
            emptyList()
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        emptyList()
    }

    val ordered = (serverSourceNames(type, videoId) + addonNames + pluginNames).distinct()
    return ordered.map { SourceChipItem(it, SourceChipStatus.LOADING) }
}

private fun PlayerRuntimeController.mergeSourceChipStatuses(
    existing: List<SourceChipItem>,
    succeededNames: List<String>
): List<SourceChipItem> {
    if (succeededNames.isEmpty()) return existing
    if (existing.isEmpty()) {
        return succeededNames.distinct().map { SourceChipItem(it, SourceChipStatus.SUCCESS) }
    }

    val successSet = succeededNames.toSet()
    val updated = existing.map { chip ->
        if (chip.name in successSet) chip.copy(status = SourceChipStatus.SUCCESS) else chip
    }.toMutableList()

    val known = updated.map { it.name }.toSet()
    succeededNames.forEach { name ->
        if (name !in known) updated += SourceChipItem(name, SourceChipStatus.SUCCESS)
    }
    return updated
}

private fun PlayerRuntimeController.markRemainingChipsAsError(fetch: PlayerStreamFetch) {
    if (fetch.chips(_uiState.value).none { it.status == SourceChipStatus.LOADING }) return
    fetch.update(_uiState) { state ->
        fetch.withChips(state, fetch.chips(state).map { chip ->
            if (chip.status == SourceChipStatus.LOADING) chip.copy(status = SourceChipStatus.ERROR) else chip
        })
    }
    fetch.scope.launch {
        delay(1600L)
        fetch.update(_uiState) { state ->
            fetch.withChips(state, fetch.chips(state).filterNot { it.status == SourceChipStatus.ERROR })
        }
    }
}

private fun com.nuvio.tv.domain.model.Addon.supportsStreamResourceForChip(type: String, videoId: String): Boolean {
    return resources.any { resource ->
        resource.name == "stream" &&
            (resource.types.isEmpty() || resource.types.any { it.equals(type, ignoreCase = true) }) &&
            run {
                val prefixes = resource.idPrefixes?.takeIf { it.isNotEmpty() }
                    ?: idPrefixes.takeIf { it.isNotEmpty() }
                prefixes == null || prefixes.any { prefix -> videoId.startsWith(prefix) }
            }
    }
}

// The launch stream's filename belongs to that stream only, so a newly selected stream without a
// filename hint falls back to its own url rather than inheriting it.

internal fun PlayerRuntimeController.loadStreamsForEpisode(video: Video) {
    loadStreamsForEpisode(video = video, forceRefresh = false, manualSelection = false)
}

internal fun PlayerRuntimeController.buildEpisodeRequestKey(type: String, video: Video): String {
    return "$type|${video.id}|${video.season ?: -1}|${video.episode ?: -1}"
}

internal fun PlayerRuntimeController.loadStreamsForEpisode(video: Video, forceRefresh: Boolean) {
    loadStreamsForEpisode(video, forceRefresh, manualSelection = true)
}

internal fun PlayerRuntimeController.loadStreamsForEpisode(
    video: Video,
    forceRefresh: Boolean,
    manualSelection: Boolean,
    countAsAutoPlay: Boolean = true
) {
    val type = contentType
    if (type.isNullOrBlank()) {
        _uiState.update { it.copy(episodeStreamsError = context.getString(com.nuvio.tv.R.string.player_stream_error_missing_content_type)) }
        return
    }

    val requestKey = buildEpisodeRequestKey(type = type, video = video)
    episodeStreamResolution.cancel()
    val stateBeforeFetch = _uiState.value
    val hasPayload = stateBeforeFetch.episodeAllStreams.isNotEmpty() || stateBeforeFetch.episodeStreamsError != null
    val fetch = episodePanelSession.start(requestKey, forceRefresh, hasPayload) ?: return
    streamRepository.setLocalPluginSearchPaused(false)
    val clear = fetch.mode == StreamPanelLoad.FRESH
    _uiState.update { fetch.begin(it, clear = clear) }
    fetch.launchCollector {
        val playerSettings = when {
            manualSelection -> null
            hasObservedPlayerSettings -> currentPlayerSettingsForReport
            else -> playerSettingsDataStore.playerSettings.first()
        }
        val autoPlaySettings = playerSettings?.takeIf { it.streamAutoPlayMode != StreamAutoPlayMode.MANUAL }
        val state = _uiState.value
        if (fetch.mode == StreamPanelLoad.CACHED) {
            val installed = streamAddonsFor(video.id).mapTo(mutableSetOf()) { it.displayName }
            decorateStreamResults(fetch, state.episodeResults.originals, video.season, video.episode, installed)
            if (autoPlaySettings != null) {
                val selectedStream = selectEpisodeAutoPlayStream(
                    video = video,
                    settings = autoPlaySettings,
                    streams = state.episodeAllStreams
                )
                if (!fetch.scope.isActive) return@launchCollector
                if (selectedStream != null) {
                    switchToEpisodeStream(
                        stream = selectedStream,
                        targetVideo = video,
                        isAutoPlay = countAsAutoPlay
                    )
                    return@launchCollector
                }
            }
            fetch.update(_uiState) {
                it.copy(
                    showEpisodeStreams = true,
                    isLoadingEpisodeStreams = false,
                    episodeStreamsVideo = video
                )
            }
            return@launchCollector
        }

        if (!fetch.scope.isActive) return@launchCollector
        fetch.update(_uiState) {
            it.copy(
                showEpisodeStreams = autoPlaySettings == null,
                isLoadingEpisodeStreams = true,
                episodeStreamsError = null,
                episodeAvailableAddons = if (clear) emptyList() else it.episodeAvailableAddons,
                episodeSourceChips = if (clear) emptyList() else it.episodeSourceChips,
                episodeStreamsVideo = video
            )
        }

        val installedAddons = streamAddonsFor(video.id)
        val installedAddonOrder = installedAddons.map { it.displayName }
        val installedAddonNames = installedAddonOrder.toSet()
        val preferredServerNames = serverStreams.preferredSourceNames(type, video.id)

        // The episode list and the fallback picker search every source. Plugin-only
        // continuation stays on automatic next-episode playback and prefetch.
        val chips = sourceChipsForFetchStart(type, video.id, installedAddons)
        fetch.update(_uiState) { it.copy(episodeSourceChips = chips) }

        streamRepository.getStreamsFromAllAddons(
            type = type,
            videoId = video.id,
            season = video.season,
            episode = video.episode,
            forceRefresh = forceRefresh,
            priorityBingeGroup = currentStreamBingeGroup
        ).collect { result ->
            when (result) {
                is NetworkResult.Success -> {
                    val addonStreams = StreamAutoPlaySelector.orderAddonStreams(result.data, installedAddonOrder, preferredServerNames)
                    val allStreams = addonStreams.flatMap { it.streams }
                    val availableAddons = addonStreams.map { it.addonName }
                    fetch.update(_uiState) {
                        it.copy(
                            isLoadingEpisodeStreams = false,
                            episodeResults = it.episodeResults.receive(allStreams, resume = false),
                            episodeAvailableAddons = availableAddons,
                            episodeSourceChips = mergeSourceChipStatuses(
                                existing = it.episodeSourceChips,
                                succeededNames = addonStreams.map { group -> group.addonName }
                            ),
                            episodeStreamsError = null
                        )
                    }
                    decorateStreamResults(fetch, allStreams, video.season, video.episode, installedAddonNames)
                }

                is NetworkResult.Error -> {
                    fetch.update(_uiState) {
                        it.copy(
                            isLoadingEpisodeStreams = false,
                            episodeStreamsError = result.message
                        )
                    }
                }

                NetworkResult.Loading -> {
                    fetch.update(_uiState) { it.copy(isLoadingEpisodeStreams = true) }
                }
            }
        }
        if (!episodePanelSession.complete(fetch)) return@launchCollector
        markRemainingChipsAsError(fetch)
        if (autoPlaySettings != null) {
            val selectedStream = selectEpisodeAutoPlayStream(
                video = video,
                settings = autoPlaySettings,
                streams = _uiState.value.episodeAllStreams
            )
            if (!fetch.scope.isActive) return@launchCollector
            if (selectedStream != null) {
                switchToEpisodeStream(
                    stream = selectedStream,
                    targetVideo = video,
                    isAutoPlay = countAsAutoPlay
                )
            } else {
                fetch.update(_uiState) {
                    it.copy(
                        showEpisodeStreams = true,
                        isLoadingEpisodeStreams = false
                    )
                }
            }
        }
    }
}

private suspend fun PlayerRuntimeController.selectEpisodeAutoPlayStream(
    video: Video,
    settings: PlayerSettings,
    streams: List<Stream>
): Stream? {
    val installedAddonNames = streamAddonsFor(video.id).map { it.displayName }.toSet()
    return StreamAutoPlaySelector.selectAutoPlayStream(
        streams = streams,
        mode = settings.streamAutoPlayMode,
        regexPattern = settings.streamAutoPlayRegex,
        source = settings.streamAutoPlaySource,
        installedAddonNames = installedAddonNames,
        selectedAddons = settings.streamAutoPlaySelectedAddons,
        selectedPlugins = settings.streamAutoPlaySelectedPlugins
    )
}

/** Each fetch schedules new deliveries once. Decorations stay scoped to its media and can arrive in any order. */
private fun PlayerRuntimeController.decorateStreamResults(
    fetch: PlayerStreamFetch,
    streams: List<Stream>,
    season: Int?,
    episode: Int?,
    installedAddonNames: Set<String>
) {
    val newRows = fetch.newBadgeInputs(streams)
    if (newRows.isNotEmpty()) fetch.scope.launch(kotlinx.coroutines.Dispatchers.Default) {
        if (!streamBadgePresentation.hasActiveFilters()) return@launch
        for (chunk in newRows.chunked(5)) {
            val group = AddonStreams(addonName = "", addonLogo = null, streams = chunk)
            val decorated = streamBadgePresentation.apply(listOf(group)).firstOrNull()?.streams ?: chunk
            val changes = StreamBadgeUpdates.fromMatches(chunk, decorated)
            fetch.updateResults(_uiState) { it.applyBadges(changes) }
        }
    }
    if (fetch.preparationStarted) return
    val candidates = fetch.results(_uiState.value).streams
    if (candidates.none { it.isReadyForDebridPreparation() }) return
    fetch.preparationStarted = true
    fetch.scope.launch(kotlinx.coroutines.Dispatchers.Default) {
        directDebridStreamPreparer.prepare(
            streams = candidates,
            season = season,
            episode = episode,
            playerSettings = playerSettingsDataStore.playerSettings.first(),
            installedAddonNames = installedAddonNames
        ) { original, prepared ->
            fetch.updateResults(_uiState) { it.prepared(original, prepared) }
        }
    }
}
