@file:OptIn(
    ExperimentalTvMaterial3Api::class,
    androidx.compose.ui.ExperimentalComposeUiApi::class
)

package com.nuvio.tv.ui.screens.player

import android.util.Log
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.ExperimentalTvMaterial3Api
import com.nuvio.tv.R
import com.nuvio.tv.core.party.PartyMedia
import com.nuvio.tv.core.party.PartyNotice
import com.nuvio.tv.core.party.PartySync
import com.nuvio.tv.core.player.PlayerWindowBackdrop
import com.nuvio.tv.data.local.InternalPlayerEngine
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.ui.screens.detail.formatPlaybackTime
import com.nuvio.tv.ui.screens.party.PartyPanel
import com.nuvio.tv.ui.screens.party.PartyStatusPill
import com.nuvio.tv.ui.theme.NuvioMotion
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private const val PLAYER_CONTROLS_FADE_DURATION_MS = 200

private fun PlayerUiState.returnFocusSeasonEpisode(completed: Boolean): Pair<Int?, Int?> {
    val next = nextEpisode?.takeIf {
        it.hasAired && !(it.released.isNullOrBlank() && it.available == false)
    }
    return if (completed && next != null) {
        next.season to next.episode
    } else {
        currentSeason to currentEpisode
    }
}

internal fun playerBackTreatsSkipAsAutoPlay(
    streamAutoPlayMode: StreamAutoPlayMode,
    preferBingeGroupForNextEpisode: Boolean
): Boolean = streamAutoPlayMode != StreamAutoPlayMode.MANUAL || preferBingeGroupForNextEpisode

internal fun playerBackOpensCurrentEpisodeStreams(
    episodeChangedInPlace: Boolean,
    autoPlayEnabled: Boolean
): Boolean = episodeChangedInPlace && !autoPlayEnabled

@Composable
fun PlayerScreen(
    viewModel: PlayerViewModel = hiltViewModel(),
    onBackPress: (currentVideoId: String?, currentSeason: Int?, currentEpisode: Int?, autoPlayEnabled: Boolean, playbackCompleted: Boolean) -> Unit,
    onPlaybackErrorBack: () -> Unit = { onBackPress(null, null, null, false, false) },
    onPlaybackEnded: ((nextVideoId: String?, nextSeason: Int?, nextEpisode: Int?, exitReason: PlayerExitReason?) -> Unit)? = null,
    onPlayRecommendation: (PostPlayRecommendation, manualSelection: Boolean) -> Unit = { _, _ -> },
    onOpenRecommendationDetails: (PostPlayRecommendation) -> Unit = {},
    onOpenPartyMedia: (PartyMedia) -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsState()
    val seekArtwork = rememberPlayerSeekArtwork(viewModel, uiState.currentStreamUrl)
    val waitingSource by viewModel.controller.vodSourceWait.offer.collectAsState()
    var focusAlternateSource by remember(viewModel) { mutableStateOf(false) }
    val playerBadges = rememberPlayerBadges(viewModel, uiState)
    val partyState by viewModel.party.state.collectAsState()
    val partyPlayback by viewModel.party.playback.collectAsState()
    val partyAvailable by viewModel.party.available.collectAsState()
    val partyCanUse by viewModel.party.canUse.collectAsState()
    val partyProfile by viewModel.party.profile.collectAsState()
    var partyNotice by remember { mutableStateOf<PartyNotice?>(null) }
    LaunchedEffect(Unit) {
        viewModel.party.notices.collectLatest { next ->
            partyNotice = next
            kotlinx.coroutines.delay(3000)
            partyNotice = null
        }
    }
    val postPlayRecommendationState by viewModel.postPlayRecommendationUiState.collectAsState()
    val effectiveAutoplayEnabled by viewModel.effectiveAutoplayEnabled.collectAsState(initial = false)
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val containerFocusRequester = remember { FocusRequester() }
    val playPauseFocusRequester = remember { FocusRequester() }
    val panelOpeners = remember(viewModel, uiState.currentVideoId) { PlayerPanelOpeners() }
    val progressBarFocusRequester = remember { FocusRequester() }
    val episodesFocusRequester = remember { FocusRequester() }
    val chaptersFocusRequester = remember { FocusRequester() }
    val streamsFocusRequester = remember { FocusRequester() }
    val sourceStreamsFocusRequester = remember { FocusRequester() }
    val skipIntroFocusRequester = remember { FocusRequester() }
    val streamInfoFocusRequester = remember { FocusRequester() }
    val postPlayRecommendationFocusRequester = remember { FocusRequester() }
    val postPlayRecommendationPlayerWindowFocusRequester = remember { FocusRequester() }
    var skipButtonActuallyVisible by remember { mutableStateOf(false) }
    var restoreStreamInfoFocus by remember { mutableStateOf(false) }
    var focusPlayAfterMoreBack by remember { mutableStateOf(false) }
    var hideControlsAfterStreamInfo by remember { mutableStateOf(false) }
    val nextEpisodeFocusRequester = remember { FocusRequester() }
    val subtitleDelayRemote = remember { SubtitleDelayRemote() }
    val subtitleDelayResetFocusRequester = remember { FocusRequester() }
    val subtitleDelaySyncLineFocusRequester = remember { FocusRequester() }
    var reportCodeVisible by remember { mutableStateOf(false) }
    val exit = remember(viewModel) { PlayerExitDispatcher(viewModel::stopAndRelease) }
    var externalHandoffInProgress by remember { mutableStateOf(false) }
    val autoPlayEnabledForBack = playerBackTreatsSkipAsAutoPlay(
        streamAutoPlayMode = uiState.streamAutoPlayMode,
        preferBingeGroupForNextEpisode = uiState.streamAutoPlayPreferBingeGroupForNextEpisode
    )

    val exitPlayer: () -> Unit = {
        val timeline = viewModel.playbackTimeline.value
        val completed = postPlayRecommendationState.isVisible || uiState.playbackEnded ||
            (!timeline.isLive &&
                timeline.duration > 0L &&
                (timeline.currentPosition.toFloat() / timeline.duration.toFloat()) >= WatchProgress.COMPLETED_THRESHOLD)
        val (focusSeason, focusEpisode) = uiState.returnFocusSeasonEpisode(completed)
        exit.finish {
            onBackPress(uiState.currentVideoId, focusSeason, focusEpisode, autoPlayEnabledForBack, completed)
        }
    }
    val exitPlayerFromError: () -> Unit = { exit.finish(onPlaybackErrorBack) }
    val dismissStreamInfoOverlay = {
        viewModel.onEvent(PlayerEvent.OnDismissStreamInfo)
        if (hideControlsAfterStreamInfo) {
            viewModel.hideControls()
        } else if (uiState.showControls) {
            restoreStreamInfoFocus = true
            viewModel.onEvent(PlayerEvent.OnShowMoreDialog)
        }
        hideControlsAfterStreamInfo = false
    }
    val returnToPlayerFromPostPlay = {
        viewModel.returnToPlayerFromPostPlay()
    }

    val currentOnPlaybackEnded by rememberUpdatedState(onPlaybackEnded)
    val currentOnBackPress by rememberUpdatedState(onBackPress)
    val currentOnPlayRecommendation by rememberUpdatedState(onPlayRecommendation)
    val currentOnOpenRecommendationDetails by rememberUpdatedState(onOpenRecommendationDetails)
    val nextEpisodeForEndPrompt = uiState.nextEpisode?.takeIf {
        it.hasAired && !(it.released.isNullOrBlank() && it.available == false)
    }
    val shouldConfirmNextEpisodeOnEnd =
        uiState.playbackEnded &&
            !uiState.isChoosingAnotherEpisode &&
            uiState.error == null &&
            (uiState.streamAutoPlayMode != StreamAutoPlayMode.MANUAL ||
                uiState.streamAutoPlayPreferBingeGroupForNextEpisode) &&
            !uiState.streamAutoPlayNextEpisodeEnabled &&
            nextEpisodeForEndPrompt != null
    val playbackPanelOpen = uiState.playbackPanelOpen
    val playerControlsAvailable = !playbackPanelOpen && uiState.error == null &&
        !uiState.showLoadingOverlay && !uiState.showPauseOverlay && !uiState.showStreamInfoOverlay &&
        !uiState.showSubtitleDelayOverlay && !postPlayRecommendationState.isVisible &&
        uiState.postPlayMode !is PostPlayMode.StillWatching
    val playerControlsVisible = uiState.showControls && playerControlsAvailable
    val panelOrDialogOpen = playbackPanelOpen || waitingSource != null || uiState.showSubtitleDelayOverlay ||
        uiState.showSubtitleTimingDialog || uiState.showMoreDialog || shouldConfirmNextEpisodeOnEnd ||
        uiState.postPlayMode is PostPlayMode.StillWatching || postPlayRecommendationState.isVisible || uiState.error != null
    var videoHasFocus by remember { mutableStateOf(false) }
    val seekDirections = key(viewModel, uiState.currentStreamUrl, uiState.currentVideoId, uiState.internalPlayerEngine) {
        rememberVodSeekDirections(
            browsing = { viewModel.uiState.value.seekBrowseActive },
            onEvent = viewModel::onEvent,
            available = {
                val timeline = viewModel.playbackTimeline.value
                !timeline.isLive && timeline.duration > 0L && !panelOrDialogOpen && !uiState.showStreamInfoOverlay &&
                    !uiState.showLoadingOverlay && !uiState.playbackEnded && !externalHandoffInProgress && !exit.dispatched
            },
        )
    }
    // A new eligible entry can restore once. Hidden/loading/paused/dialog controls cannot.
    val controlsCanOwnFocus = playerControlsVisible && !uiState.showSubtitleTimingDialog &&
        !shouldConfirmNextEpisodeOnEnd
    val playerControlFocus = remember(controlsCanOwnFocus) { PlayerControlsFocusRestorer() }
    fun finishPlayback(next: NextEpisodeInfo?, reason: PlayerExitReason?, autoplay: Boolean) {
        exit.finish {
            val ended = currentOnPlaybackEnded
            if (ended != null) {
                ended(next?.videoId, next?.season, next?.episode, reason)
            } else {
                val (season, episode) = uiState.returnFocusSeasonEpisode(completed = true)
                currentOnBackPress(uiState.currentVideoId, season, episode, autoplay, true)
            }
        }
    }
    val returnToDetailsFromEndPrompt: () -> Unit = {
        exit.finish {
            val (season, episode) = uiState.returnFocusSeasonEpisode(completed = true)
            currentOnBackPress(uiState.currentVideoId, season, episode, true, true)
        }
    }
    val continueToNextEpisodeFromEndPrompt: () -> Unit = {
        nextEpisodeForEndPrompt?.let { finishPlayback(it, null, autoplay = false) }
    }

    LaunchedEffect(uiState.playbackIssueReportStatus, uiState.playbackIssueReportId) {
        if (uiState.playbackIssueReportStatus == PlaybackIssueReportStatus.Sent &&
            !uiState.playbackIssueReportId.isNullOrBlank()
        ) {
            reportCodeVisible = true
            viewModel.scheduleHideControls()
            viewModel.onUserInteraction()
            delay(5000)
            reportCodeVisible = false
        } else if (uiState.playbackIssueReportStatus != PlaybackIssueReportStatus.Sent) {
            reportCodeVisible = false
        }
    }

    val dismissPlayerDock = remember(viewModel) { { viewModel.hideControls() } }
    val captionMenuOpen = uiState.showSubtitleOverlay || uiState.showSubtitleDelayOverlay || uiState.showSubtitleTimingDialog
    var editingCaptionStyle by remember(viewModel, captionMenuOpen) { mutableStateOf(false) }
    fun dismissCaptionTiming() {
        viewModel.onEvent(PlayerEvent.OnDismissSubtitleTimingDialog)
        if (editingCaptionStyle) viewModel.onEvent(PlayerEvent.OnShowSubtitleDelayOverlay)
    }
    val backAction: () -> Unit = when {
        externalHandoffInProgress -> ({})
        uiState.seekBrowseActive -> ({ seekDirections.reset(); viewModel.onEvent(PlayerEvent.OnCancelPreviewSeek) })
        postPlayRecommendationState.canReturnToPlayer && !uiState.playbackEnded -> ({
            returnToPlayerFromPostPlay()
            viewModel.hideControls()
        })
        postPlayRecommendationState.isVisible || postPlayRecommendationState.isLoadingRecommendation -> exitPlayer
        shouldConfirmNextEpisodeOnEnd -> returnToDetailsFromEndPrompt
        uiState.error != null && !uiState.showSourcesPanel -> exitPlayerFromError
        uiState.showSubtitleOverlay && editingCaptionStyle -> ({ editingCaptionStyle = false })
        uiState.showAudioOverlay || uiState.showSubtitleOverlay -> ({
            viewModel.onEvent(PlayerEvent.OnDismissTransientOverlay)
        })
        uiState.showStreamInfoOverlay -> dismissStreamInfoOverlay
        uiState.showPauseOverlay -> ({ viewModel.onEvent(PlayerEvent.OnDismissPauseOverlay) })
        uiState.showMoreDialog -> ({
            playerControlFocus.arm()
            focusPlayAfterMoreBack = true
            viewModel.onEvent(PlayerEvent.OnDismissMoreDialog)
        })
        uiState.showSubtitleTimingDialog -> ({ dismissCaptionTiming() })
        uiState.showSubtitleDelayOverlay -> ({
            viewModel.onEvent(PlayerEvent.OnHideSubtitleDelayOverlay)
            if (editingCaptionStyle) viewModel.onEvent(PlayerEvent.OnShowSubtitleOverlay)
        })
        uiState.showPartyPanel -> ({ viewModel.onEvent(PlayerEvent.OnDismissPartyPanel) })
        uiState.showSourcesPanel -> ({
            if (uiState.currentStreamUrl.isNullOrBlank()) {
                exitPlayer()
            } else {
                viewModel.onEvent(PlayerEvent.OnDismissSourcesPanel)
            }
        })
        uiState.showChaptersPanel -> ({ viewModel.onEvent(PlayerEvent.OnDismissChaptersPanel) })
        uiState.showEpisodesPanel -> ({
            if (uiState.showEpisodeStreams) {
                viewModel.onEvent(PlayerEvent.OnBackFromEpisodeStreams)
            } else {
                viewModel.onEvent(PlayerEvent.OnDismissEpisodesPanel)
            }
        })
        uiState.postPlayMode is PostPlayMode.AutoPlay && postPlayRecommendationState.recommendation == null -> ({
            viewModel.onEvent(PlayerEvent.OnDismissNextEpisodeCard)
            if (skipButtonActuallyVisible) {
                runCatching { skipIntroFocusRequester.requestFocus() }
            } else {
                runCatching { containerFocusRequester.requestFocus() }
            }
        })
        skipButtonActuallyVisible && !uiState.showControls -> ({ viewModel.onEvent(PlayerEvent.OnDismissSkipIntro) })
        uiState.postPlayMode is PostPlayMode.StillWatching -> ({ viewModel.onEvent(PlayerEvent.OnDismissStillWatchingPrompt) })
        uiState.showControls -> dismissPlayerDock
        else -> exitPlayer
    }

    val handleBackPress by rememberUpdatedState(backAction)
    val backHost = LocalActivity.current as? com.nuvio.tv.MainActivity
    DisposableEffect(backHost, dismissPlayerDock, seekDirections) {
        val dismissDockIfActive = {
            if (viewModel.uiState.value.seekBrowseActive || seekDirections.hasDirection) {
                seekDirections.reset()
                if (viewModel.uiState.value.seekBrowseActive) viewModel.onEvent(PlayerEvent.OnCancelPreviewSeek)
                true
            } else {
                val ownsBack = handleBackPress === dismissPlayerDock
                if (ownsBack) dismissPlayerDock()
                ownsBack
            }
        }
        backHost?.dismissPlayerDockOnBack = dismissDockIfActive
        onDispose {
            if (backHost != null && backHost.dismissPlayerDockOnBack === dismissDockIfActive) {
                backHost.dismissPlayerDockOnBack = null
            }
        }
    }
    BackHandler {
        if (backHost?.playerDockOwnsBack != true) handleBackPress()
    }

    LaunchedEffect(
        uiState.playbackEnded,
        uiState.isChoosingAnotherEpisode,
        uiState.error,
        uiState.pendingExitReason,
        shouldConfirmNextEpisodeOnEnd,
        postPlayRecommendationState.blocksNaturalCompletion
    ) {
        val explicitReason = uiState.pendingExitReason
        val shouldDispatchNatural = uiState.playbackEnded &&
            !uiState.isChoosingAnotherEpisode &&
            uiState.error == null &&
            uiState.postPlayMode?.blocksNaturalCompletion() != true &&
            !postPlayRecommendationState.blocksNaturalCompletion &&
            !shouldConfirmNextEpisodeOnEnd &&
            explicitReason == null
        if (exit.dispatched) return@LaunchedEffect
        when {
            explicitReason == PlayerExitReason.MediaStop -> {
                exitPlayer()
                viewModel.consumePendingExitReason()
            }
            explicitReason == PlayerExitReason.StillWatchingPrompt -> {
                finishPlayback(null, explicitReason, autoPlayEnabledForBack)
                viewModel.consumePendingExitReason()
            }
            shouldDispatchNatural -> {
                finishPlayback(nextEpisodeForEndPrompt, null, autoPlayEnabledForBack)
            }
        }
    }

    PlayerLifecycleEffects(viewModel, uiState.frameRateMatchingMode)

    // Request focus for key events when controls visibility or panel state changes
    LaunchedEffect(
        playerControlFocus,
        waitingSource,
        uiState.showControls,
        uiState.showEpisodesPanel,
        uiState.showSourcesPanel,
        uiState.showChaptersPanel,
        uiState.showPartyPanel,
        uiState.showSubtitleDelayOverlay,
        uiState.showSubtitleTimingDialog,
        uiState.showAudioOverlay,
        uiState.showSubtitleOverlay,
        uiState.showSpeedDialog,
        shouldConfirmNextEpisodeOnEnd,
        postPlayRecommendationState.isVisible,
    ) {
        if (waitingSource != null || shouldConfirmNextEpisodeOnEnd || postPlayRecommendationState.isVisible) return@LaunchedEffect
        if (uiState.error != null) return@LaunchedEffect
        if (uiState.showPartyPanel) return@LaunchedEffect
        if (controlsCanOwnFocus) {
            val returningToStreamInfo = restoreStreamInfoFocus && uiState.showMoreDialog
            playerControlFocus.restoreWhenAttached {
                if (returningToStreamInfo) streamInfoFocusRequester.requestFocus()
                else panelOpeners.returnToDock(playPauseFocusRequester)
            }
            panelOpeners.opener = null
            if (returningToStreamInfo) restoreStreamInfoFocus = false
        } else if (!uiState.showControls) {
            if (!playbackPanelOpen && !captionMenuOpen) panelOpeners.opener = null
            // When controls are hidden, let skip intro button take focus if visible
            val skipVisible = uiState.activeSkipInterval != null && !uiState.skipIntervalDismissed
            val nextEpisodeVisible = uiState.postPlayMode is PostPlayMode.AutoPlay
            if (!skipVisible && !nextEpisodeVisible) {
                try {
                    containerFocusRequester.requestFocus()
                } catch (e: Exception) {
                    // Focus requester may not be ready yet
                }
            }
            // If skip or next episode card is visible, their own LaunchedEffect will request focus
        }
    }

    // Initial focus on container - the LaunchedEffect above will handle focusing controls
    LaunchedEffect(Unit) {
        if (uiState.error == null) {
            containerFocusRequester.requestFocus()
        }
    }
    LaunchedEffect(uiState.showSubtitleDelayOverlay) {
        subtitleDelayRemote.focus = SubtitleDelayFocusTarget.SLIDER
    }
    LaunchedEffect(uiState.showSubtitleTimingDialog) {
        if (!uiState.showSubtitleTimingDialog) {
            subtitleDelayRemote.clearTimingConfirm()
        }
    }
    LaunchedEffect(focusPlayAfterMoreBack, uiState.showMoreDialog, playerControlFocus) {
        if (!focusPlayAfterMoreBack) return@LaunchedEffect
        if (uiState.showMoreDialog) return@LaunchedEffect
        if (controlsCanOwnFocus) {
            playerControlFocus.restoreWhenAttached { playPauseFocusRequester.requestFocus() }
        }
        focusPlayAfterMoreBack = false
    }

    val transparentLetterbox = uiState.transparentLetterbox &&
        uiState.internalPlayerEngine != InternalPlayerEngine.MVP_PLAYER
    DisposableEffect(transparentLetterbox) {
        if (!transparentLetterbox) {
            return@DisposableEffect onDispose {}
        }
        PlayerWindowBackdrop.acquireTransparent()
        onDispose { PlayerWindowBackdrop.releaseTransparent() }
    }

    // Controls and menus drawn over HDR video get the HDR brightness when the user enables it;
    // the video surface and its subtitles are never inside this layer.
    val playerControlsDim = Modifier.playerControlsBrightness(uiState.playerControlsBrightness)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(if (transparentLetterbox) Modifier else Modifier.background(Color.Black))
            .focusRequester(containerFocusRequester)
            .onFocusChanged { videoHasFocus = it.isFocused }
            .onPreviewKeyEvent { keyEvent ->
                val videoOwnsDirections = if (uiState.showPauseOverlay) videoHasFocus
                    else !uiState.showControls && !skipButtonActuallyVisible && uiState.postPlayMode == null
                seekDirections.rootKey(keyEvent.nativeKeyEvent, videoOwnsDirections)
            }
            .then(if (uiState.isLive) Modifier else Modifier.vodCenterKey(
                playbackAvailable = !panelOrDialogOpen && !uiState.showLoadingOverlay && !uiState.showStreamInfoOverlay &&
                    !uiState.playbackEnded && !externalHandoffInProgress && !exit.dispatched,
                unobscuredVideo = !uiState.showControls && !uiState.showPauseOverlay && !skipButtonActuallyVisible &&
                    uiState.postPlayMode !is PostPlayMode.AutoPlay,
                onPlayPause = { viewModel.onEvent(PlayerEvent.OnPlayPause) },
            ))
            .reopenHiddenVodDock(viewModel, playbackActive = !panelOrDialogOpen && !skipButtonActuallyVisible &&
                !externalHandoffInProgress && !exit.dispatched)
            .focusable(enabled = uiState.error == null)
            .playerRemoteInput(
                viewModel = viewModel,
                state = uiState,
                delayRemote = subtitleDelayRemote,
                focus = remember { PlayerRemoteFocus(progressBarFocusRequester, skipIntroFocusRequester, nextEpisodeFocusRequester) },
                panelOpen = panelOrDialogOpen,
                postPlayHandlesBack = postPlayRecommendationState.isVisible || postPlayRecommendationState.isLoadingRecommendation ||
                    postPlayRecommendationState.isTrailerPlaying,
                skipVisible = skipButtonActuallyVisible,
                rtl = isRtl,
                onBack = { handleBackPress() },
                onExit = { exitPlayer() },
                onToggleInfo = {
                    if (uiState.showStreamInfoOverlay) dismissStreamInfoOverlay()
                    else {
                        hideControlsAfterStreamInfo = !uiState.showControls
                        viewModel.onEvent(PlayerEvent.OnShowStreamInfo)
                    }
                },
            )
    ) {
        val postPlayRecommendationPlayerWidth by animateFloatAsState(
            targetValue = if (postPlayRecommendationState.isVisible) 0.32f else 1f,
            animationSpec = tween(durationMillis = POST_PLAY_RECOMMENDATION_TRANSITION_MS),
            label = "postPlayRecommendationPlayerWidth"
        )
        val postPlayRecommendationPlayerPadding by animateDpAsState(
            targetValue = if (postPlayRecommendationState.isVisible) NuvioTheme.spacing.xxl else 0.dp,
            animationSpec = tween(durationMillis = POST_PLAY_RECOMMENDATION_TRANSITION_MS),
            label = "postPlayRecommendationPlayerPadding"
        )
        val postPlayRecommendationPlayerCornerRadius by animateDpAsState(
            targetValue = if (postPlayRecommendationState.isVisible) 12.dp else 0.dp,
            animationSpec = tween(durationMillis = POST_PLAY_RECOMMENDATION_TRANSITION_MS),
            label = "postPlayRecommendationPlayerCornerRadius"
        )
        val postPlayRecommendationPlayerBorderAlpha by animateFloatAsState(
            targetValue = if (postPlayRecommendationState.isVisible) 0.2f else 0f,
            animationSpec = tween(durationMillis = POST_PLAY_RECOMMENDATION_TRANSITION_MS),
            label = "postPlayRecommendationPlayerBorderAlpha"
        )
        val playerSurfaceShape = RoundedCornerShape(postPlayRecommendationPlayerCornerRadius)
        val playerSurfaceIsFullscreen = !postPlayRecommendationState.isVisible &&
            postPlayRecommendationPlayerWidth >= 0.999f
        var subtitleControlsClearancePx by remember { mutableFloatStateOf(0f) }
        var subtitleTextMetrics by remember { mutableStateOf<SubtitleTextMetrics?>(null) }
        var skipClearancePx by remember { mutableFloatStateOf(0f) }
        var postPlayClearancePx by remember { mutableFloatStateOf(0f) }
        var seekClearancePx by remember { mutableFloatStateOf(0f) }
        val subtitleClearanceGapPx = with(LocalDensity.current) { SUBTITLE_CONTROLS_GAP.toPx() }
        val postPlayOverlayMode = uiState.postPlayMode.takeIf {
            !playbackPanelOpen && uiState.error == null &&
                !postPlayRecommendationState.isVisible && postPlayRecommendationState.recommendation == null &&
                !shouldConfirmNextEpisodeOnEnd && !uiState.showLoadingOverlay && !uiState.showPauseOverlay &&
                !uiState.showStreamInfoOverlay && !uiState.showSubtitleDelayOverlay &&
                !uiState.showSubtitleTimingDialog && !uiState.showMoreDialog
        }
        val seekAvailability = remember(viewModel) { viewModel.playbackTimeline.map { it.canSeek }.distinctUntilChanged() }
        val canSeek by seekAvailability.collectAsState(initial = viewModel.playbackTimeline.value.canSeek)
        val seekOverlayVisible = canSeek && uiState.showSeekOverlay && !uiState.showControls && uiState.error == null &&
            !uiState.showLoadingOverlay && !uiState.showPauseOverlay &&
            !uiState.showSubtitleDelayOverlay && !uiState.showSubtitleTimingDialog &&
            !uiState.showMoreDialog
        val latestPlayerControlsVisible by rememberUpdatedState(playerControlsVisible)
        LaunchedEffect(playerControlsVisible) {
            if (!playerControlsVisible) {
                subtitleControlsClearancePx = 0f
            }
        }
        val fallbackSubtitleLiftPx = with(LocalDensity.current) { SUBTITLE_CONTROLS_LIFT.toPx() }
        val playerSurfaceModifier = Modifier
            .align(Alignment.TopEnd)
            .padding(end = postPlayRecommendationPlayerPadding, top = postPlayRecommendationPlayerPadding)
            .fillMaxWidth(postPlayRecommendationPlayerWidth)
            .aspectRatio(16f / 9f)
            .clip(playerSurfaceShape)
            .border(
                BorderStroke(1.dp, Color.White.copy(alpha = postPlayRecommendationPlayerBorderAlpha)),
                playerSurfaceShape
            )
            .then(
                if (transparentLetterbox && playerSurfaceIsFullscreen) Modifier
                else Modifier.background(Color.Black)
            )
            .zIndex(
                if (postPlayRecommendationState.isVisible || postPlayRecommendationPlayerWidth < 0.999f) {
                    2.2f
                } else {
                    0f
                }
            )

        if (!exit.dispatched &&
            !postPlayRecommendationState.isTrailerPlaying &&
            (!postPlayRecommendationState.isVisible || !postPlayRecommendationState.hasAutoPlayedTrailer)
        ) {
            LaunchedEffect(postPlayRecommendationState.isVisible) {
                val playerView = viewModel.controller.exoPlayerView
                val vis = if (postPlayRecommendationState.isVisible) {
                    android.view.View.GONE
                } else {
                    android.view.View.VISIBLE
                }
                playerView?.subtitleView?.visibility = vis
                playerView?.setAssOverlayVisibility(vis)
            }

            Box(modifier = playerSurfaceModifier) {
                val previewConfiguredSubtitlePosition = uiState.showSubtitleOverlay
                val subtitleCueState by viewModel.controller.subtitleCueTracker.state.collectAsState()
                val subtitleWidthKey = listOf(uiState.selectedSubtitleTrackIndex, uiState.selectedAddonSubtitle, subtitleTextMetrics)
                // Keep cues above the measured controls and their title, including
                // when a longer episode name or additional metadata is visible.
                val effectiveControlsClearancePx = subtitleControlsClearancePx
                var heldControlsClearancePx by remember { mutableFloatStateOf(0f) }
                val controlsClearanceMeasured = playerControlsVisible && subtitleControlsClearancePx > 0f
                LaunchedEffect(controlsClearanceMeasured, effectiveControlsClearancePx) {
                    heldControlsClearancePx = if (controlsClearanceMeasured) {
                        maxOf(heldControlsClearancePx, effectiveControlsClearancePx)
                    } else {
                        0f
                    }
                }
                val targetSubtitleLiftPx = computeSubtitleLiftPx(
                    previewConfiguredPosition = previewConfiguredSubtitlePosition,
                    controlsVisible = controlsClearanceMeasured,
                    controlsClearancePx = maxOf(heldControlsClearancePx, effectiveControlsClearancePx),
                    fallbackControlsLiftPx = fallbackSubtitleLiftPx,
                    skipVisible = skipButtonActuallyVisible,
                    skipClearancePx = skipClearancePx,
                    postPlayVisible = postPlayOverlayMode != null,
                    postPlayClearancePx = postPlayClearancePx,
                    seekVisible = seekOverlayVisible,
                    seekClearancePx = seekClearancePx
                )
                var subtitleLiftPx by remember { mutableFloatStateOf(0f) }
                var pendingDropCueVersion by remember { mutableStateOf<Long?>(null) }
                var subtitleDropTimedOut by remember { mutableStateOf(false) }
                var controlsHideAnimationFinished by remember { mutableStateOf(false) }
                LaunchedEffect(playerControlsVisible) {
                    controlsHideAnimationFinished = false
                    if (!playerControlsVisible) {
                        delay(PLAYER_CONTROLS_FADE_DURATION_MS.toLong())
                        controlsHideAnimationFinished = true
                    }
                }
                val applySubtitleLiftImmediately = shouldApplySubtitleLiftImmediately(
                    isPlaying = uiState.isPlaying,
                    previewConfiguredPosition = previewConfiguredSubtitlePosition,
                    controlsVisible = playerControlsVisible || !controlsHideAnimationFinished
                )
                LaunchedEffect(
                    targetSubtitleLiftPx,
                    subtitleCueState,
                    applySubtitleLiftImmediately,
                    subtitleDropTimedOut
                ) {
                    val decision = nextSubtitleLift(
                        targetLiftPx = targetSubtitleLiftPx,
                        appliedLiftPx = subtitleLiftPx,
                        cueVersion = subtitleCueState.version,
                        cueVisible = subtitleCueState.visible,
                        applyImmediately = applySubtitleLiftImmediately,
                        pendingDropCueVersion = pendingDropCueVersion,
                        dropTimedOut = subtitleDropTimedOut
                    )
                    subtitleLiftPx = decision.appliedLiftPx
                    pendingDropCueVersion = decision.pendingDropCueVersion
                    if (decision.pendingDropCueVersion == null) subtitleDropTimedOut = false
                }
                LaunchedEffect(pendingDropCueVersion) {
                    if (pendingDropCueVersion != null) {
                        delay(SUBTITLE_LIFT_DROP_TIMEOUT_MS)
                        subtitleDropTimedOut = true
                    }
                }
                if (uiState.internalPlayerEngine == InternalPlayerEngine.MVP_PLAYER) {
                    MpvPlayerSurface(
                        viewModel = viewModel,
                        isPlaying = uiState.isPlaying,
                        isBuffering = uiState.isBuffering,
                        aspectMode = uiState.aspectMode,
                        subtitleStyle = uiState.effectiveSubtitleStyle,
                        subtitleLiftPx = subtitleLiftPx,
                        subtitleTrackKey = subtitleWidthKey.take(2),
                        onSubtitleTextMetricsChanged = { subtitleTextMetrics = it },
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    viewModel.exoPlayer?.let { player ->
                        ExoPlayerSurface(
                            player = player,
                            controller = viewModel.controller,
                            isPlaying = uiState.isPlaying,
                            isBuffering = uiState.isBuffering,
                            aspectMode = uiState.aspectMode,
                            tunnelingEnabled = uiState.tunnelingEnabled,
                            tunneledSurfaceFill = uiState.tunneledSurfaceFill,
                            useLibass = uiState.useLibass,
                            libassRenderMode = uiState.libassRenderMode,
                            subtitleStyle = uiState.effectiveSubtitleStyle,
                            subtitleLiftPx = subtitleLiftPx,
                            onBindSubtitleView = viewModel::bindExoSubtitleView,
                            onSubtitleTextMetricsChanged = { subtitleTextMetrics = it },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                if (postPlayRecommendationState.canReturnToPlayer) {
                    PostPlayRecommendationPlayerWindow(
                        focusRequester = postPlayRecommendationPlayerWindowFocusRequester,
                        downFocusRequester = postPlayRecommendationFocusRequester,
                        onBack = handleBackPress,
                        onClick = {
                            returnToPlayerFromPostPlay()
                            if (!uiState.showControls) {
                                viewModel.onEvent(PlayerEvent.OnToggleControls)
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }

        PlayerVideoTapSurface(
            enabled = playerControlsAvailable && !exit.dispatched &&
                !uiState.showMoreDialog && !uiState.showSubtitleTimingDialog &&
                !postPlayRecommendationState.isLoadingRecommendation &&
                !postPlayRecommendationState.isTrailerPlaying,
            onTap = { viewModel.onEvent(PlayerEvent.OnToggleControls) }
        )

        if (!exit.dispatched) {
            PostPlayRecommendationOverlay(
                state = postPlayRecommendationState,
                currentTitle = uiState.contentName ?: uiState.title,
                showManualPlayOption = effectiveAutoplayEnabled,
                playFocusRequester = postPlayRecommendationFocusRequester,
                playerWindowFocusRequester = postPlayRecommendationPlayerWindowFocusRequester,
                onBack = handleBackPress,
                onForceExit = { exitPlayer() },
                onStopTrailer = viewModel::onPostPlayTrailerEnded,
                onPlay = { recommendation ->
                    exit.finish { currentOnPlayRecommendation(recommendation, false) }
                },
                onPlayManually = { recommendation ->
                    exit.finish { currentOnPlayRecommendation(recommendation, true) }
                },
                onOpenDetails = { recommendation ->
                    exit.finish { currentOnOpenRecommendationDetails(recommendation) }
                },
                onPlayTrailer = viewModel::playPostPlayTrailer,
                onTrailerEnded = viewModel::onPostPlayTrailerEnded,
                onPreviousRecommendation = viewModel::showPreviousPostPlayRecommendation,
                onNextRecommendation = viewModel::showNextPostPlayRecommendation,
                mdbListRatingOrder = postPlayRecommendationState.mdbListRatingOrder,
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(1f)
            )
        }

        LoadingOverlay(
            visible = uiState.showLoadingOverlay && !uiState.showSourcesPanel && uiState.error == null && !postPlayRecommendationState.isVisible,
            backdropUrl = uiState.backdrop,
            title = uiState.title,
            message = when {
                uiState.showPlayerLoadingStatus && viewModel.controller.vodStartup?.isStartingBackup() == true ->
                    stringResource(R.string.player_loading_trying_backup)
                uiState.showPlayerLoadingStatus || uiState.isTorrentStream -> uiState.loadingMessage
                else -> null
            },
            progress = uiState.loadingProgress,
            modifier = Modifier
                .fillMaxSize()
                .zIndex(2f)
        )

        waitingSource?.takeIf {
            uiState.error == null && !uiState.showSourcesPanel && !postPlayRecommendationState.isVisible
        }?.let { attempt ->
            SlowVodSourceActions(
                onWait = { attempt.finish() },
                onSources = {
                    if (attempt.finish()) {
                        focusAlternateSource = true
                        viewModel.onEvent(PlayerEvent.OnShowSourcesPanel)
                    }
                },
                modifier = Modifier.align(Alignment.BottomEnd)
                    .padding(horizontal = 40.dp, vertical = 32.dp).zIndex(2.5f)
            )
        }

        if (waitingSource == null && !uiState.showSourcesPanel && uiState.playbackIssueReportsEnabled &&
            uiState.showLoadingOverlay &&
            uiState.error == null &&
            uiState.loadingIssueReportVisible &&
            !postPlayRecommendationState.isVisible
        ) {
            LoadingIssueReportAction(
                elapsedMs = uiState.loadingIssueElapsedMs,
                reportStatus = uiState.playbackIssueReportStatus,
                reportId = uiState.playbackIssueReportId,
                reportError = uiState.playbackIssueReportError,
                onReport = { viewModel.onEvent(PlayerEvent.OnReportPlaybackIssue) },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 72.dp)
                    .zIndex(2.4f)
            )
        }

        PauseOverlay(
            visible = uiState.showPauseOverlay && uiState.error == null &&
                !uiState.showLoadingOverlay && !postPlayRecommendationState.isVisible,
            onClose = { viewModel.onEvent(PlayerEvent.OnDismissPauseOverlay) },
            title = uiState.title,
            logo = uiState.logo,
            episodeTitle = uiState.currentEpisodeTitle,
            season = uiState.currentSeason,
            episode = uiState.currentEpisode,
            year = uiState.releaseYear,
            type = uiState.contentType,
            description = uiState.description,
            cast = uiState.castMembers,
            showClock = !uiState.isLive,
            modifier = Modifier
                .fillMaxSize()
                .zIndex(2.5f)
                .then(playerControlsDim)
        )

        StreamInfoOverlay(
            visible = uiState.showStreamInfoOverlay && uiState.error == null &&
                !uiState.showLoadingOverlay && !postPlayRecommendationState.isVisible,
            onClose = dismissStreamInfoOverlay,
            data = uiState.streamInfoData,
            hudEnabled = uiState.playerStatsHudEnabled,
            hudButtonShown = uiState.playerStatsHudButtonAvailable,
            onToggleHud = { viewModel.onEvent(PlayerEvent.OnTogglePlayerStatsHud) },
            modifier = Modifier
                .fillMaxSize()
                .zIndex(2.6f)
                .then(playerControlsDim)
        )

        if (uiState.playerStatsHudEnabled && uiState.playerStatsHudButtonAvailable && uiState.error == null) {
            PlayerDebugStatsOverlay(
                viewModel = viewModel,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = NuvioTheme.spacing.xl, top = NuvioTheme.spacing.xl)
                    .zIndex(2.75f)
                    .then(playerControlsDim)
            )
        }

        // Torrent stats overlay (top-right corner)
        TorrentOverlay(
            visible = uiState.isTorrentStream && uiState.showTorrentStats &&
                !uiState.hideTorrentStats && uiState.error == null && !postPlayRecommendationState.isVisible,
            downloadSpeed = uiState.torrentDownloadSpeed,
            uploadSpeed = uiState.torrentUploadSpeed,
            peers = uiState.torrentPeers,
            seeds = uiState.torrentSeeds,
            totalProgress = uiState.torrentTotalProgress,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = NuvioTheme.spacing.lg, end = NuvioTheme.spacing.lg)
                .zIndex(2.7f)
                .then(playerControlsDim)
        )

        // Buffering indicator â€” isolated in its own composable scope so that
        // isBuffering state changes only recompose this small subtree instead
        // of the entire PlayerScreen.
        PlayerBufferingIndicator(
            isBuffering = uiState.isBuffering && !postPlayRecommendationState.isVisible,
            showLoadingOverlay = uiState.showLoadingOverlay,
            isTorrentStream = uiState.isTorrentStream,
            torrentBufferingMessage = uiState.torrentBufferingMessage,
            torrentBufferingProgress = uiState.torrentBufferingProgress,
            modifier = playerControlsDim
        )

        // Error state
        if (uiState.error != null && !uiState.showSourcesPanel) {
            ErrorOverlay(
                message = uiState.error!!,
                onTryAnotherSource = if (
                    !viewModel.controller.contentId.isNullOrBlank() &&
                    !LivePlaybackUiPolicy.isLiveContentType(viewModel.controller.contentType) &&
                    partyState.party == null
                ) {
                    {
                        focusAlternateSource = true
                        viewModel.onEvent(PlayerEvent.OnShowSourcesPanel)
                    }
                } else null,
                showSwitchToMpvAction = uiState.showSwitchToMpvErrorAction &&
                    uiState.internalPlayerEngine != InternalPlayerEngine.MVP_PLAYER,
                onSwitchToMpv = { viewModel.onEvent(PlayerEvent.OnSwitchToMpvPlayer) },
                showReportAction = uiState.playbackIssueReportsEnabled,
                reportStatus = uiState.playbackIssueReportStatus,
                reportId = uiState.playbackIssueReportId,
                reportError = uiState.playbackIssueReportError,
                onReport = { viewModel.onEvent(PlayerEvent.OnReportPlaybackIssue) },
                onBack = exitPlayerFromError
            )
        }

        val endPromptEpisode = nextEpisodeForEndPrompt.takeIf { shouldConfirmNextEpisodeOnEnd }
        if (endPromptEpisode != null) {
            NextEpisodeEndPromptOverlay(
                nextEpisode = endPromptEpisode,
                onContinue = continueToNextEpisodeFromEndPrompt,
                onReturnToDetails = returnToDetailsFromEndPrompt,
                modifier = playerControlsDim
            )
        }

        val skipButtonBottomPadding by animateDpAsState(
            targetValue = if (uiState.showControls) 122.dp else 30.dp,
            animationSpec = tween(durationMillis = NuvioMotion.tokens.durations.fast),
            label = "skipButtonBottomPadding"
        )

        // Skip Intro button (bottom-left, lifted when controls are visible)
        val skipIntroCanFocus = isSkipIntroCanFocus(
            subtitleOverlayVisible = uiState.showSubtitleOverlay,
        )
        SkipIntroButton(
            interval = if (uiState.showPauseOverlay || uiState.showLoadingOverlay || postPlayRecommendationState.isVisible) {
                null
            } else {
                uiState.activeSkipInterval
            },
            dismissed = uiState.skipIntervalDismissed,
            targetsPostCredits = uiState.activeSkipTargetsPostCredits,
            controlsVisible = uiState.showControls,
            // Autoplay next-episode card owns focus; subtitle menu must keep D-pad focus (#2874).
            suppressFocus = (uiState.postPlayMode is PostPlayMode.AutoPlay &&
                postPlayRecommendationState.recommendation == null) || !skipIntroCanFocus,
            canFocus = skipIntroCanFocus,
            onSkip = {
                if (uiState.showControls) {
                    runCatching { playPauseFocusRequester.requestFocus() }
                }
                viewModel.onEvent(PlayerEvent.OnSkipIntro)
            },
            onDismiss = { viewModel.onEvent(PlayerEvent.OnDismissSkipIntro) },
            onVisibilityChanged = { skipButtonActuallyVisible = it },
            onFocused = {
                if (controlsCanOwnFocus) playerControlFocus.onControlFocused()
                viewModel.scheduleHideControls()
            },
            focusRequester = skipIntroFocusRequester,
            downFocusRequester = if (uiState.showControls) progressBarFocusRequester else null,
            upFocusRequester = if (uiState.showSubtitleDelayOverlay || uiState.showSubtitleTimingDialog) {
                if (subtitleDelayRemote.focus == SubtitleDelayFocusTarget.RESET) {
                    subtitleDelayResetFocusRequester
                } else {
                    subtitleDelaySyncLineFocusRequester
                }
            } else null,
            rightFocusRequester = if (uiState.postPlayMode is PostPlayMode.AutoPlay) nextEpisodeFocusRequester else null,
            onHideControls = {
                if (uiState.showControls) viewModel.hideControls()
                else viewModel.onEvent(PlayerEvent.OnToggleControls)
            },
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = NuvioTheme.spacing.xxl, bottom = skipButtonBottomPadding)
                .zIndex(2.1f)
                .then(playerControlsDim)
                .reportSubtitleClearance(subtitleClearanceGapPx) { skipClearancePx = it }
        )
        PostPlayOverlay(
            mode = postPlayOverlayMode,
            controlsVisible = uiState.showControls,
            blurUnwatchedEpisodes = uiState.blurUnwatchedEpisodes,
            nextEpisodeFocusRequester = nextEpisodeFocusRequester,
            progressBarFocusRequester = if (uiState.showControls) progressBarFocusRequester else null,
            leftFocusRequester = if (skipButtonActuallyVisible) skipIntroFocusRequester else null,
            onPlayNext = { viewModel.onEvent(PlayerEvent.OnPlayNextEpisode) },
            onContinueStillWatching = { viewModel.onEvent(PlayerEvent.OnStillWatchingContinue) },
            onDismissStillWatching = { viewModel.onEvent(PlayerEvent.OnDismissStillWatchingPrompt) },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .onFocusChanged { if (it.hasFocus && controlsCanOwnFocus) playerControlFocus.onControlFocused() }
                .onPreviewKeyEvent { event ->
                    if (playerControlsVisible && event.nativeKeyEvent.action == KeyEvent.ACTION_DOWN &&
                        event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                        viewModel.hideControls()
                        true
                    } else false
                }
                .padding(end = 26.dp, bottom = if (uiState.showControls) 122.dp else 30.dp)
                .zIndex(2.1f)
                .then(playerControlsDim)
                .reportSubtitleClearance(subtitleClearanceGapPx) { postPlayClearancePx = it },
        )

        // Parental guide overlay (shows when video first starts playing)
        ParentalGuideOverlay(
            warnings = uiState.parentalWarnings,
            isVisible = uiState.showParentalGuide,
            onAnimationComplete = {
                viewModel.onEvent(PlayerEvent.OnParentalGuideHide)
            },
            modifier = Modifier
                .align(Alignment.TopStart)
                .then(playerControlsDim)
        )

        DisplayModeOverlay(
            info = uiState.displayModeInfo,
            isVisible = uiState.showDisplayModeInfo,
            onAnimationComplete = {
                viewModel.onEvent(PlayerEvent.OnHideDisplayModeInfo)
            },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .zIndex(2.2f)
                .then(playerControlsDim)
        )

        val showClockOverlay = uiState.showControls && uiState.osdClockEnabled && uiState.error == null &&
            !playbackPanelOpen && !uiState.showLoadingOverlay && !uiState.showPauseOverlay &&
            !uiState.showMoreDialog && !uiState.showDisplayModeInfo && !postPlayRecommendationState.isVisible

        AnimatedVisibility(
            visible = showClockOverlay,
            enter = fadeIn(animationSpec = tween(150)),
            exit = fadeOut(animationSpec = tween(150)),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 50.dp, top = 20.dp)
                .zIndex(2.15f)
                .then(playerControlsDim)
        ) {
            PlayerClockOverlayHost(
                viewModel = viewModel,
                playbackSpeed = uiState.playbackSpeed,
                isPlaying = uiState.isPlaying,
            )
        }

        // Controls overlay
        AnimatedVisibility(
            visible = playerControlsVisible,
            enter = fadeIn(animationSpec = tween(PLAYER_CONTROLS_FADE_DURATION_MS)),
            exit = fadeOut(animationSpec = tween(PLAYER_CONTROLS_FADE_DURATION_MS)),
            modifier = playerControlsDim
        ) {
            val context = LocalContext.current
            PlayerControlsOverlay(
                seekArtwork = seekArtwork,
                uiState = uiState,
                canSeek = canSeek,
                playerBadges = playerBadges,
                viewModel = viewModel,
                subtitleReportingActive = playerControlsVisible,
                onSubtitleClearanceChanged = {
                    if (latestPlayerControlsVisible) subtitleControlsClearancePx = it
                },
                playPauseFocusRequester = playPauseFocusRequester,
                panelOpeners = panelOpeners,
                progressBarFocusRequester = progressBarFocusRequester,
                onVodSeekDirection = seekDirections::handle,
                streamInfoFocusRequester = streamInfoFocusRequester,
                reportCodeVisible = reportCodeVisible,
                progressBarUpFocusRequester = when {
                    skipButtonActuallyVisible -> skipIntroFocusRequester
                    uiState.postPlayMode is PostPlayMode.AutoPlay -> nextEpisodeFocusRequester
                    else -> null
                },
                onPlayPause = { viewModel.onEvent(PlayerEvent.OnPlayPause) },
                onPlayPreviousEpisode = {
                    uiState.episodeNeighbors.previous?.let { viewModel.onEvent(PlayerEvent.OnNavigateEpisode(it.id)) }
                },
                onPlayNextEpisode = {
                    val next = uiState.episodeNeighbors.next
                    if (next != null) viewModel.onEvent(PlayerEvent.OnNavigateEpisode(next.id))
                    else if (uiState.contentType in listOf("other", "cloud")) viewModel.onEvent(PlayerEvent.OnPlayNextEpisode)
                },
                onShowChaptersPanel = { viewModel.onEvent(PlayerEvent.OnShowChaptersPanel) },
                onShowEpisodesPanel = { viewModel.onEvent(PlayerEvent.OnShowEpisodesPanel) },
                onShowSourcesPanel = {
                    focusAlternateSource = false
                    viewModel.onEvent(PlayerEvent.OnShowSourcesPanel)
                },
                onShowPartyPanel = if (partyAvailable && viewModel.canUseParty) {
                    { viewModel.onEvent(PlayerEvent.OnShowPartyPanel) }
                } else {
                    null
                },
                partyActive = partyState.party != null,
                onShowAudioDialog = { viewModel.onEvent(PlayerEvent.OnShowAudioOverlay) },
                onShowSubtitleDialog = { viewModel.onEvent(PlayerEvent.OnShowSubtitleOverlay) },
                onShowSpeedDialog = { viewModel.onEvent(PlayerEvent.OnShowSpeedDialog) },
                onToggleAspectRatio = {
                    Log.d("PlayerScreen", "onToggleAspectRatio called - dispatching event")
                    viewModel.onEvent(PlayerEvent.OnToggleAspectRatio)
                },
                onSwitchPlayerEngine = { viewModel.onEvent(PlayerEvent.OnSwitchInternalPlayerEngine) },
                onReportPlaybackIssue = { viewModel.onEvent(PlayerEvent.OnReportPlaybackIssue) },
                onToggleMoreActions = {
                    if (uiState.showMoreDialog) {
                        viewModel.onEvent(PlayerEvent.OnDismissMoreDialog)
                    } else {
                        viewModel.onEvent(PlayerEvent.OnShowMoreDialog)
                    }
                },
                onOpenInExternalPlayer = {
                    if (!externalHandoffInProgress) {
                        externalHandoffInProgress = true
                        val timeline = viewModel.playbackTimeline.value
                        val completed = !timeline.isLive &&
                            timeline.duration > 0L &&
                            (timeline.currentPosition.toFloat() / timeline.duration.toFloat()) >= WatchProgress.COMPLETED_THRESHOLD
                        viewModel.launchInExternalPlayer(context, timeline.currentPosition) { launched ->
                            externalHandoffInProgress = false
                            exit.afterExternalLaunch(launched) {
                                val (focusSeason, focusEpisode) = uiState.returnFocusSeasonEpisode(completed)
                                currentOnBackPress(
                                    uiState.currentVideoId,
                                    focusSeason,
                                    focusEpisode,
                                    autoPlayEnabledForBack,
                                    completed
                                )
                            }
                        }
                    }
                }.takeUnless { uiState.isServerStream },
                onShowStreamInfo = {
                    restoreStreamInfoFocus = true
                    viewModel.onEvent(PlayerEvent.OnShowStreamInfo)
                },
                onResetHideTimer = {
                    if (controlsCanOwnFocus) playerControlFocus.onControlFocused()
                    viewModel.scheduleHideControls()
                    viewModel.onUserInteraction()
                },
                onHideControls = { viewModel.hideControls() },
                onBack = { exitPlayer() },
                skipButtonVisible = skipButtonActuallyVisible
            )
        }

        // Aspect ratio indicator (floating pill)
        AnimatedVisibility(
            visible = uiState.showAspectRatioIndicator,
            enter = fadeIn(animationSpec = tween(200)),
            exit = fadeOut(animationSpec = tween(200)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 80.dp)
                .then(playerControlsDim)
        ) {
            AspectRatioIndicator(text = uiState.aspectRatioIndicatorText)
        }

        AnimatedVisibility(
            visible = uiState.showStreamSourceIndicator,
            enter = fadeIn(animationSpec = tween(NuvioMotion.tokens.durations.fast)),
            exit = fadeOut(animationSpec = tween(NuvioMotion.tokens.durations.fast)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 128.dp)
                .then(playerControlsDim)
        ) {
            StreamSourceIndicator(text = uiState.streamSourceIndicatorText)
        }

        partyState.party?.let { party ->
            val waitingNames = if (partyPlayback?.paused == true && partyPlayback?.waiting == true) {
                PartySync.waitingMemberIds(party, emptySet())
                    .filter { it != party.memberId }
                    .mapNotNull { id -> party.member(id)?.displayName }
            } else {
                emptyList()
            }
            val noticeText = partyNotice?.let { notice -> partyNoticeText(notice) }
            val partyPausedBehind = uiState.partyBehind && !uiState.isPlaying && !uiState.isBuffering
            PartyStatusPill(
                visible = (uiState.showControls || waitingNames.isNotEmpty() || !party.connected || noticeText != null || partyPausedBehind) &&
                    !uiState.showPartyPanel && uiState.error == null,
                members = party.members,
                message = when {
                    !party.connected -> stringResource(R.string.party_reconnecting)
                    waitingNames.isNotEmpty() -> stringResource(R.string.party_waiting_for, waitingNames.joinToString())
                    partyPlayback?.waiting == true -> stringResource(R.string.party_waiting)
                    noticeText != null -> noticeText
                    partyPausedBehind -> stringResource(R.string.party_paused_for_you)
                    uiState.partyBehind -> uiState.partyBehindMs?.let { stringResource(R.string.party_behind, formatPlaybackTime(it)) }
                    else -> null
                },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 28.dp)
                    .then(playerControlsDim)
            )
        }

        AnimatedVisibility(
            visible = uiState.showPlayerEngineSwitchInfo && uiState.error == null,
            enter = fadeIn(animationSpec = tween(NuvioMotion.tokens.durations.fast)),
            exit = fadeOut(animationSpec = tween(NuvioMotion.tokens.durations.fast)),
            modifier = Modifier
                .align(Alignment.Center)
                .zIndex(2.35f)
                .then(playerControlsDim)
        ) {
            PlayerEngineSwitchIndicator(
                title = stringResource(R.string.player_engine_switching_title),
                message = uiState.playerEngineSwitchInfoText
            )
        }

        AnimatedVisibility(
            visible = uiState.showSubtitleDelayOverlay && !uiState.showControls &&
                uiState.error == null && !uiState.showLoadingOverlay && !uiState.showPauseOverlay &&
                !playbackPanelOpen && !uiState.showSubtitleTimingDialog,
            enter = fadeIn(animationSpec = tween(120)),
            exit = fadeOut(animationSpec = tween(120)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 44.dp)
                .zIndex(2.3f)
                .then(playerControlsDim)
        ) {
            SubtitleDelayOverlay(
                subtitleDelayMs = uiState.subtitleDelayMs,
                isResetButtonFocused = subtitleDelayRemote.focus == SubtitleDelayFocusTarget.RESET,
                isSyncLineButtonFocused = subtitleDelayRemote.focus == SubtitleDelayFocusTarget.SYNC_LINE,
                isSliderFocused = subtitleDelayRemote.focus == SubtitleDelayFocusTarget.SLIDER,
                resetFocusRequester = subtitleDelayResetFocusRequester,
                syncLineFocusRequester = subtitleDelaySyncLineFocusRequester,
                onResetFocused = { subtitleDelayRemote.focus = SubtitleDelayFocusTarget.RESET },
                onSyncLineFocused = { subtitleDelayRemote.focus = SubtitleDelayFocusTarget.SYNC_LINE },
                onResetDelay = {
                    viewModel.onEvent(PlayerEvent.OnResetSubtitleDelay())
                    subtitleDelayRemote.focus = SubtitleDelayFocusTarget.SLIDER
                },
                onOpenSyncByLine = {
                    subtitleDelayRemote.focus = SubtitleDelayFocusTarget.SLIDER
                    // Card onClick already runs on confirm KEY_UP â€” no trailing release
                    // to swallow. KEY_DOWN open (SYNC_LINE branch above) sets the flag.
                    viewModel.onEvent(PlayerEvent.OnShowSubtitleTimingDialog)
                }
            )
        }

        AnimatedVisibility(
            visible = seekOverlayVisible,
            enter = fadeIn(animationSpec = tween(150)),
            exit = fadeOut(animationSpec = tween(150)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .reportSubtitleClearance(subtitleClearanceGapPx) { seekClearancePx = it }
                .then(playerControlsDim)
        ) {
            SeekOverlayHost(viewModel = viewModel, chapters = uiState.chapters, seekArtwork = seekArtwork)
        }

        PlayerSidePanel(
            visible = uiState.showChaptersPanel && uiState.chapters.isNotEmpty() && uiState.error == null,
            modifier = playerControlsDim
        ) {
            val chaptersTimeline by viewModel.playbackTimeline.collectAsState()
            ChaptersSidePanel(
                chapters = uiState.chapters,
                positionMs = chaptersTimeline.currentPosition,
                durationMs = chaptersTimeline.duration,
                focusRequester = chaptersFocusRequester,
                onChapterSelected = { viewModel.onEvent(PlayerEvent.OnSelectChapter(it)) },
                onClose = { viewModel.onEvent(PlayerEvent.OnDismissChaptersPanel) },
                modifier = Modifier.align(Alignment.CenterEnd)
            )
        }

        PlayerSidePanel(
            visible = uiState.showEpisodesPanel && uiState.error == null,
            modifier = playerControlsDim
        ) {
            val pickerVideo = uiState.episodeStreamsVideo
            EpisodesSidePanel(
                uiState = uiState,
                episodesFocusRequester = episodesFocusRequester,
                streamsFocusRequester = streamsFocusRequester,
                onClose = { viewModel.onEvent(PlayerEvent.OnDismissEpisodesPanel) },
                onBackToEpisodes = { viewModel.onEvent(PlayerEvent.OnBackFromEpisodeStreams) },
                onReloadEpisodeStreams = { viewModel.onEvent(PlayerEvent.OnReloadEpisodeStreams) },
                onSeasonSelected = { viewModel.onEvent(PlayerEvent.OnEpisodeSeasonSelected(it)) },
                onAddonFilterSelected = { viewModel.onEvent(PlayerEvent.OnEpisodeAddonFilterSelected(it)) },
                onEpisodeSelected = { viewModel.onEvent(PlayerEvent.OnEpisodeSelected(it)) },
                onEpisodeManualPlay = {
                    viewModel.onEvent(PlayerEvent.OnEpisodeSelected(it, manualSelection = true))
                },
                onStreamSelected = { stream ->
                    pickerVideo?.let { video ->
                        viewModel.onEvent(PlayerEvent.OnEpisodeStreamSelected(stream, video))
                    }
                },
                modifier = Modifier.align(Alignment.CenterEnd)
            )
        }

        PlayerSidePanel(
            visible = uiState.showSourcesPanel,
            modifier = playerControlsDim
        ) {
            StreamSourcesSidePanel(
                uiState = uiState,
                currentFilename = viewModel.playerStreamFilename(),
                currentRequestHeaders = viewModel.getCurrentHeaders(),
                currentResponseHeaders = viewModel.controller.currentStreamResponseHeaders,
                streamsFocusRequester = sourceStreamsFocusRequester,
                focusAlternateSource = focusAlternateSource,
                onClose = {
                    if (uiState.currentStreamUrl.isNullOrBlank()) {
                        exitPlayer()
                    } else {
                        viewModel.onEvent(PlayerEvent.OnDismissSourcesPanel)
                    }
                },
                onReload = { viewModel.onEvent(PlayerEvent.OnReloadSourceStreams) },
                onAddonFilterSelected = { viewModel.onEvent(PlayerEvent.OnSourceAddonFilterSelected(it)) },
                onStreamSelected = { viewModel.onEvent(PlayerEvent.OnSourceStreamSelected(it)) },
                onExpandStreams = { viewModel.controller.expandSourceFilteredStreamsIfNeeded() },
                modifier = Modifier.align(Alignment.CenterEnd)
            )
        }

        PlayerSidePanel(
            visible = uiState.showPartyPanel && uiState.error == null,
            modifier = playerControlsDim
        ) {
            PartyPanel(
                state = partyState,
                profile = partyProfile,
                playerMedia = viewModel.partyMedia,
                isSupported = partyAvailable,
                canStart = partyCanUse,
                canShareStream = viewModel.currentPartyStream() != null,
                onStart = { viewModel.startParty() },
                onSwitchParty = { viewModel.switchParty() },
                onWatchWithParty = {
                    partyState.party?.media?.let { media ->
                        viewModel.onEvent(PlayerEvent.OnDismissPartyPanel)
                        exit.finish { onOpenPartyMedia(media) }
                    }
                },
                onLeave = {
                    viewModel.onEvent(PlayerEvent.OnDismissPartyPanel)
                    viewModel.party.leave()
                },
                onEnd = {
                    viewModel.onEvent(PlayerEvent.OnDismissPartyPanel)
                    viewModel.party.end()
                },
                onRemove = { member -> viewModel.party.removeMember(member.id) },
                onHostOnlyChange = { enabled -> viewModel.party.setHostOnly(enabled) },
                onSharingChange = { enabled -> viewModel.party.setSharing(enabled) },
                behindMs = if (uiState.partyBehind) uiState.partyBehindMs ?: 0L else null,
                onCatchUp = {
                    viewModel.catchUpParty()
                    viewModel.onEvent(PlayerEvent.OnDismissPartyPanel)
                },
                onClose = { viewModel.onEvent(PlayerEvent.OnDismissPartyPanel) },
                modifier = Modifier.align(Alignment.CenterEnd)
            )
        }

        // Audio track dialog
        AudioSelectionOverlay(
            visible = uiState.showAudioOverlay,
            onOpenSubtitles = { viewModel.onEvent(PlayerEvent.OnShowSubtitleOverlay) },
            tracks = uiState.serverAudioTracks.ifEmpty { uiState.audioTracks },
            selectedIndex = uiState.serverAudioTracks.firstOrNull { it.isSelected }?.index ?: uiState.selectedAudioTrackIndex,
            audioDelayMs = uiState.audioDelayMs,
            audioAmplificationDb = uiState.audioAmplificationDb,
            isAmplificationAvailable = uiState.isAudioAmplificationAvailable,
            persistAmplification = uiState.persistAudioAmplification,
            centerMixLevelDb = uiState.centerMixLevelDb,
            isCenterMixAvailable = uiState.isCenterMixAvailable,
            nightMode = uiState.nightMode,
            isNightModeAvailable = uiState.isNightModeAvailable,
            onTrackSelected = { viewModel.onEvent(PlayerEvent.OnSelectAudioTrack(it)) },
            onAudioDelayChange = { viewModel.onEvent(PlayerEvent.OnSetAudioDelayMs(it)) },
            onAmplificationChange = { viewModel.onEvent(PlayerEvent.OnSetAudioAmplificationDb(it)) },
            onPersistAmplificationChange = {
                viewModel.onEvent(PlayerEvent.OnSetPersistAudioAmplification(it))
            },
            onCenterMixLevelChange = {
                viewModel.onEvent(PlayerEvent.OnSetCenterMixLevelDb(it))
            },
            onNightModeChange = { viewModel.onEvent(PlayerEvent.OnSetNightMode(it)) },
            onDismiss = { viewModel.onEvent(PlayerEvent.OnDismissTransientOverlay) },
            modifier = Modifier
                .fillMaxSize()
                .zIndex(2.6f)
                .then(playerControlsDim)
        )

        SubtitleSelectionOverlay(
            visible = uiState.showSubtitleOverlay,
            onOpenAudio = { viewModel.onEvent(PlayerEvent.OnShowAudioOverlay) },
            internalTracks = uiState.serverSubtitleTracks.ifEmpty { uiState.subtitleTracks },
            selectedInternalIndex = if (uiState.serverSubtitleTracks.isEmpty()) {
                uiState.selectedSubtitleTrackIndex
            } else {
                uiState.serverSubtitleTracks.firstOrNull { it.isSelected }?.index ?: -1
            },
            addonSubtitles = uiState.addonSubtitles,
            selectedAddonSubtitle = uiState.selectedAddonSubtitle,
            subtitleStyle = rememberCaptionEditorStyle(uiState.editableSubtitleStyle),
            isEditingHdrStyle = uiState.isEditingHdrSubtitleStyle,
            subtitleDelayMs = uiState.subtitleDelayMs,
            installedSubtitleAddonOrder = uiState.installedSubtitleAddonOrder,
            isLoadingAddons = uiState.isLoadingAddonSubtitles,
            useLibass = uiState.useLibass,
            isUsingMpv = uiState.internalPlayerEngine == InternalPlayerEngine.MVP_PLAYER,
            onInternalTrackSelected = { viewModel.onEvent(PlayerEvent.OnSelectSubtitleTrack(it)) },
            onAddonSubtitleSelected = { viewModel.onEvent(PlayerEvent.OnSelectAddonSubtitle(it)) },
            onDisableSubtitles = { viewModel.onEvent(PlayerEvent.OnDisableSubtitles) },
            editingStyle = editingCaptionStyle,
            onEditingStyleChange = { editingCaptionStyle = it },
            onEvent = { viewModel.onEvent(it) },
            onDismiss = { viewModel.onEvent(PlayerEvent.OnDismissTransientOverlay) },
            modifier = Modifier
                .fillMaxSize()
                .zIndex(2.6f)
                .then(playerControlsDim)
        )

        PlayerOverlayScaffold(
            visible = uiState.showSubtitleTimingDialog &&
                uiState.error == null &&
                !uiState.showLoadingOverlay &&
                !uiState.showPauseOverlay &&
                !uiState.showEpisodesPanel &&
                !uiState.showSourcesPanel && !uiState.showChaptersPanel &&
                !uiState.showPartyPanel &&
                !uiState.showAudioOverlay &&
                !uiState.showSubtitleOverlay &&
                !uiState.showSubtitleDelayOverlay &&
                !uiState.showSpeedDialog &&
                !uiState.showMoreDialog,
            onDismiss = ::dismissCaptionTiming,
            modifier = Modifier
                .fillMaxSize()
                .zIndex(2.35f)
                .then(playerControlsDim),
            captureKeys = false,
            contentPadding = PaddingValues(top = 44.dp)
        ) {
            SubtitleTimingDialogHost(
                viewModel = viewModel,
                modifier = Modifier.align(Alignment.TopCenter),
                subtitleDelayMs = uiState.subtitleDelayMs,
                selectedAddonSubtitle = uiState.selectedAddonSubtitle,
                cues = uiState.subtitleAutoSyncCues,
                capturedVideoMs = uiState.subtitleAutoSyncCapturedVideoMs,
                statusMessage = uiState.subtitleAutoSyncStatus,
                errorMessage = uiState.subtitleAutoSyncError,
                isLoadingCues = uiState.subtitleAutoSyncLoading,
                onCaptureNow = { viewModel.onEvent(PlayerEvent.OnCaptureSubtitleAutoSyncTime) },
                onCueSelected = { cue ->
                    viewModel.onEvent(PlayerEvent.OnApplySubtitleAutoSyncCue(cue.startTimeMs))
                }
            )
        }

        if (uiState.showSpeedDialog) {
            SpeedSelectionDialog(
                currentSpeed = uiState.playbackSpeed,
                onSpeedSelected = { viewModel.onEvent(PlayerEvent.OnSetPlaybackSpeed(it)) },
                onDismiss = { viewModel.onEvent(PlayerEvent.OnDismissTransientOverlay) },
                brightness = uiState.playerControlsBrightness
            )
        }
    }
}
