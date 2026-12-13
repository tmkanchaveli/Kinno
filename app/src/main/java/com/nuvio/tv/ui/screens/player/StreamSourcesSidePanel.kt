@file:OptIn(
    androidx.tv.material3.ExperimentalTvMaterial3Api::class,
    androidx.compose.ui.ExperimentalComposeUiApi::class
)

package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.ui.screens.stream.streamPickerContextTitles
import com.nuvio.tv.ui.screens.stream.streamProviderHeader
import com.nuvio.tv.ui.screens.stream.isMatchingPickerBackup
import com.nuvio.tv.ui.screens.stream.pickerProviderLine
import com.nuvio.tv.ui.screens.stream.pickerQualityBadges
import com.nuvio.tv.ui.screens.stream.pickerVariantLabels

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch as coroutineLaunch
import kotlinx.coroutines.flow.first
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import android.view.KeyEvent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.ui.components.LoadingIndicator
import com.nuvio.tv.ui.components.SourceChipStatus
import com.nuvio.tv.ui.theme.NuvioTheme
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import com.nuvio.tv.ui.util.localizeEpisodeTitle
import androidx.compose.ui.platform.LocalContext

@Composable
internal fun StreamSourcesSidePanel(
    uiState: PlayerUiState,
    currentFilename: String?,
    streamsFocusRequester: FocusRequester,
    onClose: () -> Unit,
    onReload: () -> Unit,
    onAddonFilterSelected: (String?) -> Unit,
    onStreamSelected: (Stream) -> Unit,
    currentRequestHeaders: Map<String, String>? = null,
    currentResponseHeaders: Map<String, String>? = null,
    onExpandStreams: () -> Unit = {},
    focusAlternateSource: Boolean = false,
    modifier: Modifier = Modifier
) {
    val isRtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val streamListState = rememberLazyListState()
    var userMovedFromFirstResult by remember { mutableStateOf(false) }
    var firstResultFocusAssigned by remember { mutableStateOf(false) }
    var firstStreamFocusRequestId by remember { mutableStateOf(0) }
    var listHasFocus by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var focusJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val closeButtonFocusRequester = remember { FocusRequester() }

    val orderedAddonNames = remember(uiState.sourceAvailableAddons, uiState.sourceChips) {
        buildList {
            addAll(uiState.sourceAvailableAddons)
            uiState.sourceChips.forEach { if (it.name !in this) add(it.name) }
        }
    }
    val refreshFocusRequester = remember { FocusRequester() }
    val allFocusRequester = remember { FocusRequester() }
    val addonFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    val chipFocusRequesters = remember(orderedAddonNames) {
        // Remove stale entries for addons that no longer exist
        addonFocusRequesters.keys.retainAll(orderedAddonNames.toSet())
        buildList {
            add(refreshFocusRequester)
            add(allFocusRequester)
            orderedAddonNames.forEach { addon ->
                add(addonFocusRequesters.getOrPut(addon) { FocusRequester() })
            }
        }
    }

    val choices = remember(uiState.sourceResults) { uiState.sourceResults.pickerChoices() }
    val streams = remember(choices) { choices.map(PlayerStreamChoice::stream) }
    val streamKeys = remember(choices) { choices.map(PlayerStreamChoice::key) }
    val currentStreamIndex = findCurrentStreamIndex(
        streams = streams,
        currentStreamInfoHash = uiState.currentStreamInfoHash,
        currentStreamFileIdx = uiState.currentStreamFileIdx,
        currentStreamAddonName = uiState.currentStreamAddonName,
        currentStreamUrl = uiState.currentStreamUrl,
        currentStreamName = uiState.currentStreamName,
        currentStreamDescription = uiState.currentStreamDescription,
        currentFilename = currentFilename,
        currentRequestHeaders = currentRequestHeaders,
        currentResponseHeaders = currentResponseHeaders
    )
    val initialFocusIndex = remember(focusAlternateSource, streams, currentStreamIndex, uiState.currentStreamUrl) {
        if (focusAlternateSource) alternateSourceFocusIndex(streams, currentStreamIndex, uiState.currentStreamUrl)
        else currentStreamIndex.coerceAtLeast(0)
    }
    val initialFocusKey = streamKeys.getOrNull(initialFocusIndex)
    val streamFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    streamKeys.forEach { key ->
        streamFocusRequesters.getOrPut(key) { FocusRequester() }
    }
    var initialCardHasFocus by remember(initialFocusKey) { mutableStateOf(false) }

    var focusedStreamKey by remember { mutableStateOf<String?>(null) }
    var closeButtonHasFocus by remember { mutableStateOf(false) }
    var chipsHasFocus by remember { mutableStateOf(false) }

    LaunchedEffect(streamKeys, focusedStreamKey, userMovedFromFirstResult) {
        if (!userMovedFromFirstResult) return@LaunchedEffect
        val key = focusedStreamKey ?: return@LaunchedEffect
        val newIndex = streamKeys.indexOf(key)
        if (newIndex < 0) return@LaunchedEffect
        val firstVisible = streamListState.firstVisibleItemIndex
        val lastVisible = streamListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: firstVisible
        if (newIndex < firstVisible || newIndex > lastVisible) {
            streamListState.scrollToItem(newIndex)
        }
        if (closeButtonHasFocus || chipsHasFocus) return@LaunchedEffect
        val requester = if (key == initialFocusKey) {
            streamsFocusRequester
        } else {
            streamFocusRequesters[key]
        }
        if (requester != null) {
            withFrameNanos { }
            runCatching { requester.requestFocus() }
        }
    }

    // Keep focus inside the panel while waiting for the first source result.
    LaunchedEffect(initialFocusKey) {
        if (initialFocusKey != null) return@LaunchedEffect
        withFrameNanos { }
        val hasAddonChips = orderedAddonNames.isNotEmpty() ||
            uiState.sourceAvailableAddons.isNotEmpty() || uiState.sourceChips.isNotEmpty()
        runCatching {
            if (hasAddonChips) allFocusRequester.requestFocus()
            else closeButtonFocusRequester.requestFocus()
        }
    }

    // Focus the first result as soon as one is available, unless the user has moved elsewhere.
    LaunchedEffect(uiState.isLoadingSourceStreams, initialFocusKey, userMovedFromFirstResult, firstResultFocusAssigned) {
        if (initialFocusKey != null &&
            !userMovedFromFirstResult && !firstResultFocusAssigned
        ) {
            firstResultFocusAssigned = true
            firstStreamFocusRequestId += 1
        }
    }

    // When on "All" tab and new results arrive above the focused stream, move focus to the new first item.
    var trackedFirstStreamKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(initialFocusKey, uiState.sourceSelectedAddonFilter, listHasFocus) {
        if (uiState.sourceSelectedAddonFilter != null) {
            trackedFirstStreamKey = initialFocusKey
            return@LaunchedEffect
        }
        if (initialFocusKey != null && trackedFirstStreamKey != null &&
            initialFocusKey != trackedFirstStreamKey &&
            listHasFocus && !userMovedFromFirstResult
        ) {
            firstStreamFocusRequestId += 1
        }
        trackedFirstStreamKey = initialFocusKey
    }

    LaunchedEffect(firstStreamFocusRequestId, initialFocusKey, userMovedFromFirstResult) {
        val requestedKey = initialFocusKey
        if (firstStreamFocusRequestId <= 0 || requestedKey == null || userMovedFromFirstResult) {
            return@LaunchedEffect
        }
        streamListState.scrollToItem(initialFocusIndex)
        snapshotFlow {
            streamListState.layoutInfo.visibleItemsInfo.any { it.index == initialFocusIndex }
        }.first { it }
        withFrameNanos { }
        if (!initialCardHasFocus) runCatching { streamsFocusRequester.requestFocus() }
    }

    val chipListState = rememberLazyListState()
    fun requestChipFocus(index: Int) {
        if (index !in chipFocusRequesters.indices) return
        userMovedFromFirstResult = true
        focusJob?.cancel()
        focusJob = scope.coroutineLaunch {
            withFrameNanos { }
            chipListState.focusChip(index, chipFocusRequesters)
        }
    }

    // Called when navigating tabs horizontally from within the stream list
    fun onAddonFilterSelectedGuarded(addon: String?) {
        userMovedFromFirstResult = true
        val targetRequester = if (addon == null) {
            chipFocusRequesters.getOrNull(1)
        } else {
            addonFocusRequesters[addon]
        }
        focusJob?.cancel()
        // Focus the chip before the results change: once the focused card is gone,
        // Compose would otherwise park focus on another chip first.
        focusJob = scope.coroutineLaunch(start = CoroutineStart.UNDISPATCHED) {
            chipListState.focusChip(chipFocusRequesters.indexOf(targetRequester), chipFocusRequesters)
        }
        onAddonFilterSelected(addon)
    }

    // Reset scroll position to top when addon filter changes
    LaunchedEffect(uiState.sourceSelectedAddonFilter) {
        streamListState.scrollToItem(0)
    }

    Box(
        modifier = modifier
            .fillMaxHeight()
            .width(520.dp)
            .clip(RoundedCornerShape(topStart = NuvioTheme.spacing.lg, bottomStart = NuvioTheme.spacing.lg))
            .background(NuvioTheme.colors.BackgroundElevated)
    ) {
        Column(modifier = Modifier.padding(NuvioTheme.spacing.xl)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.sources_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = NuvioTheme.colors.TextPrimary
                )

                DialogButton(
                    text = stringResource(R.string.sources_close),
                    onClick = onClose,
                    isPrimary = false,
                    modifier = Modifier
                        .focusRequester(closeButtonFocusRequester)
                        .onFocusChanged { closeButtonHasFocus = it.isFocused }
                        .onKeyEvent { event ->
                            if (event.nativeKeyEvent.action == KeyEvent.ACTION_DOWN &&
                                event.key == Key.DirectionDown
                            ) {
                                val activeIdx = if (uiState.sourceSelectedAddonFilter == null) 1
                                    else (orderedAddonNames.indexOf(uiState.sourceSelectedAddonFilter) + 2).coerceAtLeast(1)
                                requestChipFocus(activeIdx)
                                true
                            } else false
                        }
                )
            }

            Spacer(modifier = Modifier.height(NuvioTheme.spacing.xs))

            // Current content info
            val context = LocalContext.current
            val seasonEpisodeCode = if (uiState.currentSeason != null && uiState.currentEpisode != null) {
                stringResource(
                    R.string.season_episode_format,
                    uiState.currentSeason,
                    uiState.currentEpisode
                )
            } else {
                null
            }
            val localizedEpisodeTitle = uiState.currentEpisodeTitle
                ?.takeIf { it.isNotBlank() }
                ?.localizeEpisodeTitle(context)
            val contentInfoText = when {
                seasonEpisodeCode != null && localizedEpisodeTitle != null -> "$seasonEpisodeCode • $localizedEpisodeTitle"
                seasonEpisodeCode != null -> seasonEpisodeCode
                else -> uiState.title
            }
            Text(
                text = contentInfoText,
                style = MaterialTheme.typography.bodyLarge,
                color = NuvioTheme.extendedColors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(NuvioTheme.spacing.sm))

            val mediaTitles = remember(uiState.title, uiState.currentSeason, uiState.currentEpisode, uiState.currentEpisodeTitle) {
                streamPickerContextTitles(
                    uiState.title, uiState.currentSeason, uiState.currentEpisode, uiState.currentEpisodeTitle
                )
            }

            AnimatedVisibility(
                visible = uiState.sourceChips.isNotEmpty() || uiState.sourceAvailableAddons.isNotEmpty(),
                enter = fadeIn(animationSpec = tween(200)),
                exit = fadeOut(animationSpec = tween(120))
            ) {
                Box(modifier = Modifier.onFocusChanged { chipsHasFocus = it.hasFocus }) {
                    AddonFilterChips(
                        addons = uiState.sourceAvailableAddons,
                        sourceChips = uiState.sourceChips,
                        selectedAddon = uiState.sourceSelectedAddonFilter,
                        isStillFetching = uiState.isLoadingSourceStreams ||
                            uiState.sourceChips.any { it.status == SourceChipStatus.LOADING },
                        onRefresh = {
                            userMovedFromFirstResult = false
                            firstResultFocusAssigned = false
                            onReload()
                        },
                        onAddonSelected = {
                            userMovedFromFirstResult = true
                            onAddonFilterSelected(it)
                        },
                        externalFocusRequesters = chipFocusRequesters,
                        externalOrderedNames = orderedAddonNames,
                        chipListState = chipListState,
                        onUpKey = {
                            userMovedFromFirstResult = true
                            try { closeButtonFocusRequester.requestFocus() } catch (_: Exception) {}
                        },
                        onFocusIndexChanged = { index ->
                            if (index != 1) userMovedFromFirstResult = true
                        },
                        debugTag = "SourcesSidePanel"
                    )
                }
            }

            Spacer(modifier = Modifier.height(NuvioTheme.spacing.sm))

            when {
                uiState.sourceStreamsError != null -> {
                    Text(
                        text = uiState.sourceStreamsError,
                        style = MaterialTheme.typography.bodyLarge,
                        color = Color.White.copy(alpha = 0.85f)
                    )
                }

                uiState.sourceFilteredStreams.isEmpty() && uiState.isLoadingSourceStreams -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = NuvioTheme.spacing.xl),
                        contentAlignment = Alignment.Center
                    ) {
                        LoadingIndicator()
                    }
                }

                uiState.sourceFilteredStreams.isEmpty() -> {
                    Text(
                        text = stringResource(R.string.sources_no_streams),
                        style = MaterialTheme.typography.bodyLarge,
                        color = Color.White.copy(alpha = 0.7f)
                    )
                }

                else -> {
                    val lastKeyRepeatDispatchRef = remember { java.util.concurrent.atomic.AtomicLong(0L) }

                    val lastVisibleIndex = remember(streamListState) {
                        androidx.compose.runtime.derivedStateOf {
                            streamListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                        }
                    }
                    LaunchedEffect(lastVisibleIndex.value, choices.size, uiState.sourceFilteredStreams.size) {
                        if (lastVisibleIndex.value >= choices.size - 20) {
                            onExpandStreams()
                        }
                    }

                    LazyColumn(
                        state = streamListState,
                        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs),
                        contentPadding = PaddingValues(
                            start = NuvioTheme.spacing.sm,
                            top = 14.dp,
                            end = NuvioTheme.spacing.sm,
                            bottom = NuvioTheme.spacing.sm
                        ),
                        modifier = Modifier
                            .fillMaxHeight()
                            .onFocusChanged { listHasFocus = it.hasFocus }
                            .onKeyEvent { event ->
                                if (event.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onKeyEvent false

                                if (lastKeyRepeatDispatchRef.throttlesStreamListRepeat(event.nativeKeyEvent)) return@onKeyEvent true

                                if (event.key == Key.DirectionDown || event.key == Key.DirectionUp) {
                                    userMovedFromFirstResult = true
                                }

                                if (orderedAddonNames.isEmpty()) return@onKeyEvent false
                                val allOptions = listOf<String?>(null) + orderedAddonNames
                                val currentIdx = allOptions.indexOf(uiState.sourceSelectedAddonFilter)
                                when (event.key) {
                                    Key.DirectionLeft -> {
                                        if (isRtl) {
                                            if (currentIdx < allOptions.lastIndex) {
                                                onAddonFilterSelectedGuarded(allOptions[currentIdx + 1])
                                                true
                                            } else {
                                                // Boundary hit on rightmost tab in RTL
                                                true
                                            }
                                        } else {
                                            if (currentIdx > 0) {
                                                onAddonFilterSelectedGuarded(allOptions[currentIdx - 1])
                                                true
                                            } else {
                                                true
                                            }
                                        }
                                    }
                                    Key.DirectionRight -> {
                                        if (isRtl) {
                                            if (currentIdx > 0) {
                                                onAddonFilterSelectedGuarded(allOptions[currentIdx - 1])
                                                true
                                            } else {
                                                true
                                            }
                                        } else {
                                            if (currentIdx < allOptions.lastIndex) {
                                                onAddonFilterSelectedGuarded(allOptions[currentIdx + 1])
                                                true
                                            } else {
                                                // Boundary hit on rightmost tab in LTR: consume so focus doesn't escape overlay
                                                true
                                            }
                                        }
                                    }
                                    else -> false
                                }
                            }
                    ) {
                        itemsIndexed(choices, key = { _, choice -> choice.key }) { index, choice ->
                            StreamItem(
                                choice = choice,
                                mediaTitles = mediaTitles,
                                providerHeading = streamProviderHeader(
                                    choice.stream,
                                    streams.getOrNull(index - 1),
                                    groupByAddon = uiState.sourceSelectedAddonFilter == null &&
                                        uiState.sourceAvailableAddons.size > 1
                                ),
                                focusRequester = if (index == initialFocusIndex) {
                                    streamsFocusRequester
                                } else {
                                    streamFocusRequesters.getValue(streamKeys[index])
                                },
                                isCurrentStream = index == currentStreamIndex,
                                showFileSizeBadges = uiState.showFileSizeBadges,
                                showAddonLogo = uiState.showAddonLogo,
                                badgePlacement = uiState.streamBadgePlacement,
                                onClick = { onStreamSelected(uiState.sourceResults.playable(choice)) },
                                onFocusChanged = { focused ->
                                    if (focused) {
                                        focusedStreamKey = streamKeys[index]
                                    }
                                    if (index == initialFocusIndex) {
                                        initialCardHasFocus = focused
                                    }
                                },
                                onUpKey = if (index == 0 && chipFocusRequesters.isNotEmpty()) {{
                                    val idx = if (uiState.sourceSelectedAddonFilter == null) 1
                                              else orderedAddonNames.indexOf(uiState.sourceSelectedAddonFilter) + 2
                                    requestChipFocus(idx)
                                }} else null
                            )
                        }
                        if (uiState.isLoadingSourceStreams) {
                            item(key = "loading-more") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = NuvioTheme.spacing.lg),
                                    contentAlignment = Alignment.Center
                                ) {
                                    LoadingIndicator()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Recovery offers the first different playable transport for confirmation. */
internal fun alternateSourceFocusIndex(streams: List<Stream>, currentIndex: Int, currentUrl: String?): Int {
    val current = streams.getOrNull(currentIndex)
    val currentListedUrl = current?.getStreamUrl()
    val candidates = streams.indices.filter { index ->
        val stream = streams[index]
        val url = stream.getStreamUrl()
        val distinctHeaders = current != null && url != null && url == currentListedUrl &&
            stream.behaviorHints?.proxyHeaders != current.behaviorHints?.proxyHeaders
        val distinct = index != currentIndex && (url == null || (url != currentUrl && url != currentListedUrl) || distinctHeaders)
        distinct && !stream.isExternal() && (!url.isNullOrBlank() || stream.serverTarget != null ||
            stream.youTubeIdToResolve() != null || stream.isTorrent() || stream.isDirectDebrid())
    }
    candidates.firstOrNull { index -> current?.isMatchingPickerBackup(streams[index]) == true }?.let { return it }
    // In the manual chooser an equally formatted release can receive focus. Playing it still requires OK.
    val provider = current?.pickerProviderLine()
    if (current != null && provider != null) {
        val formats = current.pickerQualityBadges(provider)
        val variants = current.pickerVariantLabels(provider).toSet()
        if (formats.isNotEmpty()) candidates.firstOrNull { index ->
            val candidate = streams[index]
            val other = candidate.pickerProviderLine()
            other != null && candidate.pickerQualityBadges(other) == formats && candidate.pickerVariantLabels(other).toSet() == variants
        }?.let { return it }
    }
    return candidates.firstOrNull() ?: currentIndex.coerceAtLeast(0)
}

internal fun findCurrentStreamIndex(
    streams: List<Stream>,
    currentStreamInfoHash: String?,
    currentStreamFileIdx: Int?,
    currentStreamAddonName: String?,
    currentStreamUrl: String?,
    currentStreamName: String?,
    currentStreamDescription: String?,
    currentFilename: String?,
    currentRequestHeaders: Map<String, String>? = null,
    currentResponseHeaders: Map<String, String>? = null
): Int {
    val fileIndex = currentStreamFileIdx?.takeIf { it >= 0 }
    val currentHash = currentStreamInfoHash?.takeIf { it.isNotBlank() }
    val eligible = streams.indices.filter { index ->
        val stream = streams[index]
        val hash = if (currentHash == null) null else stream.getEffectiveInfoHash()
        val candidateIndex = stream.getEffectiveFileIdx()?.takeIf { it >= 0 }
        val filename = stream.behaviorHints?.filename ?: stream.clientResolve?.filename
        (currentHash == null || hash == null || currentHash.equals(hash, ignoreCase = true)) &&
            (fileIndex == null || candidateIndex == null || fileIndex == candidateIndex) &&
            (currentHash == null || fileIndex != null || currentFilename.isNullOrBlank() || filename.isNullOrBlank() ||
                filename.replace('\\', '/') == currentFilename.replace('\\', '/'))
    }
    val inAddon = if (currentStreamAddonName == null) eligible else eligible.filter { streams[it].addonName == currentStreamAddonName }
    if (!currentStreamUrl.isNullOrBlank()) {
        val deliveries = eligible.filter { streams[it].getStreamUrl() == currentStreamUrl }
        if (deliveries.size > 1 && currentRequestHeaders != null) {
            val matches = deliveries.filter { index ->
                val stream = streams[index]
                val proxy = stream.behaviorHints?.proxyHeaders
                (currentStreamAddonName == null || stream.addonName == currentStreamAddonName) &&
                    PlayerMediaSourceFactory.normalizePlaybackRequest(currentStreamUrl, proxy?.request).headers == currentRequestHeaders
            }
            matches.singleOrNull()?.let { return it }
            if (currentResponseHeaders != null) matches.singleOrNull {
                streams[it].behaviorHints?.proxyHeaders?.response.orEmpty() == currentResponseHeaders
            }?.let { return it }
        }
        deliveries.filter { currentStreamAddonName == null || streams[it].addonName == currentStreamAddonName }
            .singleOrNull()?.let { return it }
        deliveries.singleOrNull()?.let { return it }
    }
    if (currentHash != null && fileIndex != null) {
        inAddon.filter { index ->
            val stream = streams[index]
            currentHash.equals(stream.getEffectiveInfoHash(), ignoreCase = true) && stream.getEffectiveFileIdx() == fileIndex
        }.singleOrNull()?.let { return it }
    }
    if (!currentFilename.isNullOrBlank()) {
        val filename = currentFilename.replace('\\', '/')
        inAddon.filter { index ->
            val stream = streams[index]
            (stream.behaviorHints?.filename ?: stream.clientResolve?.filename)?.replace('\\', '/') == filename
        }.singleOrNull()?.let { return it }
    }
    // An unindexed torrent hash identifies a pack. A release template cannot identify one of its files.
    if (currentHash != null && fileIndex == null) return -1
    if (!currentStreamName.isNullOrBlank()) {
        inAddon.filter { index ->
            val stream = streams[index]
            (stream.name ?: stream.addonName) == currentStreamName &&
                (currentStreamDescription == null || stream.description == currentStreamDescription)
        }.singleOrNull()?.let { return it }
    }
    return -1
}
