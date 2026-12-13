@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.stream

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
// Sources supplies TV typography and colors explicitly. Direct text avoids a texture per release label.
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.dialog
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.Color
import com.nuvio.tv.ui.theme.KinnoTvButton
import com.nuvio.tv.ui.theme.useKinnoPetrol
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import android.view.KeyEvent
import android.view.ViewConfiguration
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.onKeyEvent
import coil3.request.ImageRequest
import coil3.request.crossfade
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import com.nuvio.tv.core.party.PartySource
import com.nuvio.tv.core.party.matches
import com.nuvio.tv.ui.util.contentTextDirection
import com.nuvio.tv.ui.util.localizeEpisodeTitle
import com.nuvio.tv.ui.util.rememberLongPressKeyTracker
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text as TvText
import coil3.compose.AsyncImage
import com.nuvio.tv.core.debrid.StreamTextSizeParser
import com.nuvio.tv.core.streams.StreamBadgePlacement
import com.nuvio.tv.core.streams.StreamBadgeSettings
import com.nuvio.tv.data.local.PlayerPreference
import com.nuvio.tv.domain.model.isPlaceholder
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.screens.detail.requestFocusIfAttached
import com.nuvio.tv.ui.screens.player.VodPickerSelection
import com.nuvio.tv.ui.screens.player.VodStage
import com.nuvio.tv.ui.components.SourceChipItem
import com.nuvio.tv.ui.components.SourceChipStatus
import com.nuvio.tv.ui.components.P2pConsentDialog
import com.nuvio.tv.ui.components.streamFileSizeLabel
import com.nuvio.tv.ui.components.StreamsSkeletonList
import com.nuvio.tv.ui.screens.player.MediaLoadingCapsule
import com.nuvio.tv.ui.screens.player.AddonFilterChips
import com.nuvio.tv.ui.screens.player.StreamStartupHistory
import com.nuvio.tv.ui.components.RefreshFilterChip
import com.nuvio.tv.ui.screens.player.focusChip
import com.nuvio.tv.ui.theme.KinnoPetrol
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.navigation.pickerReturnIndex
import com.nuvio.tv.ui.navigation.pickerReturnKey
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.delay as coroutineDelay
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch as coroutineLaunch
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import com.nuvio.tv.R
import android.util.Log
import com.nuvio.tv.ui.theme.drawTvSmokedSurface
import com.nuvio.tv.ui.theme.tvSmokedSurface


@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun StreamScreen(
    viewModel: StreamScreenViewModel = hiltViewModel(),
    startFromBeginning: Boolean = false,
    restoreSourceSelection: Boolean = false,
    onSourceSelectionRestoreHandled: () -> Unit = {},
    onBackPress: () -> Unit,
    onOpenAddons: () -> Unit,
    onStreamSelected: (StreamPlaybackInfo) -> Unit,
    onAutoPlayResolved: (StreamPlaybackInfo) -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val watchProgress by viewModel.watchProgress.collectAsStateWithLifecycle()
    val resumeProgress = streamResumeProgress(watchProgress, startFromBeginning)
    val resumePositionMs = resumeProgress?.position?.takeIf { it > 0L }
    val resumePercent = resumeProgress?.progressPercentage?.takeIf { it > 0f }
    val resumeText = when {
        resumePositionMs != null -> stringResource(
            R.string.stream_resume_from_time,
            com.nuvio.tv.ui.screens.detail.formatPlaybackTime(resumePositionMs)
        )
        resumePercent != null -> stringResource(R.string.stream_resume_from_percent, (resumePercent * 100).toInt())
        else -> null
    }
    val sharedStream by viewModel.sharedStream.collectAsStateWithLifecycle()
    val partySource by viewModel.partySource.collectAsStateWithLifecycle()
    val playerPreference by viewModel.playerPreference.collectAsStateWithLifecycle(
        initialValue = null
    )
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    var focusedStreamIndex by rememberSaveable { mutableStateOf(0) }
    var focusedStreamReturnKey by rememberSaveable { mutableStateOf<String?>(null) }
    var restoreFocusedStream by rememberSaveable { mutableStateOf(false) }
    var pendingRestoreOnResume by rememberSaveable { mutableStateOf(false) }
    var refreshAfterAddonSettings by rememberSaveable { mutableStateOf(false) }
    var showPlayerChoiceDialog by remember { mutableStateOf(false) }
    var pendingPlaybackInfo by remember { mutableStateOf<StreamPlaybackInfo?>(null) }
    var showP2pConsentDialog by remember { mutableStateOf(false) }
    var pendingTorrentPlaybackInfo by remember { mutableStateOf<StreamPlaybackInfo?>(null) }
    val p2pEnabled by viewModel.p2pEnabled.collectAsStateWithLifecycle(initialValue = false)
    val streamBadgeSettings by viewModel.streamBadgeSettings.collectAsStateWithLifecycle(
        initialValue = StreamBadgeSettings()
    )
    val scope = rememberCoroutineScope()
    val manualSelection = remember { VodPickerSelection() }
    DisposableEffect(manualSelection) {
        onDispose { manualSelection.finish(VodStage.CANCELED) }
    }

    fun launchExternalPlayer(playbackInfo: StreamPlaybackInfo) {
        if (playbackInfo.vodAttemptId != null) manualSelection.finish(VodStage.EXTERNAL)
        val url = playbackInfo.url ?: if (playbackInfo.isTorrent) "torrent://${playbackInfo.infoHash}" else return
        scope.coroutineLaunch {
            viewModel.launchExternalPlayer(
                playbackInfo = playbackInfo,
                url = url,
                startFromBeginning = startFromBeginning,
                context = context
            )
        }
    }

    fun openExternalInBrowser(playbackInfo: StreamPlaybackInfo): Boolean {
        if (!playbackInfo.isExternal) return false
        val url = playbackInfo.url?.takeIf { it.isNotBlank() } ?: return false
        val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        val openedInBrowser = runCatching {
            context.startActivity(browserIntent)
        }.isSuccess
        if (!openedInBrowser) {
            // The external player records the provider after its own launch succeeds.
            launchExternalPlayer(playbackInfo)
            return true
        }
        if (playbackInfo.vodAttemptId != null) manualSelection.finish(VodStage.EXTERNAL)
        viewModel.rememberPlayedPlugin(playbackInfo.bingeGroup)
        return true
    }

    fun launchInternalPlayer(playbackInfo: StreamPlaybackInfo) {
        manualSelection.handoff(playbackInfo.vodAttemptId)
        viewModel.onInternalPlayerLaunching()
        onStreamSelected(playbackInfo)
    }

    fun routePlayback(playbackInfo: StreamPlaybackInfo) {
        if (openExternalInBrowser(playbackInfo)) {
            return
        }
        val preference = if (playbackInfo.isServerStream) PlayerPreference.INTERNAL else playerPreference ?: return
        if (playbackInfo.isTorrent && !p2pEnabled) {
            pendingTorrentPlaybackInfo = playbackInfo
            showP2pConsentDialog = true
            return
        }
        when (preference) {
            PlayerPreference.INTERNAL -> {
                launchInternalPlayer(playbackInfo)
            }
            PlayerPreference.EXTERNAL -> {
                if (playbackInfo.url != null || playbackInfo.isTorrent) {
                    launchExternalPlayer(playbackInfo)
                }
            }
            PlayerPreference.ASK_EVERY_TIME -> {
                pendingPlaybackInfo = playbackInfo
                showPlayerChoiceDialog = true
            }
        }
    }

    fun routeAutoPlay(playbackInfo: StreamPlaybackInfo) {
        if (openExternalInBrowser(playbackInfo)) {
            viewModel.onEvent(StreamScreenEvent.OnAutoPlayConsumed)
            return
        }
        // Always check P2P consent for torrents, even in direct auto-play flow
        if (playbackInfo.isTorrent && !p2pEnabled) {
            pendingTorrentPlaybackInfo = playbackInfo
            showP2pConsentDialog = true
            return
        }
        val preference = if (playbackInfo.isServerStream) PlayerPreference.INTERNAL else playerPreference ?: return
        if (uiState.isDirectAutoPlayFlow) {
            // Respect player preference even in direct autoplay flow
            when (preference) {
                PlayerPreference.EXTERNAL -> {
                    val url = playbackInfo.url ?: if (playbackInfo.isTorrent) "torrent://${playbackInfo.infoHash}" else null
                    url?.let { urlString ->
                        scope.coroutineLaunch {
                            viewModel.launchExternalPlayer(
                                playbackInfo = playbackInfo,
                                url = urlString,
                                startFromBeginning = startFromBeginning,
                                autoLaunch = true,
                                context = context
                            )
                            // Delay pop so external player appears on top
                            coroutineDelay(1000)
                            viewModel.onEvent(StreamScreenEvent.OnAutoPlayConsumed)
                            onBackPress()
                        }
                    }
                }
                PlayerPreference.ASK_EVERY_TIME -> {
                    pendingPlaybackInfo = playbackInfo
                    showPlayerChoiceDialog = true
                    viewModel.onEvent(StreamScreenEvent.OnAutoPlayConsumed)
                }
                else -> {
                    viewModel.onInternalPlayerLaunching()
                    onAutoPlayResolved(playbackInfo)
                }
            }
            return
        } else {
            pendingRestoreOnResume = true
            routePlayback(playbackInfo)
            viewModel.onEvent(StreamScreenEvent.OnAutoPlayConsumed)
        }
    }

    fun selectManualStream(
        stream: Stream,
        keyDownMs: Long?,
        shared: Boolean = false,
        backups: List<Stream> = emptyList(),
    ) {
        val attempt = manualSelection.select(keyDownMs)
        manualSelection.resolution = scope.coroutineLaunch {
            val selected = if (backups.isEmpty()) stream else {
                val history = StreamStartupHistory(context.applicationContext)
                val ranked = withContext(Dispatchers.IO) { history.rank(listOf(stream) + backups) }
                if (!manualSelection.owns(attempt)) return@coroutineLaunch
                attempt.trackGroupedSource(ranked.first(), history::record)
                attempt.addPickerBackups(ranked.drop(1))
                ranked.first()
            }
            val info = viewModel.resolveStreamForPlayback(
                selected, saveLastLink = !shared, prefetchServerResume = !startFromBeginning && !shared
            )
            if (!manualSelection.owns(attempt)) return@coroutineLaunch
            if (info == null) {
                manualSelection.finish(VodStage.FAILED)
                return@coroutineLaunch
            }
            attempt.picker(VodStage.RESOLVED)
            if (!shared) viewModel.persistBingeGroupForStream(selected)
            pendingRestoreOnResume = true
            routePlayback(info.copy(vodAttemptId = attempt.id))
            viewModel.onEvent(StreamScreenEvent.OnAutoPlayConsumed)
        }
    }

    BackHandler {
        manualSelection.finish(VodStage.CANCELED)
        onBackPress()
    }

    LaunchedEffect(uiState.autoPlayStream) {
        val stream = uiState.autoPlayStream ?: return@LaunchedEffect
        // User aborted the auto-next chain that navigated here — don't auto-launch; show the list.
        if (viewModel.isAutoNextContinuationAborted()) {
            viewModel.consumeAbortedAutoNextContinuation()
            viewModel.onEvent(StreamScreenEvent.OnAutoPlayConsumed)
            return@LaunchedEffect
        }
        val playbackInfo = viewModel.resolveStreamForPlayback(stream)
        if (playbackInfo == null) {
            viewModel.onEvent(StreamScreenEvent.OnAutoPlayConsumed)
            return@LaunchedEffect
        }
        // Torrent streams have url == null but carry an infoHash; navigation
        // builds a torrent:// sentinel URL downstream.
        if (playbackInfo.url != null || (playbackInfo.isTorrent && playbackInfo.infoHash != null)) {
            viewModel.awaitStreamLinkCacheSave()
            routeAutoPlay(playbackInfo)
        }
    }

    LaunchedEffect(uiState.playbackErrorMessage) {
        val message = uiState.playbackErrorMessage ?: return@LaunchedEffect
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        viewModel.onPlaybackErrorShown()
    }

    // Once streams are resolved, release the MainActivity auto-next loader so it doesn't
    // mask this screen (whether it auto-launches a player or shows the manual list).
    LaunchedEffect(uiState.isLoading) {
        if (!uiState.isLoading) {
            viewModel.dismissExternalAutoNextOverlay(
                forceRelease = !uiState.isDirectAutoPlayFlow ||
                    playerPreference != PlayerPreference.EXTERNAL
            )
        }
    }

    LaunchedEffect(uiState.autoPlayPlaybackInfo) {
        val playbackInfo = uiState.autoPlayPlaybackInfo ?: return@LaunchedEffect
        // User aborted the auto-next chain that navigated here — don't auto-launch; show the list.
        if (viewModel.isAutoNextContinuationAborted()) {
            viewModel.consumeAbortedAutoNextContinuation()
            viewModel.onEvent(StreamScreenEvent.OnAutoPlayConsumed)
            return@LaunchedEffect
        }
        if (playbackInfo.url != null || (playbackInfo.isTorrent && playbackInfo.infoHash != null)) {
            // Torrent cached links still need P2P consent
            if (playbackInfo.isTorrent && !p2pEnabled) {
                pendingTorrentPlaybackInfo = playbackInfo
                showP2pConsentDialog = true
                return@LaunchedEffect
            }
            // Respect player preference for cached links too
            when (playerPreference ?: return@LaunchedEffect) {
                PlayerPreference.EXTERNAL -> {
                    val url = playbackInfo.url ?: if (playbackInfo.isTorrent) "torrent://${playbackInfo.infoHash}" else null
                    url?.let { urlString ->
                        Log.d("StreamScreen", "autoPlayPlaybackInfo EXTERNAL: launching player, will pop after 800ms")
                        viewModel.launchExternalPlayer(
                            playbackInfo = playbackInfo,
                            url = urlString,
                            startFromBeginning = startFromBeginning,
                            autoLaunch = true,
                            context = context
                        )
                    }
                    // Delay pop so external player appears on top, keep overlay visible
                    coroutineDelay(1000)
                    Log.d("StreamScreen", "autoPlayPlaybackInfo EXTERNAL: popping now")
                    viewModel.onEvent(StreamScreenEvent.OnAutoPlayConsumed)
                    onBackPress()
                }
                PlayerPreference.ASK_EVERY_TIME -> {
                    pendingPlaybackInfo = playbackInfo
                    showPlayerChoiceDialog = true
                    viewModel.onEvent(StreamScreenEvent.OnAutoPlayConsumed)
                }
                else -> {
                    viewModel.onInternalPlayerLaunching()
                    onAutoPlayResolved(playbackInfo)
                    viewModel.onEvent(StreamScreenEvent.OnAutoPlayConsumed)
                }
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                // Always dismiss overlay and stop tracking on resume
                // covers both ActivityResult path and fire-and-forget path.
                viewModel.stopExternalPlayerTracking()
                viewModel.onEvent(StreamScreenEvent.OnResume)
                if (refreshAfterAddonSettings) {
                    refreshAfterAddonSettings = false
                    viewModel.onEvent(StreamScreenEvent.OnRefresh)
                }
                if (pendingRestoreOnResume) {
                    restoreFocusedStream = true
                    pendingRestoreOnResume = false
                }
            } else if (event == Lifecycle.Event.ON_STOP) {
                // Backgrounded by the external player: playback behind it is healthy,
                // so the stuck-loader timeout must not treat it as stuck.
                viewModel.onHostStopped()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val showOverlay = !uiState.autoPlayDecided || uiState.showDirectAutoPlayOverlay || uiState.externalPlayerOverlayVisible

    StreamReleaseHost {
        val externalOwnsOverlay = showOverlay && viewModel.externalAutoNextOverlay.collectAsStateWithLifecycle().value != null
        if (!externalOwnsOverlay) {
            // Keep the request and its decoded painter alive while the autoplay decision arrives.
            StreamBackdrop(
                backdrop = uiState.backdrop,
                poster = uiState.poster,
                style = if (showOverlay && uiState.autoPlayDecided) StreamBackdropStyle.PlayerLoading else StreamBackdropStyle.Picker,
            )
        }
        if (showOverlay && !externalOwnsOverlay) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomStart) {
                MediaLoadingCapsule(
                    title = uiState.title,
                    message = if (uiState.autoPlayDecided) uiState.directAutoPlayMessage else stringResource(R.string.stream_finding_source),
                    progress = uiState.directAutoPlayProgress.takeIf { uiState.autoPlayDecided },
                )
            }
        }
        if (!showOverlay) {
            val pickerWeight = if (LocalDensity.current.fontScale > 1.2f) 0.74f else 0.65f
            Row(
                modifier = Modifier.fillMaxSize()
            ) {
                // Left side - Title/Logo (centered vertically)
                LeftContentSection(
                    title = uiState.title,
                    logo = uiState.logo?.takeUnless { it.isPlaceholder() },
                    isEpisode = uiState.isEpisode,
                    season = uiState.season,
                    episode = uiState.episode,
                    episodeName = uiState.episodeName,
                    runtime = uiState.runtime,
                    genres = uiState.genres,
                    year = uiState.year,
                    modifier = Modifier
                        .weight(1f - pickerWeight)
                        .fillMaxHeight()
                )

                // Right side - Streams container
                RightStreamSection(
                    isLoading = uiState.isLoading,
                    resumeText = resumeText,
                    mediaTitles = remember(uiState.title, uiState.season, uiState.episode, uiState.episodeName) {
                        streamPickerContextTitles(uiState.title, uiState.season, uiState.episode, uiState.episodeName)
                    },
                    error = uiState.error,
                    streams = uiState.filteredStreams,
                    availableAddons = uiState.availableAddons,
                    sourceChips = uiState.sourceChips,
                    selectedAddonFilter = uiState.selectedAddonFilter,
                    showFileSizeBadges = streamBadgeSettings.showFileSizeBadges,
                    showAddonLogo = streamBadgeSettings.showAddonLogo,
                    badgePlacement = streamBadgeSettings.badgePlacement,
                    hasBadgeRules = streamBadgeSettings.rules.hasImport,
                    onAddonFilterSelected = { viewModel.onEvent(StreamScreenEvent.OnAddonFilterSelected(it)) },
                    onRefresh = { viewModel.onEvent(StreamScreenEvent.OnRefresh) },
                    sharedStream = sharedStream,
                    partySource = partySource,
                    onSharedStreamSelected = { stream, down -> selectManualStream(stream, down, shared = true) },
                    onStreamSelected = { stream, down, backups, index ->
                        focusedStreamIndex = index
                        // Playback may carry the union of matching sidecars; Back belongs to the displayed row.
                        focusedStreamReturnKey = uiState.filteredStreams.getOrNull(index)?.pickerReturnKey() ?: stream.pickerReturnKey()
                        selectManualStream(stream, down, backups = backups)
                    },
                    focusedStreamIndex = focusedStreamIndex,
                    focusedStreamReturnKey = focusedStreamReturnKey,
                    shouldRestoreFocusedStream = restoreSourceSelection || restoreFocusedStream,
                    onRestoreFocusedStreamHandled = {
                        restoreFocusedStream = false
                        pendingRestoreOnResume = false
                        if (restoreSourceSelection) {
                            onSourceSelectionRestoreHandled()
                        }
                    },
                    onRetry = { viewModel.onEvent(StreamScreenEvent.OnRetry) },
                    onOpenAddons = {
                        refreshAfterAddonSettings = true
                        onOpenAddons()
                    },
                    onExpandStreams = { viewModel.expandFilteredStreamsIfNeeded() },
                    modifier = Modifier
                        .weight(pickerWeight)
                        .fillMaxHeight()
                )
            }
        }

        // Player choice dialog for "Ask every time" preference
        if (showPlayerChoiceDialog && pendingPlaybackInfo != null) {
            PlayerChoiceDialog(
                onInternalSelected = {
                    showPlayerChoiceDialog = false
                    pendingPlaybackInfo?.let { launchInternalPlayer(it) }
                    pendingPlaybackInfo = null
                },
                onExternalSelected = {
                    showPlayerChoiceDialog = false
                    pendingPlaybackInfo?.let { info ->
                        if (info.url != null || info.isTorrent) {
                            launchExternalPlayer(info)
                        }
                    }
                    pendingPlaybackInfo = null
                },
                onDismiss = {
                    manualSelection.finish(VodStage.CANCELED)
                    showPlayerChoiceDialog = false
                    pendingPlaybackInfo = null
                }
            )
        }

        if (showP2pConsentDialog && pendingTorrentPlaybackInfo != null) {
            P2pConsentDialog(
                onEnableP2p = {
                    viewModel.enableP2p()
                    showP2pConsentDialog = false
                    val info = pendingTorrentPlaybackInfo!!
                    pendingTorrentPlaybackInfo = null
                    routePlayback(info)
                },
                onDismiss = {
                    manualSelection.finish(VodStage.CANCELED)
                    showP2pConsentDialog = false
                    pendingTorrentPlaybackInfo = null
                    // Cancelled P2P consent — fall back to manual stream selection
                    viewModel.onEvent(StreamScreenEvent.OnAutoPlayConsumed)
                }
            )
        }

    }
}

internal enum class StreamBackdropStyle { Party, Picker, PlayerLoading }

@Composable
internal fun StreamBackdrop(
    backdrop: String?,
    isLoading: Boolean = false,
    modifier: Modifier = Modifier,
    poster: String? = null,
    style: StreamBackdropStyle = StreamBackdropStyle.Party,
) {
    val context = LocalContext.current
    val colors = NuvioTheme.colors
    val imageModifier = if (style == StreamBackdropStyle.Party) {
        val imageAlpha by animateFloatAsState(
            if (isLoading) 0.7f else 0.5f,
            animationSpec = tween(500), label = "backdrop_image_alpha",
        )
        Modifier.fillMaxSize().graphicsLayer { alpha = imageAlpha }
    } else {
        Modifier.fillMaxSize()
    }
    val artwork = remember(backdrop, poster) {
        listOfNotNull(backdrop, poster).filterNot { it.isBlank() || it.isPlaceholder() }.distinct()
    }
    var artworkIndex by remember(artwork) { mutableIntStateOf(0) }
    val currentArtwork = artwork.getOrNull(artworkIndex)
    val image = remember(context, currentArtwork) {
        currentArtwork?.let { ImageRequest.Builder(context).data(it).crossfade(false).build() }
    }

    val playerLoading = style == StreamBackdropStyle.PlayerLoading
    Box(modifier.fillMaxSize().background(if (playerLoading) KinnoPetrol.Ground else colors.Background)) {
        if (image != null) {
            AsyncImage(
                model = image,
                contentDescription = null,
                modifier = imageModifier,
                onError = { if (artwork.getOrNull(artworkIndex) == currentArtwork) artworkIndex++ },
                contentScale = ContentScale.Crop,
                alignment = if (style == StreamBackdropStyle.Picker) Alignment.Center else Alignment.TopEnd
            )
        }
        if (playerLoading) return@Box
        // Keep the art visible around the title while protecting text and focus on bright stills.
        Box(Modifier.fillMaxSize().drawWithCache {
            val tint = colors.Background
            val wash = if (style == StreamBackdropStyle.Picker) {
                Brush.horizontalGradient(
                    0f to tint.copy(alpha = 0.68f),
                    0.26f to tint.copy(alpha = 0.45f),
                    0.56f to tint.copy(alpha = 0.30f),
                    1f to tint.copy(alpha = 0.80f),
                    endX = size.width
                )
            } else {
                Brush.horizontalGradient(
                    0f to tint, 0.15f to tint.copy(alpha = 0.85f),
                    0.30f to tint.copy(alpha = 0.40f), 0.50f to tint.copy(alpha = 0.15f),
                    0.70f to tint.copy(alpha = 0.40f), 0.85f to tint.copy(alpha = 0.85f),
                    1f to tint, endX = size.width
                )
            }
            onDrawBehind { drawRect(wash) }
        })
    }
}

@Composable
private fun LeftContentSection(
    title: String,
    logo: String?,
    isEpisode: Boolean,
    season: Int?,
    episode: Int?,
    episodeName: String?,
    runtime: Int?,
    genres: String?,
    year: String?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var logoLoadFailed by remember(logo) { mutableStateOf(false) }
    val compactMetadata = LocalDensity.current.fontScale > 1.2f
    val logoModel = remember(context, logo) {
        logo?.let { image ->
            ImageRequest.Builder(context)
                .data(image)
                .crossfade(false)
                .build()
        }
    }
    val infoText = remember(genres, year, compactMetadata) {
        if (compactMetadata) year.orEmpty() else listOfNotNull(genres, year).joinToString(" • ")
    }
    Box(
        modifier = modifier.padding(
            start = if (compactMetadata) NuvioTheme.spacing.xl else NuvioTheme.spacing.xxxl,
            end = if (compactMetadata) NuvioTheme.spacing.sm else NuvioTheme.spacing.xl
        ),
        contentAlignment = Alignment.CenterStart
    ) {
        Column(
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth(if (compactMetadata || logoModel == null || logoLoadFailed) 1f else 0.8f)
        ) {
            if (logoModel != null && !logoLoadFailed) {
                AsyncImage(
                    model = logoModel,
                    contentDescription = title,
                    onError = { logoLoadFailed = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(78.dp),
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.Center
                )
            } else {
                Text(
                    text = title,
                    style = if (compactMetadata) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
                    color = NuvioTheme.colors.TextPrimary,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }

            // Show episode info or movie info
            if (isEpisode && season != null && episode != null) {
                // Episode info
                Spacer(modifier = Modifier.height(NuvioTheme.spacing.sm))
                Text(
                    text = stringResource(R.string.stream_episode_label, season, episode),
                    style = MaterialTheme.typography.titleLarge,
                    color = NuvioTheme.extendedColors.textSecondary,
                    textAlign = TextAlign.Center
                )
                if (episodeName != null) {
                    Spacer(modifier = Modifier.height(NuvioTheme.spacing.xs))
                    Text(
                        text = episodeName.localizeEpisodeTitle(LocalContext.current),
                        style = MaterialTheme.typography.bodyLarge,
                        color = NuvioTheme.colors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
                if (runtime != null) {
                    Spacer(modifier = Modifier.height(NuvioTheme.spacing.xs))
                    val runtimeText = if (runtime >= 60) {
                        val hours = runtime / 60
                        val mins = runtime % 60
                        if (mins > 0) "${hours}h ${mins}m" else "${hours}h"
                    } else {
                        "${runtime}m"
                    }
                    Text(
                        text = runtimeText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = NuvioTheme.extendedColors.textSecondary,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                if (infoText.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(NuvioTheme.spacing.sm))
                    Text(
                        text = infoText,
                        style = MaterialTheme.typography.bodyLarge,
                        color = NuvioTheme.extendedColors.textSecondary,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun RightStreamSection(
    isLoading: Boolean,
    resumeText: String?,
    mediaTitles: Set<String>,
    error: String?,
    streams: List<Stream>,
    availableAddons: List<String>,
    sourceChips: List<SourceChipItem>,
    selectedAddonFilter: String?,
    showFileSizeBadges: Boolean,
    showAddonLogo: Boolean,
    badgePlacement: StreamBadgePlacement,
    hasBadgeRules: Boolean = false,
    onAddonFilterSelected: (String?) -> Unit,
    onRefresh: () -> Unit,
    sharedStream: SharedStream?,
    partySource: PartySource?,
    onSharedStreamSelected: (Stream, Long?) -> Unit,
    onStreamSelected: (Stream, Long?, List<Stream>, Int) -> Unit,
    focusedStreamIndex: Int,
    focusedStreamReturnKey: String?,
    shouldRestoreFocusedStream: Boolean,
    onRestoreFocusedStreamHandled: () -> Unit,
    onRetry: () -> Unit,
    onOpenAddons: () -> Unit,
    onExpandStreams: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val isRtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    var userMovedFromFirstResult by remember { mutableStateOf(shouldRestoreFocusedStream) }
    val scope = rememberCoroutineScope()
    var focusJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val orderedAddonNames = remember(availableAddons, sourceChips) {
        buildList {
            addAll(availableAddons)
            sourceChips.forEach { if (it.name !in this) add(it.name) }
        }
    }
    val showSourceFilters = availableAddons.distinct().size > 1
    val refreshing = isLoading || sourceChips.any { it.status == SourceChipStatus.LOADING }
    val refresh = {
        userMovedFromFirstResult = false
        onRefresh()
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
    val chipListState = rememberLazyListState()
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

    LaunchedEffect(shouldRestoreFocusedStream) {
        if (shouldRestoreFocusedStream) {
            userMovedFromFirstResult = true
        }
    }
    fun requestChipFocus(index: Int) {
        if (!showSourceFilters) {
            userMovedFromFirstResult = true
            refreshFocusRequester.requestFocus()
            return
        }
        if (index !in chipFocusRequesters.indices) return
        userMovedFromFirstResult = true
        focusJob?.cancel()
        focusJob = scope.coroutineLaunch {
            withFrameNanos { }
            chipListState.focusChip(index, chipFocusRequesters)
        }
    }

    StreamPickerPanel(
        modifier = modifier.padding(top = NuvioTheme.spacing.xl, end = NuvioTheme.spacing.xxl, bottom = NuvioTheme.spacing.xl)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = NuvioTheme.spacing.sm),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.sources_title),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.headlineSmall,
                color = NuvioTheme.colors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            resumeText?.let { text ->
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                    color = NuvioTheme.colors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(0.5f).wrapContentWidth(Alignment.End)
                )
            }
            if (!showSourceFilters) RefreshFilterChip(
                onClick = refresh,
                isLoading = refreshing,
                modifier = Modifier.focusRequester(refreshFocusRequester)
            )
        }

        if (showSourceFilters) {
            Box(modifier = Modifier.heightIn(min = NuvioTheme.spacing.huge)) {
                AddonFilterChips(
                    addons = availableAddons,
                    sourceChips = sourceChips,
                    selectedAddon = selectedAddonFilter,
                    isStillFetching = refreshing,
                    onRefresh = refresh,
                    onAddonSelected = {
                        userMovedFromFirstResult = true
                        onAddonFilterSelected(it)
                    },
                    externalFocusRequesters = chipFocusRequesters,
                    externalOrderedNames = orderedAddonNames,
                    chipListState = chipListState,
                    debugTag = "StreamScreen"
                )
            }
        }

        Spacer(
            Modifier.fillMaxWidth()
                .padding(horizontal = NuvioTheme.spacing.sm)
                .height(NuvioTheme.spacing.hairline)
                .background(NuvioTheme.colors.Border.copy(alpha = 0.55f))
        )

        // Streams / loading / error / empty
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center
        ) {
            when {
                sharedStream == null && isLoading -> {
                    LoadingState(showAddonLogo = showAddonLogo)
                }
                sharedStream == null && error != null -> {
                    ErrorState(
                        message = error,
                        onRetry = onRetry,
                        onOpenAddons = onOpenAddons
                    )
                }
                sharedStream == null && streams.isEmpty() -> {
                    EmptyState(onOpenAddons)
                }
                else -> {
                    StreamsList(
                        streams = streams,
                        mediaTitles = mediaTitles,
                        sharedStream = sharedStream,
                        partySource = partySource,
                        onSharedStreamSelected = onSharedStreamSelected,
                        onStreamSelected = onStreamSelected,
                        focusedStreamIndex = focusedStreamIndex,
                        focusedStreamReturnKey = focusedStreamReturnKey,
                        shouldRestoreFocusedStream = shouldRestoreFocusedStream,
                        awaitingProviderResults = refreshing,
                        onRestoreFocusedStreamHandled = onRestoreFocusedStreamHandled,
                        initialFocusPending = if (!isLoading && !shouldRestoreFocusedStream &&
                            selectedAddonFilter == null && !userMovedFromFirstResult) {
                            { !userMovedFromFirstResult }
                        } else null,
                        availableAddons = availableAddons,
                        selectedAddonFilter = selectedAddonFilter,
                        showFileSizeBadges = showFileSizeBadges,
                        showAddonLogo = showAddonLogo,
                        badgePlacement = badgePlacement,
                        hasBadgeRules = hasBadgeRules,
                        onAddonFilterSelected = { onAddonFilterSelectedGuarded(it) },
                        orderedAddonNames = if (showSourceFilters) orderedAddonNames else emptyList(),
                        onRequestChipFocus = { requestChipFocus(it) },
                        onUserNavigatedFromFirstResult = {
                            userMovedFromFirstResult = true
                        },
                        onReleaseUnavailable = { refreshFocusRequester.requestFocus() },
                        onExpandStreams = onExpandStreams
                    )
                }
            }
        }
    }
}

private suspend fun LazyListState.scrollToStartIfNeeded() {
    if (firstVisibleItemIndex != 0 || firstVisibleItemScrollOffset != 0) scrollToItem(0)
}

@Composable
private fun StreamPickerPanel(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    val radius = NuvioTheme.radii.xl
    Column(modifier.fillMaxSize().clip(RoundedCornerShape(radius)).tvSmokedSurface(radius)
        .padding(NuvioTheme.spacing.md), content = content)
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun LoadingState(showAddonLogo: Boolean = true) {
    StreamsSkeletonList(showAddonLogo = showAddonLogo)
}

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ErrorState(
    message: String,
    onRetry: () -> Unit,
    onOpenAddons: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.padding(NuvioTheme.spacing.xxl)
    ) {
        Icon(
            imageVector = Icons.Default.Warning,
            contentDescription = null,
            modifier = Modifier.size(NuvioTheme.spacing.xxxl),
            tint = NuvioTheme.colors.Error
        )

        Spacer(modifier = Modifier.height(NuvioTheme.spacing.lg))

        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = NuvioTheme.extendedColors.textSecondary,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(NuvioTheme.spacing.xl))

        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)) {
            StreamAction(label = stringResource(R.string.stream_retry), onClick = onRetry)
            StreamAction(label = stringResource(R.string.web_manage_addons_title), onClick = onOpenAddons)
        }
    }
}

@Composable
private fun EmptyState(onOpenAddons: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.padding(NuvioTheme.spacing.xxl)
    ) {
        Text(
            text = stringResource(R.string.stream_no_streams),
            style = MaterialTheme.typography.bodyLarge,
            color = NuvioTheme.extendedColors.textSecondary,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(NuvioTheme.spacing.md))

        Text(
            text = stringResource(R.string.stream_no_streams_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = NuvioTheme.extendedColors.textSecondary,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(NuvioTheme.spacing.lg))
        StreamAction(label = stringResource(R.string.set_up_playback), onClick = onOpenAddons)
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun StreamsList(
    streams: List<Stream>,
    mediaTitles: Set<String>,
    sharedStream: SharedStream?,
    partySource: PartySource?,
    onSharedStreamSelected: (Stream, Long?) -> Unit,
    onStreamSelected: (Stream, Long?, List<Stream>, Int) -> Unit,
    focusedStreamIndex: Int = 0,
    focusedStreamReturnKey: String? = null,
    shouldRestoreFocusedStream: Boolean = false,
    awaitingProviderResults: Boolean = false,
    onRestoreFocusedStreamHandled: () -> Unit = {},
    initialFocusPending: (() -> Boolean)? = null,
    availableAddons: List<String> = emptyList(),
    selectedAddonFilter: String? = null,
    showFileSizeBadges: Boolean = true,
    showAddonLogo: Boolean = true,
    badgePlacement: StreamBadgePlacement = StreamBadgePlacement.BOTTOM,
    hasBadgeRules: Boolean = false,
    onAddonFilterSelected: (String?) -> Unit = {},
    orderedAddonNames: List<String> = emptyList(),
    onRequestChipFocus: (Int) -> Unit = {},
    onUserNavigatedFromFirstResult: () -> Unit = {},
    onFocusedStreamKeyChanged: (String?) -> Unit = {},
    onReleaseUnavailable: () -> Unit = {},
    onExpandStreams: () -> Unit = {}
) {
    val isRtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val lastKeyRepeatDispatchRef = remember { java.util.concurrent.atomic.AtomicLong(0L) }
    val restoreFocusRequester = remember { FocusRequester() }
    val restorePending by rememberUpdatedState(shouldRestoreFocusedStream)
    val streamListState = rememberLazyListState()
    val sourceKeys = remember(streams) {
        val seen = mutableMapOf<String, Int>()
        streams.map { stream ->
            val base = stream.pickerReturnKey()
            val occurrence = seen.getOrDefault(base, 0)
            seen[base] = occurrence + 1
            if (occurrence == 0) base else "$base:$occurrence"
        }
    }
    val rows = remember(streams, partySource) {
        groupStreamPickerRows(streams) { partySource?.matches(it) == true }
    }
    val streamKeys = remember(rows, sourceKeys) { rows.map { sourceKeys[it.primaryIndex] } }
    val firstStreamKey = streamKeys.firstOrNull()
    val streamFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    remember(streamKeys) {
        val validKeys = streamKeys.toHashSet()
        streamFocusRequesters.keys.retainAll(validKeys)
    }
    var firstCardHasFocus by remember(firstStreamKey) { mutableStateOf(false) }
    val sharedFocusRequester = remember { FocusRequester() }
    var sharedCardHasFocus by remember { mutableStateOf(false) }
    val partySourceLabel = stringResource(R.string.party_source)

    var focusedStreamKey by remember { mutableStateOf<String?>(null) }
    val sharedItemKey = "party_shared_stream"
    var infoStreamKey by remember(selectedAddonFilter) { mutableStateOf<String?>(null) }
    val releaseHost = LocalStreamReleaseHost.current
    val prevStreamKeysRef = remember { mutableStateOf(streamKeys) }

    LaunchedEffect(streamKeys) {
        val prevKeys = prevStreamKeysRef.value
        prevStreamKeysRef.value = streamKeys
        val key = focusedStreamKey
        if (key != null && prevKeys !== streamKeys) {
            val oldIndex = prevKeys.indexOf(key)
            val sourceIndex = sourceKeys.indexOf(key)
            val newIndex = rows.indexOfFirst { sourceIndex in it.streamIndices }
            val newKey = streamKeys.getOrNull(newIndex)
            if ((oldIndex > 0 || key == infoStreamKey) && newKey != null && (oldIndex != newIndex || key != newKey)) {
                val shift = newIndex - oldIndex
                val correctedFirst = (streamListState.firstVisibleItemIndex + shift)
                    .coerceIn(0, (streamKeys.size - 1).coerceAtLeast(0))
                try {
                    streamListState.scrollToItem(correctedFirst, streamListState.firstVisibleItemScrollOffset)
                } catch (_: Exception) { }
                withFrameNanos { }
                if (infoStreamKey == null) runCatching { streamFocusRequesters[newKey]?.requestFocus() }
            }
        }
    }

    // Reset scroll position to the top when the addon filter changes (#2538).
    LaunchedEffect(selectedAddonFilter) {
        streamListState.scrollToStartIfNeeded()
    }

    val sharedStreamUrl = sharedStream?.stream?.url
    LaunchedEffect(sharedStreamUrl) {
        if (sharedStreamUrl == null || shouldRestoreFocusedStream) return@LaunchedEffect
        streamListState.scrollToStartIfNeeded()
        repeat(30) {
            if (sharedCardHasFocus || sharedFocusRequester.requestFocusIfAttached()) return@LaunchedEffect
            withFrameNanos { }
        }
    }

    val restoreIndex = remember(shouldRestoreFocusedStream, focusedStreamIndex, focusedStreamReturnKey, streams, rows, awaitingProviderResults) {
        if (!shouldRestoreFocusedStream) null else streams.pickerReturnIndex(focusedStreamIndex, focusedStreamReturnKey,
            allowPositionFallback = !awaitingProviderResults)?.let { sourceIndex ->
            rows.indexOfFirst { sourceIndex in it.streamIndices }.takeIf { it >= 0 }
        }
    }
    val restoreKey = restoreIndex?.let(streamKeys::get)
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val entryKey = firstStreamKey.takeIf {
        initialFocusPending != null && !firstCardHasFocus && windowFocused && !restorePending && sharedStream == null &&
            infoStreamKey == null && releaseHost.sheet == null
    }
    val currentEntryKey by rememberUpdatedState(entryKey)
    val stillPending by rememberUpdatedState(initialFocusPending)
    fun needsEntryFocus(key: String): Boolean =
        currentEntryKey == key && !restorePending && infoStreamKey == null && releaseHost.sheet == null &&
            !firstCardHasFocus && stillPending?.invoke() == true
    LaunchedEffect(entryKey) {
        val key = entryKey ?: return@LaunchedEffect
        // A provider can insert an entire shelf ahead of the old lazy-list anchor.
        // Recover from the list itself: the new first row may not even be composed.
        repeat(30) {
            withFrameNanos { }
            if (!needsEntryFocus(key)) return@LaunchedEffect
            if (streamListState.layoutInfo.visibleItemsInfo.firstOrNull()?.key != key) {
                streamListState.scrollToItem(0)
            }
            if (!needsEntryFocus(key) || streamFocusRequesters[key]?.requestFocusIfAttached() == true) {
                return@LaunchedEffect
            }
        }
    }
    LaunchedEffect(shouldRestoreFocusedStream, restoreKey, restoreIndex, awaitingProviderResults, windowFocused, sharedStream != null) {
        if (!shouldRestoreFocusedStream) return@LaunchedEffect
        if (restoreIndex == null || restoreKey == null) {
            if (!awaitingProviderResults) onRestoreFocusedStreamHandled()
            return@LaunchedEffect
        }
        if (!windowFocused) return@LaunchedEffect
        // The party's shared-source card occupies an extra lazy-list item before the ordinary rows.
        streamListState.scrollToItem(restoreIndex + if (sharedStream == null) 0 else 1)
        snapshotFlow { streamListState.layoutInfo.visibleItemsInfo.any { it.key == restoreKey } }.first { it }
        if (restoreFocusRequester.requestFocusAfterFrames(frames = 0)) onRestoreFocusedStreamHandled()
    }

    // Load more streams when scrolling near the bottom of the current page.
    val lastVisibleIndex = remember(streamListState) {
        androidx.compose.runtime.derivedStateOf {
            streamListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
        }
    }
    LaunchedEffect(lastVisibleIndex.value, streams.size, rows.size) {
        if (lastVisibleIndex.value >= rows.size - 20) {
            onExpandStreams()
        }
    }

    // Parse each edition at most once, including repeated focus changes in a long source list.
    val detailsByKey = remember(streams, rows, streamKeys) {
        rows.mapIndexed { index, row ->
            streamKeys[index] to lazy(LazyThreadSafetyMode.NONE) {
                streams[row.primaryIndex].pickerReleaseDetails(hasBackupHint = row.backupIndices.isNotEmpty())
            }
        }.toMap()
    }
    val sharedDetails = remember(sharedStream?.stream) { sharedStream?.stream?.pickerReleaseDetails() }
    val hasTechnicalDetails = remember(detailsByKey, sharedDetails) {
        sharedDetails != null || detailsByKey.values.any { it.value != null }
    }
    Column(Modifier.fillMaxSize()) {
        LazyColumn(
            state = streamListState,
            modifier = Modifier
                .fillMaxWidth().weight(1f)
                .onPreviewKeyEvent { event ->
                    if (event.nativeKeyEvent.action == KeyEvent.ACTION_DOWN &&
                        (event.key == Key.DirectionDown || event.key == Key.DirectionUp ||
                            event.key == Key.DirectionLeft || event.key == Key.DirectionRight)) {
                        onUserNavigatedFromFirstResult()
                    }
                    false
                }
                .onKeyEvent { event ->
                    if (event.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) {
                        return@onKeyEvent false
                    }

                    // Throttle rapid key repeats (long-press)
                    if (event.nativeKeyEvent.repeatCount > 0) {
                        val now = android.os.SystemClock.uptimeMillis()
                        if (now - lastKeyRepeatDispatchRef.get() < 112L) {
                            return@onKeyEvent true
                        }
                        lastKeyRepeatDispatchRef.set(now)
                    }
                    if (orderedAddonNames.isEmpty()) return@onKeyEvent false
                    val allOptions = listOf<String?>(null) + orderedAddonNames
                    val currentIdx = allOptions.indexOf(selectedAddonFilter)
                    val delta = when (event.key) {
                        Key.DirectionLeft -> if (isRtl) 1 else -1
                        Key.DirectionRight -> if (isRtl) -1 else 1
                        else -> return@onKeyEvent false
                    }
                    val nextIndex = currentIdx + delta
                    if (nextIndex in allOptions.indices) onAddonFilterSelected(allOptions[nextIndex])
                    true
                },
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs + NuvioTheme.spacing.xxs),
            contentPadding = PaddingValues(horizontal = NuvioTheme.spacing.sm, vertical = NuvioTheme.spacing.sm)
        ) {
            sharedStream?.let { shared ->
                item(key = sharedItemKey) {
                    Column(
                        modifier = Modifier.padding(vertical = NuvioTheme.spacing.xs),
                        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
                    ) {
                        Text(
                            text = stringResource(R.string.party_shared_by, shared.hostName),
                            style = MaterialTheme.typography.labelLarge,
                            color = NuvioTheme.colors.TextSecondary,
                            modifier = Modifier.padding(start = NuvioTheme.spacing.xs)
                        )
                        StreamProviderHeader(streamProviderHeader(shared.stream), shared.stream.addonLogo.takeIf { showAddonLogo })
                        StreamCard(
                            stream = shared.stream,
                            mediaTitles = mediaTitles,
                            showFileSizeBadges = showFileSizeBadges,
                            badgePlacement = badgePlacement,
                            onClick = { down -> onSharedStreamSelected(shared.stream, down) },
                            onLongClick = if (sharedDetails?.filename != null) ({ infoStreamKey = sharedItemKey }) else null,
                            focusRequester = sharedFocusRequester,
                            onFocusChanged = { focused ->
                                sharedCardHasFocus = focused
                                if (focused) onFocusedStreamKeyChanged(sharedItemKey)
                            },
                            onUpKey = {
                                val idx = if (selectedAddonFilter == null) 1
                                          else orderedAddonNames.indexOf(selectedAddonFilter) + 2
                                onRequestChipFocus(idx)
                            },
                            outlined = true
                        )
                    }
                }
            }
            itemsIndexed(rows, key = { index, _ ->
                streamKeys[index]
            }) { index, row ->
                val stream = streams[row.primaryIndex]
                val previous = rows.getOrNull(index - 1)?.let { streams[it.primaryIndex] }
                val rowRequester = if (shouldRestoreFocusedStream && index == restoreIndex) restoreFocusRequester
                    else streamFocusRequesters.getOrPut(streamKeys[index]) { FocusRequester() }
                val rowKey = streamKeys[index]
                Column(
                    modifier = if (index == 0 && rowKey == entryKey) Modifier.onGloballyPositioned {
                        if (needsEntryFocus(rowKey)) rowRequester.requestFocusIfAttached()
                    } else Modifier,
                    verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
                ) {
                    val groupByAddon = selectedAddonFilter == null && availableAddons.size > 1
                    val header = remember(stream, previous, groupByAddon) { streamProviderHeader(stream, previous, groupByAddon) }
                    StreamProviderHeader(header, stream.addonLogo.takeIf { showAddonLogo })
                    val isPartySource = partySource?.matches(stream) == true
                    StreamCard(
                        stream = stream,
                        mediaTitles = mediaTitles,
                        showFileSizeBadges = showFileSizeBadges,
                        badgePlacement = badgePlacement,
                        reserveBadgeSpace = hasBadgeRules && stream.badges.isEmpty(),
                        label = partySourceLabel.takeIf { isPartySource },
                        availableBackups = row.backupIndices.size,
                        onLongClick = if (row.backupIndices.isNotEmpty() || detailsByKey.getValue(streamKeys[index]).value?.filename != null) {
                            {
                                onUserNavigatedFromFirstResult()
                                infoStreamKey = rowKey
                            }
                        } else null,
                        onClick = { down ->
                            onUserNavigatedFromFirstResult()
                            val backups = row.backupIndices.map { streams[it].withPickerSidecarsFrom(streams) }
                            onStreamSelected(stream.withPickerSidecarsFrom(streams), down, backups, row.primaryIndex)
                        },
                        focusRequester = rowRequester,
                        onFocusChanged = { focused ->
                            if (focused) {
                                focusedStreamKey = streamKeys.getOrNull(index)
                                onFocusedStreamKeyChanged(focusedStreamKey)
                            }
                            if (index == 0) {
                                firstCardHasFocus = focused
                            }
                        },
                        onUpKey = if (index == 0 && sharedStream == null) {
                            {
                                val idx = if (selectedAddonFilter == null) 1 else orderedAddonNames.indexOf(selectedAddonFilter) + 2
                                onRequestChipFocus(idx)
                            }
                        } else null
                    )
                }
            }
        }
        if (hasTechnicalDetails) {
            SelectedSourceDetails {
                if (sharedCardHasFocus) sharedDetails
                else (focusedStreamKey?.let(detailsByKey::get) ?: firstStreamKey?.let(detailsByKey::get))?.value
            }
        }
    }
    val infoRow = infoStreamKey?.let(streamKeys::indexOf)?.let(rows::getOrNull)
    val primary = if (infoStreamKey == sharedItemKey) sharedStream?.stream else infoRow?.let { streams[it.primaryIndex] }
    if (primary != null) {
        val backupIndices = infoRow?.backupIndices.orEmpty()
        val dismiss: () -> Unit = {
            val origin = infoStreamKey
            // Restore the row during Back dispatch, before the next D-pad event enters the window.
            releaseHost.sheet = null
            infoStreamKey = null
            val requester = if (origin == sharedItemKey) sharedFocusRequester else streamFocusRequesters[origin]
            runCatching { requester?.requestFocus() }
        }
        PresentStreamRelease {
            StreamReleaseDialog(
                primary = primary,
                backups = backupIndices.map { streams[it] },
                onSelect = { backupIndex ->
                    dismiss()
                    val sourceIndex = backupIndices[backupIndex]
                    onStreamSelected(streams[sourceIndex].withPickerSidecarsFrom(streams), null, emptyList(), sourceIndex)
                },
                onDismiss = dismiss
            )
        }
    } else if (infoStreamKey != null) {
        LaunchedEffect(infoStreamKey) {
            infoStreamKey = null
            onReleaseUnavailable()
        }
    }
}

private data class PickerReleaseDetails(val filename: String, val hasBackupHint: Boolean)

private val pickerChipShape = RoundedCornerShape(5.dp)
private val pickerChipFill = KinnoPetrol.Ivory.copy(alpha = 0.08f)
private val pickerChipText = KinnoPetrol.Ivory.copy(alpha = 0.84f)

private fun Stream.pickerReleaseDetails(hasBackupHint: Boolean = false): PickerReleaseDetails? {
    return pickerDisplayFilename()?.let { PickerReleaseDetails(it, hasBackupHint) }
}

@Composable
private fun SelectedSourceDetails(selected: () -> PickerReleaseDetails?) {
    var displayed by remember {
        mutableStateOf(androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation { selected() })
    }
    val liveSelection by rememberUpdatedState(selected)
    LaunchedEffect(Unit) {
        snapshotFlow { liveSelection() }.collectLatest { next ->
            if (next != displayed) {
                if (next == null) displayed = null
                else {
                    withFrameNanos { }
                    // Finish the draw which paints the new ring before shaping its footer.
                    withContext(Dispatchers.Main) { if (liveSelection() == next) displayed = next }
                }
            }
        }
    }
    val details = displayed
    val style = MaterialTheme.typography.bodyMedium
    val height = with(LocalDensity.current) { style.lineHeight.toDp() * 3 + 12.dp }
    Column(
        modifier = Modifier.fillMaxWidth().height(height).testTag("stream_selected_details")
            .padding(horizontal = NuvioTheme.spacing.lg)
            .then(if (details != null) Modifier.drawBehind {
                drawLine(KinnoPetrol.Ivory.copy(alpha = 0.14f), Offset(0f, 0.5f), Offset(size.width, 0.5f))
            } else Modifier)
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.Center
    ) {
        if (details != null) {
            val title = stringResource(R.string.cd_stream_info)
            // The hint depends on actual localized text metrics. Measure the filename before
            // composing the header so a clipped release needs only one layout pass.
            val overflow = remember { java.util.concurrent.atomic.AtomicBoolean() }
            SubcomposeLayout(Modifier.fillMaxWidth()) { constraints ->
                val lineConstraints = constraints.copy(minHeight = 0)
                val filename = details.filename.let { value ->
                    subcompose("filename") {
                        Text(value, modifier = Modifier.fillMaxWidth(), maxLines = 2, overflow = TextOverflow.Ellipsis,
                            style = style, color = NuvioTheme.colors.TextSecondary,
                            onTextLayout = { overflow.set(it.hasVisualOverflow) })
                    }.single().measure(lineConstraints)
                }
                val showHint = overflow.get() && !details.hasBackupHint
                val header = subcompose("heading") {
                    Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
                        Text(title, modifier = Modifier.weight(1f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis, style = style.copy(fontWeight = FontWeight.SemiBold),
                            color = NuvioTheme.colors.TextPrimary)
                        if (showHint) Text(stringResource(R.string.stream_hold_ok_for_backups), style = style,
                            color = NuvioTheme.colors.TextSecondary)
                    }
                }.single().measure(lineConstraints)
                layout(constraints.maxWidth, (header.height + filename.height).coerceAtMost(constraints.maxHeight)) {
                    header.placeRelative(0, 0)
                    filename.placeRelative(0, header.height)
                }
            }
        }
    }
}

@Composable
internal fun StreamProviderHeader(sourceName: String?, logoUrl: String? = null) {
    sourceName?.let { sourceName ->
        Row(
            modifier = Modifier.padding(start = NuvioTheme.spacing.lg, top = NuvioTheme.spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!logoUrl.isNullOrBlank()) {
                AsyncImage(
                    model = logoUrl,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    contentScale = ContentScale.Fit
                )
            }
            Text(
                text = sourceName,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    textDirection = sourceName.contentTextDirection()
                ),
                color = NuvioTheme.colors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
private val activationKeys = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)
private class StreamSelectionPress(val keyCode: Int, val downTime: Long)

internal fun streamPickerContextTitles(
    title: String,
    season: Int?,
    episode: Int?,
    episodeTitle: String?
): Set<String> = buildSet {
    val mediaTitle = title.trim()
    val episodeName = episodeTitle.orEmpty().trim()
    if (mediaTitle.isNotEmpty()) add(mediaTitle)
    if (episodeName.isNotEmpty()) add(episodeName)
    if (mediaTitle.isNotEmpty() && season != null && episode != null) {
        val seasonCode = season.toString().padStart(2, '0')
        val episodeCode = episode.toString().padStart(2, '0')
        val seriesEpisode = "$mediaTitle S${seasonCode}E$episodeCode"
        add(seriesEpisode)
        if (episodeName.isNotEmpty()) add("$seriesEpisode $episodeName")
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun StreamCard(
    stream: Stream,
    showFileSizeBadges: Boolean,
    badgePlacement: StreamBadgePlacement,
    reserveBadgeSpace: Boolean = false,
    onClick: (Long?) -> Unit,
    focusRequester: FocusRequester? = null,
    onFocusChanged: ((Boolean) -> Unit)? = null,
    onUpKey: (() -> Unit)? = null,
    outlined: Boolean = false,
    label: String? = null,
    availableBackups: Int = 0,
    onLongClick: (() -> Unit)? = null,
    mediaTitles: Set<String> = emptySet(),
    actionTitle: String? = null
) {
    val view = androidx.compose.ui.platform.LocalView.current
    val keyTracker = rememberLongPressKeyTracker()
    val activeDown = remember(stream) { java.util.concurrent.atomic.AtomicReference<StreamSelectionPress?>(null) }
    val latestHold = rememberUpdatedState(onLongClick)
    val hold = remember(activeDown) {
        Runnable { if (activeDown.getAndSet(null) != null) latestHold.value?.invoke() }
    }
    DisposableEffect(view, hold) {
        onDispose { view.removeCallbacks(hold) }
    }
    val unknownStreamLabel = stringResource(R.string.stream_unknown)
    val provider = remember(stream.name, stream.title, stream.description) { stream.pickerDisplayProviderLine() }
    val rowBadges = remember(stream, provider, mediaTitles) { stream.pickerRowBadges(provider, mediaTitles) }
    val sizeBytes = remember(stream, provider, showFileSizeBadges) {
        if (provider == null && showFileSizeBadges) {
            StreamTextSizeParser.effectiveSizeBytes(stream)?.takeIf { it > 0 }
        } else null
    }
    val fileSize = provider?.size ?: sizeBytes?.let { streamFileSizeLabel(it) }
    val backupCount = availableBackups.takeIf { it > 0 && onLongClick != null }
    val backups = backupCount?.let { pluralStringResource(R.plurals.stream_backups, it, it) }
    val hasBadges = fileSize != null || rowBadges.isNotEmpty() || backups != null
    val rowTitle = actionTitle ?: if (!hasBadges && label == null) {
        stream.pluginSourceName?.takeIf(String::isNotBlank)
            ?: stream.addonName.takeIf(String::isNotBlank)
            ?: unknownStreamLabel
    } else null
    var isFocused by remember { mutableStateOf(false) }
    val colors = NuvioTheme.colors
    val focusRing = if (useKinnoPetrol) KinnoPetrol.Amber else colors.FocusRing
    val focusFill = focusRing.copy(alpha = 0.13f).compositeOver(KinnoPetrol.TitleShade)
    val restRing = colors.TextSecondary.copy(alpha = 0.50f)
    val corner = NuvioTheme.radii.md
    val hairline = NuvioTheme.spacing.hairline
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .drawWithCache {
                val radius = corner.toPx()
                val focusStroke = Stroke(2.dp.toPx())
                val restStroke = Stroke(hairline.toPx())
                // Changing the active row only invalidates its paint; content geometry is fixed.
                onDrawBehind {
                    val focused = isFocused
                    if (focused) drawRoundRect(focusFill, cornerRadius = CornerRadius(radius))
                    else drawTvSmokedSurface(radius)
                    if (focused || outlined) {
                        val stroke = if (focused) focusStroke else restStroke
                        val half = stroke.width / 2
                        inset(half) {
                            drawRoundRect(if (focused) focusRing else restRing,
                                cornerRadius = CornerRadius((radius - half).coerceAtLeast(0f)), style = stroke)
                        }
                    }
                }
            }
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .onPreviewKeyEvent { event ->
                val native = event.nativeKeyEvent
                if (native.keyCode !in activationKeys) return@onPreviewKeyEvent false
                if (native.isCanceled) {
                    activeDown.set(null)
                    view.removeCallbacks(hold)
                    return@onPreviewKeyEvent true
                }
                if (native.action == KeyEvent.ACTION_DOWN && native.repeatCount == 0) {
                    activeDown.set(StreamSelectionPress(native.keyCode, native.downTime))
                    view.removeCallbacks(hold)
                    // A Bluetooth remote need not repeat Center while held.
                    if (onLongClick != null) {
                        view.handler.postAtTime(hold, native.downTime + ViewConfiguration.getLongPressTimeout())
                    }
                } else if (activeDown.get()?.keyCode != native.keyCode) return@onPreviewKeyEvent true
                val held = keyTracker.handle(native, { it in activationKeys }) { hold.run() }
                if (native.action == KeyEvent.ACTION_UP) {
                    view.removeCallbacks(hold)
                    val press = activeDown.getAndSet(null)
                    if (!held && press != null) {
                        // Synthetic remotes can timestamp UP independently of DOWN.
                        onClick(SystemClock.elapsedRealtime() - (SystemClock.uptimeMillis() - press.downTime).coerceAtLeast(0))
                    }
                }
                true
            }
            .onFocusChanged {
                if (!it.isFocused) {
                    activeDown.set(null)
                    view.removeCallbacks(hold)
                }
                isFocused = it.isFocused
                onFocusChanged?.invoke(it.isFocused)
            }
            .then(if (onUpKey != null) Modifier.onKeyEvent { event ->
                if (event.nativeKeyEvent.action == KeyEvent.ACTION_DOWN && event.key == Key.DirectionUp) {
                    onUpKey(); true
                } else false
            } else Modifier)
            .combinedClickable(
                interactionSource = null,
                indication = null,
                role = Role.Button,
                onLongClick = onLongClick,
                onClick = { onClick(null) },
            )
    ) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(horizontal = NuvioTheme.spacing.lg, vertical = NuvioTheme.spacing.sm),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs, Alignment.CenterVertically)
        ) {
            if (badgePlacement == StreamBadgePlacement.TOP) {
                StreamPickerBadgeRow(
                    rowBadges, fileSize, showFileSizeBadges, backups, reserveBadgeSpace,
                    showBackupHint = { isFocused },
                )
            }
            if (rowTitle != null || label != null) Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
            ) {
                if (rowTitle != null) {
                    Text(
                        text = rowTitle,
                        modifier = Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = NuvioTheme.colors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (label != null) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = NuvioTheme.colors.Secondary,
                        maxLines = 1
                    )
                }
            }
            if (badgePlacement == StreamBadgePlacement.BOTTOM) {
                StreamPickerBadgeRow(
                    rowBadges, fileSize, showFileSizeBadges, backups, reserveBadgeSpace,
                    showBackupHint = { isFocused },
                )
            }
        }
    }
}


@Composable
private fun StreamReleaseDialog(
    primary: Stream,
    backups: List<Stream>,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val initialFocus = remember { FocusRequester() }
    val filename = remember(primary) { primary.pickerDisplayFilename() }
    val title = stringResource(if (backups.isEmpty()) R.string.stream_info_filename else R.string.stream_backups_title)
    val releaseHost = LocalStreamReleaseHost.current
    BackHandler(onBack = onDismiss)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f))
            .pointerInput(onDismiss) { detectTapGestures { onDismiss() } })
        Column(
            modifier = Modifier.width(if (filename != null) 620.dp else 430.dp)
                .semantics { dialog(); paneTitle = title }
                .focusProperties { onExit = { if (releaseHost.sheet != null) cancelFocusChange() } }
                .focusGroup()
                .onPreviewKeyEvent { event ->
                    val key = event.nativeKeyEvent
                    if (key.keyCode != KeyEvent.KEYCODE_BACK) return@onPreviewKeyEvent false
                    if (key.action == KeyEvent.ACTION_UP && !key.isCanceled) onDismiss()
                    true
                }
                .pointerInput(Unit) { detectTapGestures {} }
                .clip(RoundedCornerShape(NuvioTheme.radii.xl))
                .background(NuvioTheme.colors.BackgroundCard)
                .padding(NuvioTheme.spacing.xl),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = NuvioTheme.colors.TextPrimary
            )
            val edition = remember(primary) {
                primary.pickerProviderLine()?.let { provider ->
                    primary.pickerHeadline(provider, primary.pickerQualityBadges(provider).filter { it.kind in headlineFormats })
                }.orEmpty()
            }
            if (filename != null) {
                ReleaseFilename(filename, Modifier.weight(1f, fill = false))
            } else if (edition.isNotBlank()) {
                Text(edition, style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextSecondary,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (backups.isEmpty()) {
                StreamAction(stringResource(R.string.action_close), onDismiss, Modifier.focusRequester(initialFocus))
            } else LazyColumn(
                modifier = Modifier.heightIn(max = 240.dp),
                contentPadding = PaddingValues(NuvioTheme.spacing.xs),
                verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
            ) {
                itemsIndexed(backups) { index, stream ->
                    val action = if (backups.size == 1) stringResource(R.string.stream_play_backup)
                        else stringResource(R.string.stream_play_numbered_backup, index + 1)
                    val description = remember(primary, stream) { stream.pickerBackupDescription(primary) }
                    KinnoTvButton(
                        modifier = Modifier.fillMaxWidth()
                            .then(if (index == 0) Modifier.focusRequester(initialFocus) else Modifier),
                        onClick = { onSelect(index) },
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            TvText(action, style = MaterialTheme.typography.labelLarge)
                            if (description != null) TvText(description, style = MaterialTheme.typography.bodySmall,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            initialFocus.requestFocus()
        }
    }
}

@Composable
private fun ReleaseFilename(filename: String, modifier: Modifier) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(NuvioTheme.radii.sm)
    Text(
        text = filename, style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextPrimary,
        modifier = modifier.fillMaxWidth().testTag("stream_full_filename")
            .then(if (focused) Modifier.border(2.dp, NuvioTheme.colors.FocusRing, shape) else Modifier)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                if (event.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) {
                    return@onPreviewKeyEvent false
                }
                val direction = when {
                    event.key == Key.DirectionUp && scroll.canScrollBackward -> -1
                    event.key == Key.DirectionDown && scroll.canScrollForward -> 1
                    else -> return@onPreviewKeyEvent false
                }
                scope.coroutineLaunch { scroll.scrollBy(direction * scroll.viewportSize * 0.8f) }
                true
            }
            .focusable(scroll.canScrollForward || scroll.canScrollBackward)
            .padding(NuvioTheme.spacing.xs)
            .verticalScroll(scroll)
    )
}

@Composable
private fun StreamPickerBadgeRow(
    quality: List<StreamPickerBadge>,
    fileSize: String?,
    showFileSizeBadge: Boolean,
    backups: String?,
    reserveSpace: Boolean,
    showBackupHint: () -> Boolean,
) {
    if (quality.isEmpty() && fileSize == null && backups == null) {
        if (reserveSpace) Spacer(Modifier.height(20.dp))
        return
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
        verticalAlignment = Alignment.Top,
    ) {
        StreamQualityBadges(quality, fileSize, showFileSizeBadge, Modifier.weight(1f))
        if (backups != null) {
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = backups,
                    modifier = Modifier
                        .background(pickerChipFill, pickerChipShape)
                        .border(NuvioTheme.spacing.hairline, pickerChipText.copy(alpha = 0.28f), pickerChipShape)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = KinnoPetrol.Ivory,
                    maxLines = 1
                )
                Text(
                    text = stringResource(R.string.stream_hold_ok_for_backups),
                    // Measure the localized hint in both focus states so the next row stays still.
                    modifier = Modifier.layout { measurable, constraints ->
                        val hint = measurable.measure(constraints)
                        layout(hint.width, hint.height) { if (showBackupHint()) hint.placeRelative(0, 0) }
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = NuvioTheme.colors.TextSecondary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun StreamQualityBadges(
    quality: List<StreamPickerBadge>,
    fileSize: String?,
    showFileSizeBadge: Boolean,
    modifier: Modifier,
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xxs)
    ) {
        if (fileSize != null) {
            Text(
                text = fileSize,
                modifier = if (showFileSizeBadge) Modifier
                    .background(pickerChipFill, pickerChipShape)
                    .padding(horizontal = 8.dp, vertical = 2.dp) else Modifier.align(Alignment.CenterVertically),
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = "tnum"
                ),
                color = pickerChipText,
                maxLines = 1
            )
        }
        for (badge in quality) {
            val isUhd = badge.kind == StreamPickerBadgeKind.RESOLUTION && (badge.label == "4K" || badge.label == "8K")
            Text(
                text = badge.label,
                modifier = Modifier
                    .background(
                        if (isUhd) KinnoPetrol.Amber.copy(alpha = 0.12f) else pickerChipFill,
                        pickerChipShape
                    )
                    .padding(horizontal = 7.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (isUhd) FontWeight.Bold else FontWeight.SemiBold,
                    fontFeatureSettings = "tnum"
                ),
                color = if (isUhd) KinnoPetrol.Amber else pickerChipText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun PlayerChoiceDialog(
    onInternalSelected: () -> Unit,
    onExternalSelected: () -> Unit,
    onDismiss: () -> Unit
) {
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(NuvioTheme.radii.xl))
                .background(NuvioTheme.colors.BackgroundCard)
        ) {
            Column(
                modifier = Modifier
                    .width(400.dp)
                    .padding(NuvioTheme.spacing.xl),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = stringResource(R.string.stream_player_picker_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = NuvioTheme.colors.TextPrimary,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(NuvioTheme.spacing.xl))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    StreamAction(
                        label = stringResource(R.string.stream_player_internal),
                        onClick = onInternalSelected,
                        modifier = Modifier.weight(1f).focusRequester(focusRequester),
                        playerChoice = true,
                    )
                    StreamAction(
                        label = stringResource(R.string.stream_player_external),
                        onClick = onExternalSelected,
                        modifier = Modifier.weight(1f),
                        playerChoice = true,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun StreamAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    playerChoice: Boolean = false,
) {
    val padding = if (playerChoice) PaddingValues(horizontal = NuvioTheme.spacing.lg, vertical = 14.dp)
        else PaddingValues(horizontal = 20.dp, vertical = 10.dp)
    val textStyle = if (playerChoice) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge
    if (useKinnoPetrol) {
        KinnoTvButton(onClick = onClick, modifier = modifier, primary = !playerChoice, contentPadding = padding) {
            TvText(text = label, style = textStyle, textAlign = TextAlign.Center)
        }
        return
    }

    val shape = RoundedCornerShape(if (playerChoice) NuvioTheme.radii.md else NuvioTheme.radii.sm)
    var focused by remember { mutableStateOf(false) }
    Card(
        onClick = onClick,
        modifier = modifier.onFocusChanged { focused = it.isFocused },
        colors = CardDefaults.colors(
            containerColor = if (playerChoice) NuvioTheme.colors.BackgroundElevated else NuvioTheme.colors.BackgroundCard,
            focusedContainerColor = NuvioTheme.colors.Secondary,
        ),
        border = CardDefaults.border(
            focusedBorder = Border(NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs), shape = shape),
        ),
        shape = CardDefaults.shape(shape = shape),
        scale = CardDefaults.scale(focusedScale = if (playerChoice) 1.05f else 1.02f),
    ) {
        TvText(
            text = label,
            modifier = Modifier.padding(padding).then(if (playerChoice) Modifier.fillMaxWidth() else Modifier),
            style = textStyle,
            color = if (focused) NuvioTheme.colors.OnSecondary else NuvioTheme.colors.TextPrimary,
            textAlign = TextAlign.Center,
        )
    }
}
