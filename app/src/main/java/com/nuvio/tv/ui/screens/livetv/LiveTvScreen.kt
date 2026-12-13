@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.nuvio.tv.ui.screens.livetv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.ListAlt
import androidx.compose.material.icons.outlined.Info
import coil3.compose.AsyncImage
import com.nuvio.tv.ui.navigation.LocalPrimaryPageActive
import kotlinx.coroutines.cancelChildren
import com.nuvio.tv.R
import com.nuvio.tv.LocalContentViewportHeight
import com.nuvio.tv.LocalArtworkTopInset
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.LocalSidebarExpanded
import com.nuvio.tv.core.livetv.*
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.LocalKinnoGlassBackdrop
import com.nuvio.tv.ui.theme.kinnoArtworkInset
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.TimeZone
import kotlin.math.roundToInt

private val programmeTimeFormats = ProgrammeTimeFormatterCache()
private val SPORTS_GROUP_NAMES = setOf("sport", "sports", "soccer")

@Composable
internal fun LiveTvScreen(
    onSources: () -> Unit,
    onPlay: (LiveTvChannel, Int) -> Unit,
    sportsOnly: Boolean = false,
    viewModel: LiveTvViewModel = hiltViewModel(),
    playbackReturn: LiveTvPlaybackBookmark? = null,
    onLeaveForPlayback: (LiveTvPlaybackBookmark) -> Unit = {},
    onPlaybackReturnHandled: () -> Unit = {},
) {
    val pageActive = LocalPrimaryPageActive.current
    val currentPageActive by rememberUpdatedState(pageActive)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val currentOnPlay by rememberUpdatedState(onPlay)
    val recordOrigin by rememberUpdatedState(onLeaveForPlayback)
    val consumeReturn by rememberUpdatedState(onPlaybackReturnHandled)
    val chromeOwnsFocus = LocalSidebarExpanded.current
    val contentEntryRequester = LocalContentFocusRequester.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val localPageGlassBackdrop = remember { HazeState() }
    val pageGlassBackdrop = LocalKinnoGlassBackdrop.current ?: localPageGlassBackdrop
    val artworkTopInset = LocalArtworkTopInset.current
    val inheritedBringIntoView = LocalBringIntoViewSpec.current
    val rowBringIntoView = remember(inheritedBringIntoView) {
        liveTvStationaryBringIntoViewSpec(inheritedBringIntoView)
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(lifecycle, pageActive) {
        if (!pageActive) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.refreshIfStale()
            while (true) {
                val currentTime = System.currentTimeMillis()
                val remaining = liveTvClockDelayMillis(now, currentTime)
                if (remaining == 0L) {
                    now = currentTime
                    delay(LIVE_TV_CLOCK_INTERVAL_MILLIS)
                } else {
                    delay(remaining)
                }
            }
        }
    }
    DisposableEffect(viewModel, pageActive) {
        if (!pageActive) viewModel.cancelPendingPlayback()
        onDispose { viewModel.cancelPendingPlayback() }
    }
    CompositionLocalProvider(LocalKinnoGlassBackdrop provides pageGlassBackdrop) {
    key(state.profileId, state.storageVersion, sportsOnly) {
        var group by rememberSaveable { mutableStateOf("all") }
        var query by rememberSaveable { mutableStateOf("") }
        var searching by rememberSaveable { mutableStateOf(false) }
        val selectedId = rememberSaveable { mutableStateOf<String?>(null) }
        var guideOpen by rememberSaveable { mutableStateOf(false) }
        var timelineOpen by rememberSaveable { mutableStateOf(false) }
        var restoreGuideButton by remember { mutableStateOf(false) }
        val guideButton = remember { FocusRequester() }
        val closeTimeline = { timelineOpen = false; restoreGuideButton = true }
        var optionsOpen by rememberSaveable { mutableStateOf(false) }
        var listingNext by rememberSaveable { mutableStateOf(false) }
        val enlargedText = LocalDensity.current.fontScale > 1.2f
        val contentHeight = LocalContentViewportHeight.current ?: LocalConfiguration.current.screenHeightDp.dp
        val paneScroll = rememberScrollState()
        var groupHasFocus by remember { mutableStateOf(false) }
        var groupFocusRequest by remember { mutableIntStateOf(0) }
        val focusScope = rememberCoroutineScope()
        DisposableEffect(pageActive) { onDispose { focusScope.coroutineContext.cancelChildren() } }
        val channelRequesters = remember { mutableMapOf<String, FocusRequester>() }
        val listState = rememberLazyListState()
        val groupListState = rememberLazyListState()
        var launchOrigin by remember { mutableStateOf<LiveTvPlaybackBookmark?>(null) }
        var restoredTimeline by remember { mutableStateOf<GuidePosition?>(null) }
        var returnToGuideWatch by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(viewModel, lifecycle, pageActive) {
            if (!pageActive) return@LaunchedEffect
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.playback.collect { event ->
                    if (currentPageActive && viewModel.isPlaybackCurrent(event)) {
                        launchOrigin?.takeIf { it.channelId == event.channel.id && it.matches(event.profileId, event.storageVersion) }
                            ?.let(recordOrigin)
                        launchOrigin = null
                        currentOnPlay(event.channel, event.profileId)
                    }
                }
            }
        }
        val emptyFocus = remember { FocusRequester() }
        val scopedChannels = remember(state.channels, sportsOnly) {
            if (!sportsOnly) state.channels else state.channels.filter {
                it.group?.trim()?.lowercase(java.util.Locale.ROOT) in SPORTS_GROUP_NAMES
            }
        }
        val groups = remember(scopedChannels) { scopedChannels.mapNotNull { it.group?.takeIf(String::isNotBlank) }.distinct().sorted() }
        val searchResult = rememberLiveTvChannelSearch(scopedChannels, query,
            contextKey = "${state.profileId}:${state.storageVersion}:$sportsOnly")
        val queryChannels = searchResult.channels
        val groupCounts = remember(queryChannels) { queryChannels.groupingBy { it.group }.eachCount() }
        val allLabel = stringResource(R.string.livetv_all)
        val favoritesLabel = stringResource(R.string.livetv_favorites)
        val recentLabel = stringResource(R.string.livetv_recent)
        val categories = remember(groups, groupCounts, queryChannels, state.settings.favorites, state.settings.recent,
            allLabel, favoritesLabel, recentLabel) {
            buildList {
                add(LiveTvGroupCategory("all", allLabel, queryChannels.size))
                add(LiveTvGroupCategory("favorites", favoritesLabel, queryChannels.count { it.id in state.settings.favorites }))
                add(LiveTvGroupCategory("recent", recentLabel, queryChannels.count { it.id in state.settings.recent }))
                groups.forEach { add(LiveTvGroupCategory("group:$it", it, groupCounts[it] ?: 0)) }
            }
        }
        LaunchedEffect(groups, state.ready, pageActive) {
            if (pageActive && state.ready && group.startsWith("group:") && group.removePrefix("group:") !in groups) {
                group = "all"
                selectedId.value = null
            }
        }
        val channels = remember(queryChannels, state.settings.favorites, state.settings.recent, group, query) {
            val filtered = queryChannels.filter { channel ->
                (when (group) {
                    "favorites" -> channel.id in state.settings.favorites
                    "recent" -> channel.id in state.settings.recent
                    "all" -> true
                    else -> channel.group == group.removePrefix("group:")
                })
            }
            if (group == "recent" && query.isBlank()) filtered.sortedBy { state.settings.recent.indexOf(it.id) } else filtered
        }
        // Read channel selection only in the preview (or an input callback), not
        // in this screen's composition. D-pad focus must not rebuild every row.
        val selectedChannel = remember(channels) {
            derivedStateOf { channels.firstOrNull { it.id == selectedId.value } ?: channels.firstOrNull() }
        }
        fun play(channel: LiveTvChannel, guidePosition: GuidePosition? = null) {
            if (busy) return
            launchOrigin = LiveTvPlaybackBookmark(profileId = state.profileId, channelId = channel.id,
                storageVersion = state.storageVersion, group = group, query = query, searching = searching,
                listingNext = listingNext, channelIndex = channels.indexOfFirst { it.id == channel.id }.coerceAtLeast(0),
                firstChannelId = channels.getOrNull(listState.firstVisibleItemIndex)?.id,
                firstIndex = listState.firstVisibleItemIndex, scrollOffset = listState.firstVisibleItemScrollOffset,
                channelGuide = guideOpen, timeline = guidePosition,
                firstCategoryId = categories.getOrNull(groupListState.firstVisibleItemIndex)?.id,
                categoryScrollOffset = groupListState.firstVisibleItemScrollOffset)
            viewModel.play(channel)
        }
        val enterChannels: () -> Unit = {
            focusScope.launch {
                if (!currentPageActive) return@launch
                val selected = selectedChannel.value
                val index = channels.indexOfFirst { it.id == selected?.id }
                if (index >= 0) {
                    if (listState.layoutInfo.visibleItemsInfo.none { it.index == index &&
                            it.offset >= listState.layoutInfo.viewportStartOffset &&
                            it.offset + it.size <= listState.layoutInfo.viewportEndOffset }) listState.scrollToItem(index)
                    withFrameNanos { }
                    if (currentPageActive) runCatching { channelRequesters[selected?.id]?.requestFocus() }
                } else if (currentPageActive) runCatching { emptyFocus.requestFocus() }
            }
        }
        val groupKey = groupRailKey(LocalLayoutDirection.current)
        val returnToGroups = Modifier.onPreviewKeyEvent {
            if (pageActive && it.key == groupKey) {
                if (it.type == KeyEventType.KeyDown) groupFocusRequest++
                true
            } else false
        }
        var positionedFilter by remember { mutableStateOf<Pair<String, String>?>(null) }
        LaunchedEffect(group, query, pageActive) {
            val filter = group to query
            if (pageActive && playbackReturn == null && positionedFilter != filter) {
                listState.scrollToItem(0)
                positionedFilter = filter
            }
        }
        LaunchedEffect(state.ready, channels.isNotEmpty(), guideOpen, timelineOpen, searching, searchResult.isPending, pageActive) {
            if (playbackReturn != null) return@LaunchedEffect
            if (pageActive && !timelineOpen && restoreGuideButton) {
                withFrameNanos { }
                guideButton.requestFocus()
                restoreGuideButton = false
            } else if (pageActive && state.ready && !guideOpen && !timelineOpen && !searching && !searchResult.isPending && !groupHasFocus && !chromeOwnsFocus) {
                withFrameNanos { }
                enterChannels()
            }
        }
        LaunchedEffect(playbackReturn, pageActive, state.ready, state.refreshing, groups, channels, searchResult.isPending, group, query) {
            val origin = playbackReturn ?: return@LaunchedEffect
            if (!pageActive || !state.ready || (state.refreshing && scopedChannels.isEmpty())) return@LaunchedEffect
            if (!origin.matches(state.profileId, state.storageVersion)) {
                consumeReturn()
                return@LaunchedEffect
            }
            val filter = origin.groupFor(groups)
            positionedFilter = filter to origin.query
            searching = origin.searching
            listingNext = origin.listingNext
            if (group != filter || query != origin.query) {
                group = filter
                query = origin.query
                return@LaunchedEffect
            }
            if (searchResult.isPending) return@LaunchedEffect
            lifecycle.currentStateFlow.first { it == Lifecycle.State.RESUMED }
            val position = origin.positionIn(channels.map { it.id })
            val target = position?.let { channels[it.selected].id }
            selectedId.value = target
            restoredTimeline = origin.timeline?.takeIf { target == origin.channelId }
            timelineOpen = restoredTimeline != null
            guideOpen = origin.channelGuide && target == origin.channelId
            returnToGuideWatch = guideOpen
            if (!timelineOpen && !guideOpen) {
                if (state.settings.sources.isNotEmpty()) {
                    val top = categories.indexOfFirst { it.id == origin.firstCategoryId }
                    val selectedGroup = categories.indexOfFirst { it.id == filter }
                    if (top >= 0) groupListState.scrollToItem(top, origin.categoryScrollOffset)
                    if (selectedGroup >= 0 && groupListState.layoutInfo.visibleItemsInfo.none { it.index == selectedGroup }) {
                        groupListState.scrollToItem(selectedGroup)
                    }
                }
                if (position != null) {
                    listState.scrollToItem(position.firstVisible, position.scrollOffset)
                    if (listState.layoutInfo.visibleItemsInfo.none { it.index == position.selected }) {
                        listState.scrollToItem(position.selected)
                    }
                }
                // The player can pop before the retained page has been placed again.
                // Wait for the actual focus target; a single frame can still contain its outgoing surface.
                repeat(5) {
                    withFrameNanos { }
                    val requester = if (target == null) emptyFocus else channelRequesters[target]
                    if (runCatching { requester?.requestFocus() == true }.getOrDefault(false)) {
                        consumeReturn()
                        return@LaunchedEffect
                    }
                }
            }
            consumeReturn()
        }
        BackHandler(enabled = pageActive && (timelineOpen || guideOpen || searching)) {
            if (timelineOpen) closeTimeline() else if (guideOpen) guideOpen = false else { searching = false; query = "" }
        }

        if (timelineOpen) {
            key(restoredTimeline) {
                LiveChannelTimeline(channels, state.programs, now, selectedChannel.value?.id,
                    onBack = { restoredTimeline = null; closeTimeline() }, onWatch = { channel, position -> play(channel, position) },
                    emptyState = liveGuideEmptyState(state, scopedChannels.isNotEmpty(), searchResult.isPending,
                        onSources = onSources, onClearFilters = {
                            group = "all"
                            query = ""
                            searching = false
                            selectedId.value = null
                        }),
                    restoredPosition = restoredTimeline)
            }
        } else if (guideOpen && channels.isNotEmpty()) {
            selectedChannel.value?.let { selected ->
                ChannelGuide(selected, state.programs[selected.id].orEmpty(), now, busy,
                    onBack = { guideOpen = false; returnToGuideWatch = false }, onWatch = { play(selected) },
                    focusWatch = returnToGuideWatch)
            }
        } else CompositionLocalProvider(LocalKinnoGlassBackdrop provides pageGlassBackdrop) {
          BoxWithConstraints(Modifier.fillMaxSize()) {
            val pageInset = if (maxWidth >= 860.dp) 40.dp else 16.dp
            val groupWidth = channelGroupRailWidth(maxWidth, LocalDensity.current.fontScale)
            val hasGroups = state.settings.sources.isNotEmpty()
            val listingWidth = maxWidth - pageInset * 2 - if (hasGroups) groupWidth + 26.dp else 0.dp
            val sharedHeadings = !enlargedText && listingWidth >= 490.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            // Static page ground retains the chrome inset without recording a backdrop layer.
            Box(Modifier.matchParentSize().kinnoArtworkInset(artworkTopInset)
                .background(NuvioTheme.colors.Background).liveTvAmbientRadiance(artworkTopInset))
            Row(Modifier.fillMaxSize().padding(horizontal = pageInset, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(26.dp)) {
                if (hasGroups) {
                    LiveTvGroupNavigator(categories, group, if (pageActive && !chromeOwnsFocus) groupFocusRequest else 0,
                        onSelect = {
                            groupHasFocus = true
                            if (playbackReturn == null && group != it) { group = it; selectedId.value = null }
                        },
                        onEnterChannels = { if (channels.isNotEmpty()) enterChannels() },
                        modifier = Modifier.width(groupWidth).fillMaxHeight().focusRequester(contentEntryRequester),
                        onFocusChanged = { groupHasFocus = it }, listState = groupListState)
                }
            Column(Modifier.weight(1f).fillMaxHeight()
                .then(if (enlargedText) Modifier.verticalScroll(paneScroll) else Modifier),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LiveTvReferenceToolbar(categories.firstOrNull { it.id == group }?.label ?: allLabel,
                channels.size, listingNext, channels.isNotEmpty() && !searchResult.isPending,
                onNext = { listingNext = it }, onAllDay = { returnToGuideWatch = false; guideOpen = true },
                onSearch = { searching = !searching; if (!searching) query = "" }, onOptions = { optionsOpen = true },
                onGuide = { timelineOpen = true }, guideModifier = Modifier.focusRequester(guideButton), now = now)
            if (pageActive && optionsOpen) {
                LiveTvOptionsDialog(canRefresh = state.ready && !state.refreshing,
                    onRefresh = { optionsOpen = false; viewModel.refresh() },
                    onSources = { optionsOpen = false; onSources() }, onDismiss = { optionsOpen = false }) {
                    SelectedProgrammePreview(selectedChannel, state.programs, state.settings.favorites, busy, now,
                        onGroups = { optionsOpen = false; groupFocusRequest++ },
                        onWatch = { optionsOpen = false; play(it) }, onFavorite = viewModel::favorite,
                        onGuide = { optionsOpen = false; timelineOpen = true })
                }
            }
            if (searching) LabeledInput(stringResource(R.string.livetv_search), query, { query = it })
            error?.let { Text(stringResource(it), color = NuvioTheme.colors.Error, style = MaterialTheme.typography.bodyMedium) }
            when {
                state.storageFailed -> Text(stringResource(R.string.livetv_storage_failed), color = NuvioTheme.colors.Error)
                state.failedSourceIds.isNotEmpty() -> StatusLine(stringResource(R.string.livetv_source_failed))
                state.guideFailed -> StatusLine(stringResource(R.string.livetv_guide_failed))
                state.refreshing || !state.ready -> StatusLine(stringResource(R.string.livetv_refreshing))
                busy -> StatusLine(stringResource(R.string.livetv_preparing))
                state.skippedPlaylistEntries.isNotEmpty() -> StatusLine(stringResource(R.string.livetv_partial_playlist))
            }
            if ((!state.ready || state.refreshing) && scopedChannels.isEmpty()) {
                // An initial refresh has not established an empty result yet.
                // Keep the existing status line and body space until it settles.
                Spacer(Modifier.weight(1f).fillMaxWidth())
            } else if (state.settings.sources.isEmpty()) {
                Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center) {
                    Text(stringResource(R.string.livetv_empty_title), style = MaterialTheme.typography.headlineMedium)
                    Spacer(Modifier.height(14.dp))
                    Text(stringResource(R.string.livetv_empty_body), modifier = Modifier.widthIn(max = 600.dp),
                        style = MaterialTheme.typography.bodyLarge, color = NuvioTheme.colors.TextSecondary)
                    Spacer(Modifier.height(24.dp))
                    LiveTvButton(onClick = onSources, modifier = Modifier.focusRequester(contentEntryRequester).focusRequester(emptyFocus), enabled = state.ready) { Text(stringResource(R.string.livetv_add_source)) }
                }
            } else {
                // Fully visible rows keep their position; clipped rows still move into
                // view using the inherited animation. This scope excludes Home/chrome.
                CompositionLocalProvider(LocalBringIntoViewSpec provides rowBringIntoView) {


                    Column((if (enlargedText) Modifier.height(contentHeight.coerceAtLeast(400.dp) + 100.dp * (LocalDensity.current.fontScale - 1f))
                        else Modifier.weight(1f).fillMaxHeight()), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        if (searchResult.isPending) {
                            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                Text(stringResource(R.string.livetv_searching), color = NuvioTheme.colors.TextSecondary)
                            }
                        } else if (channels.isEmpty()) {
                            Column(Modifier.weight(1f).then(returnToGroups), verticalArrangement = Arrangement.Center) {
                                Text(stringResource(if (sportsOnly && scopedChannels.isEmpty()) R.string.livetv_sports_empty else R.string.livetv_empty_filter), style = MaterialTheme.typography.titleLarge)
                                if (group == "favorites" || group == "recent") Text(
                                    stringResource(if (group == "favorites") R.string.livetv_empty_favorites else R.string.livetv_empty_recent), color = NuvioTheme.colors.TextSecondary)
                                Spacer(Modifier.height(16.dp))
                                LiveTvButton(onClick = { group = "all"; query = "" }, modifier = Modifier.focusRequester(emptyFocus)) { Text(stringResource(R.string.livetv_all)) }
                            }
                        } else {
                            if (sharedHeadings) ChannelListingHeadings(listingNext)
                            LazyColumn(Modifier.weight(1f).fillMaxWidth().then(returnToGroups), state = listState,
                                contentPadding = PaddingValues(vertical = 1.dp)) {
                                items(channels, key = { it.id }) { channel ->
                                    val programs = state.programs[channel.id].orEmpty()
                                    val scheduleForChannel = remember(programs, now, listingNext) {
                                        val current = nowNextPrograms(programs, now)
                                        if (!listingNext) current else LiveTvNowNext(current.next,
                                            programs.firstOrNull { it.startMillis > (current.next?.startMillis ?: Long.MAX_VALUE) })
                                    }
                                    ChannelRow(channel, scheduleForChannel, channel.id in state.settings.favorites, now,
                                        modifier = Modifier.focusRequester(rememberLiveTvRowFocusRequester(channel.id, channelRequesters))
                                            .onFocusChanged {
                                                if (it.isFocused) {
                                                    selectedId.value = channel.id
                                                }
                                            },
                                        onPlay = { play(channel) }, listingNext = listingNext, inlineLabels = !sharedHeadings)
                                }
                            }
                        }
                    }

                }
            }
        }
            }
          }
        }
    }
    }
}

@Composable
private fun StatusLine(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary)

@Composable
internal fun SelectedProgrammePreview(
    selection: State<LiveTvChannel?>,
    programsByChannel: Map<String, List<LiveTvProgram>>,
    favorites: Set<String>, busy: Boolean, now: Long,
    modifier: Modifier = Modifier,
    onGroups: () -> Unit,
    onWatch: (LiveTvChannel) -> Unit,
    onFavorite: (LiveTvChannel) -> Unit,
    onGuide: () -> Unit,
) {
    val hasSelection by remember(selection) { derivedStateOf { selection.value != null } }
    if (!hasSelection) return
    // Programme changes never resize the channel viewport. Short native windows
    // get a compact presentation once, based on their available content height.
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val shortViewport = (LocalContentViewportHeight.current?.let { it < 440.dp } == true) || fontScale > 1.2f
    val detailsHeight = (if (shortViewport) 82.dp else 88.dp) * fontScale
    var detailsOpen by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SelectedProgrammeDetails(selection, programsByChannel, now, shortViewport,
            Modifier.height(detailsHeight).fillMaxWidth())
        SelectedProgrammeActions(selection, favorites, busy, onGroups, onWatch, onFavorite, onGuide,
            onDetails = { detailsOpen = true })
    }
    if (detailsOpen) selection.value?.let { channel ->
        val programme = nowNextPrograms(programsByChannel[channel.id].orEmpty(), now).now
        LiveTvProgrammeDialog(channel, programme, onDismiss = { detailsOpen = false })
    }
}

@Composable
private fun SelectedProgrammeDetails(
    selection: State<LiveTvChannel?>,
    programsByChannel: Map<String, List<LiveTvProgram>>,
    now: Long,
    shortViewport: Boolean,
    modifier: Modifier,
) {
    val channel = selection.value ?: return
    val programs = programsByChannel[channel.id].orEmpty()
    val schedule = remember(programs, now) { nowNextPrograms(programs, now) }
    Box(modifier.clip(RoundedCornerShape(12.dp))) {
        schedule.now?.imageUrl?.takeIf { it.isNotBlank() }?.let { image ->
            AsyncImage(image, null, Modifier.fillMaxHeight().fillMaxWidth(0.65f).align(Alignment.CenterEnd),
                contentScale = ContentScale.Crop)
            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(
                NuvioTheme.colors.Background, NuvioTheme.colors.Background.copy(alpha = 0.8f), Color.Transparent))))
        }
        Row(Modifier.fillMaxSize().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            channel.logoUrl?.takeIf { it.isNotBlank() }?.let { logo ->
                AsyncImage(logo, null, Modifier.size(if (shortViewport) 52.dp else 76.dp)
                    .clip(RoundedCornerShape(12.dp)).background(Color(0xFF111820)).padding(6.dp),
                    contentScale = ContentScale.Fit)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(channel.name, style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(schedule.now?.title ?: stringResource(R.string.livetv_no_programme),
                    style = if (shortViewport) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall,
                    maxLines = if (shortViewport) 1 else 2, overflow = TextOverflow.Ellipsis)
                schedule.now?.let { program ->
                    Text(programTime(program), style = MaterialTheme.typography.bodySmall,
                        color = NuvioTheme.colors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    ProgrammeProgress(program, now, Modifier.fillMaxWidth(0.75f))
                }
            }
        }
    }
}

@Composable
private fun SelectedProgrammeActions(
    selection: State<LiveTvChannel?>,
    favorites: Set<String>,
    busy: Boolean,
    onGroups: () -> Unit,
    onWatch: (LiveTvChannel) -> Unit,
    onFavorite: (LiveTvChannel) -> Unit,
    onGuide: () -> Unit,
    onDetails: () -> Unit,
) {
    // Selection changes belong to the metadata subtree. The three glass actions
    // keep their composition unless their actual displayed/enabled state changes.
    val favorite by remember(selection, favorites) {
        derivedStateOf { selection.value?.let { it.id in favorites } == true }
    }
    val watch = remember(selection, onWatch) { { selection.value?.let(onWatch); Unit } }
    val toggleFavorite = remember(selection, onFavorite) { { selection.value?.let(onFavorite); Unit } }
    // Actions span the content pane, so a persistent category column cannot
    // squeeze them into the narrower metadata/art split.
    val groupKey = groupRailKey(LocalLayoutDirection.current)
    val actionWidth = 156.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LiveTvButton(enabled = !busy, onClick = watch, primary = true, modifier = Modifier.width(actionWidth).onPreviewKeyEvent {
            if (it.key == groupKey) { if (it.type == KeyEventType.KeyDown) onGroups(); true } else false
        }) { LiveTvActionLabel(Icons.Outlined.PlayArrow, stringResource(R.string.livetv_watch)) }
        LiveTvButton(enabled = !busy, onClick = toggleFavorite, pill = true, modifier = Modifier.width(actionWidth)) {
            LiveTvActionLabel(Icons.Outlined.StarBorder, stringResource(if (favorite) R.string.livetv_favorite_remove else R.string.livetv_favorite_add))
        }
        LiveTvButton(onClick = onGuide, pill = true, modifier = Modifier.width(actionWidth)) { LiveTvActionLabel(Icons.Outlined.ListAlt, stringResource(R.string.livetv_guide)) }
        LiveTvButton(onClick = onDetails, pill = true, modifier = Modifier.width(actionWidth).testTag("livetv_programme_details")) {
            LiveTvActionLabel(Icons.Outlined.Info, stringResource(R.string.kinno_livetv_details))
        }
    }
}

@Composable
internal fun ProgrammeProgress(program: LiveTvProgram, now: Long, modifier: Modifier = Modifier) {
    val completed = program.progressAt(now)
    Box(modifier.height(2.dp).semantics { progressBarRangeInfo = ProgressBarRangeInfo(completed, 0f..1f) }.clip(RoundedCornerShape(2.dp))
        .background(NuvioTheme.colors.TextSecondary.copy(alpha = 0.24f))
        .drawWithCache {
            // This decoration changes pixels, not child layout bounds. Keep the
            // same rounded pixel width and start edge as fillMaxWidth used.
            val fillWidth = (size.width * completed).roundToInt().toFloat()
            val left = if (layoutDirection == LayoutDirection.Rtl) size.width - fillWidth else 0f
            onDrawBehind {
                drawRect(LIVE_TV_ORANGE_EDGE, topLeft = Offset(left, 0f), size = Size(fillWidth, size.height))
            }
        })
}

private fun Modifier.liveTvAmbientRadiance(topInset: Dp = 0.dp): Modifier = drawWithCache {
    val insetPx = topInset.toPx()
    val glow = Brush.radialGradient(listOf(Color(0xFF44717A).copy(alpha = 0.18f), Color.Transparent),
        center = Offset(size.width * 0.86f, insetPx), radius = size.width * 0.36f)
    onDrawBehind { drawRect(glow, size = androidx.compose.ui.geometry.Size(size.width, minOf(size.height, 340.dp.toPx() + insetPx))) }
}

@Composable
internal fun ChannelGuide(channel: LiveTvChannel, programs: List<LiveTvProgram>, now: Long, busy: Boolean,
    onBack: () -> Unit, onWatch: () -> Unit, focusWatch: Boolean = false) {
    val upcoming = remember(programs, now) { programs.filter { it.endMillis > now }.take(200) }
    var selectedKey by rememberSaveable(channel.id) { mutableStateOf<String?>(null) }
    val selected = upcoming.firstOrNull { it.selectionKey == selectedKey } ?: upcoming.firstOrNull()
    val backFocus = remember { FocusRequester() }
    val watchFocus = remember { FocusRequester() }
    val pageActive = LocalPrimaryPageActive.current
    val chromeOwnsFocus = LocalSidebarExpanded.current
    LaunchedEffect(pageActive, focusWatch) {
        if (pageActive && (focusWatch || !chromeOwnsFocus)) {
            withFrameNanos { }
            (if (focusWatch) watchFocus else backFocus).requestFocus()
        }
    }
    Column(Modifier.fillMaxSize().background(NuvioTheme.colors.Background).padding(28.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            LiveTvButton(onClick = onBack, modifier = Modifier.focusRequester(backFocus)) { Text(stringResource(R.string.livetv_back)) }
            Text(channel.name, style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.weight(1f))
            LiveTvButton(enabled = !busy, onClick = onWatch, modifier = Modifier.focusRequester(watchFocus)) { Text(stringResource(R.string.livetv_watch)) }
        }
        if (upcoming.isEmpty()) Text(stringResource(R.string.livetv_no_programme), color = NuvioTheme.colors.TextSecondary)
        else Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            LazyColumn(Modifier.weight(0.5f).background(NuvioTheme.colors.Surface.copy(alpha = 1f), RoundedCornerShape(16.dp)),
                verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(8.dp)) {
                items(upcoming, key = { it.selectionKey }) { program ->
                    LiveTvEntry(program.title, "${calendarDate(program.startMillis)} \u00B7 ${programTime(program)}",
                        onClick = { selectedKey = program.selectionKey },
                        modifier = Modifier.onFocusChanged { if (it.isFocused) selectedKey = program.selectionKey })
                }
            }
            BoxWithConstraints(Modifier.weight(0.5f).fillMaxHeight().background(NuvioTheme.colors.Surface.copy(alpha = 1f), RoundedCornerShape(16.dp)).padding(14.dp)) {
                val density = LocalDensity.current
                val titleLine = with(density) { MaterialTheme.typography.headlineSmall.lineHeight.toDp() }
                val bodyLine = with(density) { MaterialTheme.typography.bodyMedium.lineHeight.toDp() }
                selected?.let { program ->
                    val imageHeight = if (program.imageUrl.isNullOrBlank()) 0.dp else (maxHeight * 0.3f).coerceAtMost(150.dp)
                    val descriptionLines = ((maxHeight - imageHeight - titleLine * 2 - bodyLine - 42.dp) / bodyLine).toInt().coerceIn(0, 8)
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        program.imageUrl?.takeIf { it.isNotBlank() }?.let { AsyncImage(model = it, contentDescription = null,
                            modifier = Modifier.fillMaxWidth().height(imageHeight).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop) }
                        Text(program.title, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(programTime(program), style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextSecondary)
                        program.description?.takeIf { descriptionLines > 0 }?.let {
                            Text(it, style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextSecondary,
                                maxLines = descriptionLines, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

// Multiple feeds may supply different programmes for the same start.
private val LiveTvProgram.selectionKey: String get() = "$startMillis:$title"

internal fun liveGuideEmptyState(
    state: LiveTvState,
    hasUnfilteredChannels: Boolean,
    searchPending: Boolean,
    onSources: () -> Unit,
    onClearFilters: () -> Unit,
): GuideEmptyState = when {
    state.storageFailed -> GuideEmptyState(R.string.livetv_storage_failed)
    searchPending -> GuideEmptyState(R.string.livetv_searching)
    hasUnfilteredChannels -> GuideEmptyState(R.string.livetv_empty_filter, R.string.kinno_library_clear_filters, onClearFilters)
    !state.ready || state.refreshing -> GuideEmptyState(R.string.livetv_refreshing)
    state.failedSourceIds.isNotEmpty() -> GuideEmptyState(R.string.livetv_source_failed, R.string.livetv_sources, onSources)
    else -> GuideEmptyState(R.string.livetv_guide_empty, R.string.livetv_add_source, onSources)
}

@Composable
internal fun LiveChannelTimeline(
    channels: List<LiveTvChannel>, schedules: Map<String, List<LiveTvProgram>>, now: Long, initialChannelId: String?,
    onBack: () -> Unit, onWatch: (LiveTvChannel, GuidePosition) -> Unit,
    emptyState: GuideEmptyState,
    restoredPosition: GuidePosition? = null,
    preferredTimeMillis: Long? = null,
) {
    // Large imported playlists are projected once, away from the TV's input/render thread.
    val projection by produceState<LiveGuideProjection?>(null, channels, schedules, preferredTimeMillis) {
        value = withContext(Dispatchers.Default) {
            val rows = channels.map { channel ->
                GuideRow(channel.id, channel.name, channel.logoUrl, schedules[channel.id].orEmpty().mapIndexed { index, programme ->
                    GuideEntry(index.toString(), programme.title, programme.startMillis, programme.endMillis, programme.description, programme.imageUrl)
                })
            }
            // A future time is useful only if a visible channel has a listing covering it.
            val coveredChannelId = preferredTimeMillis?.let { time ->
                channels.firstOrNull { channel -> schedules[channel.id].orEmpty().any { it.isAiringAt(time) } }?.id
            }
            LiveGuideProjection(rows, channels.associateBy { it.id }, schedules, coveredChannelId)
        }
    }
    var details by remember { mutableStateOf<Pair<LiveTvChannel, LiveTvProgram>?>(null) }
    projection?.let { snapshot ->
        ProgrammeTimelineGuideWithAnchor(stringResource(R.string.livetv_guide), snapshot.rows, now,
            snapshot.coveredChannelId ?: initialChannelId, onBack,
            initialTimeMillis = preferredTimeMillis?.takeIf { snapshot.coveredChannelId != null } ?: now,
            restoredPosition = restoredPosition, emptyState = emptyState, onActivate = { row, entry, position ->
                val channel = snapshot.channels[row.id]
                if (channel != null) {
                    val programme = entry?.id?.toIntOrNull()?.let { snapshot.schedules[channel.id]?.getOrNull(it) }
                    if (programme == null || programme.isAiringAt(now)) onWatch(channel, position) else details = channel to programme
                }
            })
    }
    details?.let { (channel, programme) -> LiveTvProgrammeDialog(channel, programme) { details = null } }
}

private class LiveGuideProjection(
    val rows: List<GuideRow>, val channels: Map<String, LiveTvChannel>, val schedules: Map<String, List<LiveTvProgram>>,
    val coveredChannelId: String?,
)

@Composable
internal fun clockTime(millis: Long): String = formattedProgrammeTime(millis, dateOnly = false)

@Composable
internal fun calendarDate(millis: Long): String = formattedProgrammeTime(millis, dateOnly = true)

@Composable
private fun formattedProgrammeTime(millis: Long, dateOnly: Boolean): String {
    val locale = LocalConfiguration.current.locales[0]
    val zone = TimeZone.getDefault()
    return remember(millis, dateOnly, locale, zone) {
        programmeTimeFormats.format(millis, dateOnly, locale, zone)
    }
}

@Composable
internal fun programTime(program: LiveTvProgram): String = "${clockTime(program.startMillis)} \u2013 ${clockTime(program.endMillis)}"
