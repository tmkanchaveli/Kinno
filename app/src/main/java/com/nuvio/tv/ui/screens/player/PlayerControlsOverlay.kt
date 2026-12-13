@file:OptIn(
    ExperimentalTvMaterial3Api::class,
    androidx.compose.ui.ExperimentalComposeUiApi::class
)

package com.nuvio.tv.ui.screens.player

import android.view.KeyEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Toc
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.Border
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.data.local.InternalPlayerEngine
import com.nuvio.tv.domain.model.StreamBadge
import com.nuvio.tv.ui.components.HeroMetadataText
import com.nuvio.tv.ui.screens.detail.requestFocusIfAttached
import com.nuvio.tv.ui.screens.party.ConfirmDialog
import com.nuvio.tv.ui.theme.NuvioMotion
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.rememberRawSvgPainter
import com.nuvio.tv.ui.util.tvPointerActivation
import kotlin.math.roundToInt

private val LocalCompactPlayerControls = staticCompositionLocalOf { false }

internal val LocalPlayerUtilityFocus = staticCompositionLocalOf<PlayerUtilityFocus?> { null }
internal val PlayerUtilityCaptionLineHeight = 15.sp

internal class PlayerUtilityFocus {
    data class Caption(val label: String, val bounds: Rect?)

    var caption by mutableStateOf<Caption?>(null)
        private set
    private var owner: Any? = null

    fun report(key: Any, label: String, focused: Boolean, bounds: Rect?) {
        if (focused) {
            owner = key
            caption = Caption(label, bounds)
        } else if (owner === key) {
            owner = null
            caption = null
        }
    }
}

@Composable
internal fun PlayerUtilityCaption(focus: PlayerUtilityFocus, sideInset: Dp, modifier: Modifier = Modifier) {
    val caption = focus.caption ?: return
    val anchor = caption.bounds?.takeIf { it.width > 0f && it.height > 0f } ?: return
    var origin by remember { mutableStateOf(Offset.Zero) }
    // Measure separately from the dock so the label can cross the scroller's edges without moving the keys.
    Layout(
        modifier = modifier.onGloballyPositioned { origin = it.boundsInRoot().topLeft },
        content = {
            HeroMetadataText(
                text = caption.label,
                modifier = Modifier.clearAndSetSemantics { testTag = "player_utility_caption" },
                color = Color(0xFFD9E2E9),
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp, lineHeight = PlayerUtilityCaptionLineHeight),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        },
    ) { children, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val inset = sideInset.roundToPx().coerceAtMost(width / 2)
        val label = children.single().measure(constraints.copy(
            minWidth = 0, maxWidth = minOf(228.dp.roundToPx(), width - inset * 2), minHeight = 0,
        ))
        val center = anchor.center.x - origin.x
        val x = (center - label.width / 2f).roundToInt().coerceIn(inset, width - inset - label.width)
        val y = ((anchor.top - origin.y).roundToInt() - label.height - 1.dp.roundToPx()).coerceAtLeast(0)
        layout(width, height) {
            label.place(x, y)
        }
    }
}

@Composable
private fun Modifier.reportRightEdge(key: String, rights: MutableMap<String, Float>): Modifier {
    DisposableEffect(key, rights) {
        onDispose { rights.remove(key) }
    }
    return onGloballyPositioned { rights[key] = it.boundsInWindow().right }
}

@Composable
internal fun PlayerControlsOverlay(
    seekArtwork: PlayerSeekArtworkSession?,
    uiState: PlayerUiState,
    canSeek: Boolean,
    playerBadges: List<StreamBadge>,
    viewModel: PlayerViewModel,
    playPauseFocusRequester: FocusRequester,
    panelOpeners: PlayerPanelOpeners,
    progressBarFocusRequester: FocusRequester,
    streamInfoFocusRequester: FocusRequester,
    progressBarUpFocusRequester: FocusRequester? = null,
    onPlayPause: () -> Unit,
    onPlayPreviousEpisode: () -> Unit,
    onPlayNextEpisode: () -> Unit,
    onShowChaptersPanel: () -> Unit,
    onShowEpisodesPanel: () -> Unit,
    onShowSourcesPanel: () -> Unit,
    onShowPartyPanel: (() -> Unit)?,
    partyActive: Boolean,
    onShowAudioDialog: () -> Unit,
    onShowSubtitleDialog: () -> Unit,
    onShowSpeedDialog: () -> Unit,
    onToggleAspectRatio: () -> Unit,
    onSwitchPlayerEngine: () -> Unit,
    onReportPlaybackIssue: () -> Unit,
    onToggleMoreActions: () -> Unit,
    onOpenInExternalPlayer: (() -> Unit)?,
    onShowStreamInfo: () -> Unit,
    onResetHideTimer: () -> Unit,
    onHideControls: () -> Unit,
    onBack: () -> Unit,
    reportCodeVisible: Boolean,
    skipButtonVisible: Boolean = false,
    subtitleReportingActive: Boolean = true,
    onSubtitleClearanceChanged: (Float) -> Unit = {},
    onSubtitleTitleBoundsChanged: (Float, Float) -> Unit = { _, _ -> },
    onVodSeekDirection: ((android.view.KeyEvent) -> Boolean)? = null,
) {
    val density = LocalDensity.current
    val compact = !uiState.isLive && density.fontScale <= 1.25f &&
        LocalConfiguration.current.screenWidthDp >= 780
    val inlineTimeline = compact && canSeek && !uiState.seekBrowseActive && !uiState.showMoreDialog
    val sideInset = if (compact) 50.dp else 42.dp
    val clearanceOffsetPx = with(density) { (12.dp - SUBTITLE_CONTROLS_GAP).toPx() }
    val subtitleGapPx = with(density) { SUBTITLE_CONTROLS_GAP.toPx() }
    val latestClearanceCallback by rememberUpdatedState(onSubtitleClearanceChanged)
    val latestTitleBoundsCallback by rememberUpdatedState(onSubtitleTitleBoundsChanged)
    val titleRights = remember { mutableStateMapOf<String, Float>() }
    var progressBarClearancePx by remember { mutableFloatStateOf(0f) }
    val titleRightPx = titleRights.values.maxOrNull() ?: 0f
    var controlsClearancePx by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(subtitleReportingActive, controlsClearancePx) {
        if (subtitleReportingActive && controlsClearancePx > 0f) latestClearanceCallback(controlsClearancePx)
    }
    LaunchedEffect(subtitleReportingActive, progressBarClearancePx, titleRightPx) {
        if (subtitleReportingActive) latestTitleBoundsCallback(progressBarClearancePx, titleRightPx)
    }
    val customSourcePainter = rememberRawSvgPainter(R.raw.ic_player_source)
    val customAspectPainter = rememberRawSvgPainter(R.raw.ic_player_aspect_ratio)
    val customEpisodesPainter = rememberRawSvgPainter(R.raw.ic_player_episodes)
    var showEngineSwitchConfirm by remember { mutableStateOf(false) }
    val progressUpTarget = if (canSeek) progressBarFocusRequester else progressBarUpFocusRequester
    val utilityFocus = remember { PlayerUtilityFocus() }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(Color(0xEB0C1117))
                .onGloballyPositioned { coordinates ->
                    val rootHeight = coordinates.findRootCoordinates().size.height
                    val top = coordinates.boundsInRoot().top
                    if (rootHeight > 0) {
                        controlsClearancePx = (rootHeight - top - clearanceOffsetPx).coerceAtLeast(0f)
                    }
                }
                .padding(
                    start = sideInset, end = sideInset,
                    top = if (compact) 8.dp else 6.dp,
                    bottom = if (compact) 5.dp else 9.dp,
                )
        ) {
            val skipIntroVisible = uiState.activeSkipInterval != null

            AnimatedVisibility(
                visible = !skipIntroVisible,
                enter = fadeIn(animationSpec = tween(NuvioMotion.tokens.durations.fast)),
                exit = fadeOut(animationSpec = tween(NuvioMotion.tokens.durations.fast))
            ) {
                if (uiState.isLive) {
                    PlayerTransportHeading(uiState, playerBadges, Modifier.reportRightEdge("heading", titleRights))
                } else {
                    Box(Modifier.fillMaxWidth(0.75f)) {
                        PlayerTransportHeading(uiState, playerBadges,
                            Modifier.reportRightEdge("heading", titleRights), compact = compact)
                    }
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth()
            ) {

                val timeline: (@Composable () -> Unit)? = if (canSeek) {
                    {
                        DisposableEffect(Unit) {
                            onDispose { progressBarClearancePx = 0f }
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .onGloballyPositioned { coordinates ->
                                    val rootHeight = coordinates.findRootCoordinates().size.height
                                    if (rootHeight > 0) {
                                        progressBarClearancePx =
                                            (rootHeight - coordinates.boundsInRoot().top + subtitleGapPx).coerceAtLeast(0f)
                                    }
                                }
                        ) {
                            PlayerControlsProgressBarHost(
                                seekArtwork = seekArtwork,
                                viewModel = viewModel,
                                chapters = uiState.chapters,
                                focusRequester = progressBarFocusRequester,
                                upFocusRequester = progressBarUpFocusRequester,
                                downFocusRequester = playPauseFocusRequester,
                                onUpKey = onHideControls,
                                onFocused = onResetHideTimer,
                                onVodSeekDirection = onVodSeekDirection,
                                inline = inlineTimeline,
                                onClick = onPlayPause
                            )
                        }
                    }
                } else null

                // Control buttons row — always LTR regardless of locale
                CompositionLocalProvider(
                    LocalLayoutDirection provides LayoutDirection.Ltr,
                    LocalCompactPlayerControls provides compact,
                ) {
                    PlayerGlassDock(
                        timeline = timeline,
                        inlineTimeline = inlineTimeline,
                        utilityFocus = utilityFocus.takeUnless { uiState.isLive },
                        trailingContent = { PlayerControlsTimeTextHost(viewModel = viewModel) },
                        transportControls = {
                            if (uiState.hasEpisodeTransport) {
                                ControlButton(
                                    icon = Icons.Default.SkipPrevious,
                                    contentDescription = stringResource(R.string.player_previous_episode),
                                    enabled = uiState.episodeNeighbors.previous != null,
                                    onClick = onPlayPreviousEpisode,
                                    upFocusRequester = progressUpTarget,
                                    onDownKey = onHideControls,
                                    onFocused = onResetHideTimer,
                                )
                            }
                            ControlButton(
                                icon = if (uiState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = stringResource(if (uiState.isPlaying) R.string.cd_pause else R.string.cd_play),
                                onClick = onPlayPause,
                                primary = true,
                                focusRequester = playPauseFocusRequester,
                                upFocusRequester = progressUpTarget,
                                onDownKey = onHideControls,
                                onFocused = onResetHideTimer,
                            )
                            if (uiState.hasEpisodeTransport) {
                                ControlButton(
                                    icon = Icons.Default.SkipNext,
                                    contentDescription = stringResource(R.string.next_episode_label),
                                    enabled = uiState.episodeNeighbors.next != null,
                                    onClick = onPlayNextEpisode,
                                    upFocusRequester = progressUpTarget,
                                    onDownKey = onHideControls,
                                    onFocused = onResetHideTimer,
                                )
                            }
                        },
                    ) {
                        PlayerTracksControl(uiState, panelOpeners, progressUpTarget, onHideControls,
                            onResetHideTimer, onShowAudioDialog, onShowSubtitleDialog)
                        ControlButton(
                            icon = Icons.Default.SwapHoriz,
                            iconPainter = customSourcePainter,
                            contentDescription = stringResource(R.string.cd_sources),
                            onClick = { panelOpeners.opener = panelOpeners.sources; onShowSourcesPanel() },
                            focusRequester = panelOpeners.sources,
                            upFocusRequester = progressUpTarget,
                            onDownKey = onHideControls,
                            onFocused = onResetHideTimer
                        )

                        if (onShowPartyPanel != null) {
                            ControlButton(
                                icon = Icons.Rounded.Groups,
                                contentDescription = stringResource(R.string.party_title),
                                onClick = onShowPartyPanel,
                                upFocusRequester = progressUpTarget,
                                onDownKey = onHideControls,
                                onFocused = onResetHideTimer,
                                contentColor = if (partyActive) NuvioTheme.colors.Secondary else Color.White
                            )
                        }

                        AnimatedVisibility(
                            visible = uiState.showMoreDialog,
                            enter = slideInHorizontally(
                                animationSpec = tween(NuvioMotion.tokens.durations.fast),
                                initialOffsetX = { it / 2 }
                            ) + fadeIn(animationSpec = tween(NuvioMotion.tokens.durations.fast)),
                            exit = slideOutHorizontally(
                                animationSpec = tween(160),
                                targetOffsetX = { it / 2 }
                            ) + fadeOut(animationSpec = tween(160))
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (uiState.hasEpisodeTransport) {
                                    ControlButton(Icons.AutoMirrored.Filled.List, iconPainter = customEpisodesPainter,
                                        contentDescription = stringResource(R.string.cd_episodes), onClick = onShowEpisodesPanel,
                                        upFocusRequester = progressUpTarget, onDownKey = onHideControls, onFocused = onResetHideTimer)
                                } else if (uiState.nextEpisode?.hasAired == true &&
                                    (uiState.postPlayMode as? PostPlayMode.AutoPlay)?.let { !it.searching && it.countdownSec == null } != false) {
                                    ControlButton(Icons.Default.SkipNext, contentDescription = stringResource(R.string.next_episode_label),
                                        onClick = onPlayNextEpisode, upFocusRequester = progressUpTarget,
                                        onDownKey = onHideControls, onFocused = onResetHideTimer)
                                }
                                if (uiState.chapters.isNotEmpty() && !uiState.isLive) {
                                    ControlButton(Icons.AutoMirrored.Filled.Toc, contentDescription = stringResource(R.string.player_chapters),
                                        onClick = onShowChaptersPanel, upFocusRequester = progressUpTarget,
                                        onDownKey = onHideControls, onFocused = onResetHideTimer)
                                }
                                ControlButton(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back),
                                    onClick = onBack, upFocusRequester = progressUpTarget,
                                    onDownKey = onHideControls, onFocused = onResetHideTimer)
                                ControlButton(
                                    icon = Icons.Default.Speed,
                                    contentDescription = stringResource(R.string.cd_playback_speed),
                                    onClick = {
                                        onShowSpeedDialog()
                                    },
                                    upFocusRequester = progressUpTarget,
                                    onDownKey = onHideControls,
                                    onFocused = onResetHideTimer
                                )
                                ControlButton(
                                    icon = Icons.Default.AspectRatio,
                                    iconPainter = customAspectPainter,
                                    contentDescription = stringResource(R.string.cd_aspect_ratio),
                                    onClick = {
                                        onToggleAspectRatio()
                                    },
                                    upFocusRequester = progressUpTarget,
                                    onDownKey = onHideControls,
                                    onFocused = onResetHideTimer
                                )
                                ControlButton(
                                    icon = Icons.Default.SwapHoriz,
                                    contentDescription = stringResource(R.string.cd_switch_player_engine),
                                    onClick = { showEngineSwitchConfirm = true },
                                    upFocusRequester = progressUpTarget,
                                    onDownKey = onHideControls,
                                    onFocused = onResetHideTimer
                                )
                                onOpenInExternalPlayer?.let { openInExternalPlayer ->
                                    ControlButton(
                                        icon = Icons.AutoMirrored.Filled.OpenInNew,
                                        contentDescription = stringResource(R.string.cd_open_external_player),
                                        onClick = openInExternalPlayer,
                                        upFocusRequester = progressUpTarget,
                                        onDownKey = onHideControls,
                                        onFocused = onResetHideTimer
                                    )
                                }
                                ControlButton(
                                    icon = Icons.Default.Info,
                                    contentDescription = stringResource(R.string.cd_stream_info),
                                    onClick = {
                                        onShowStreamInfo()
                                    },
                                    focusRequester = streamInfoFocusRequester,
                                    upFocusRequester = progressUpTarget,
                                    onDownKey = onHideControls,
                                    onFocused = onResetHideTimer
                                )
                                if (uiState.playbackIssueReportsEnabled) {
                                    ReportControlButton(
                                        reportId = uiState.playbackIssueReportId,
                                        showReportId = reportCodeVisible,
                                        onClick = onReportPlaybackIssue,
                                        enabled = uiState.playbackIssueReportStatus != PlaybackIssueReportStatus.Sending &&
                                            uiState.playbackIssueReportStatus != PlaybackIssueReportStatus.Sent,
                                        upFocusRequester = progressUpTarget,
                                        onDownKey = onHideControls,
                                        onFocused = onResetHideTimer
                                    )
                                }
                            }
                        }

                        ControlButton(
                            icon = if (uiState.showMoreDialog) {
                                Icons.Default.Close
                            } else {
                                Icons.Default.MoreHoriz
                            },
                            contentDescription = if (uiState.showMoreDialog) stringResource(R.string.cd_close_more_actions) else stringResource(R.string.cd_more_actions),
                            onClick = onToggleMoreActions,
                            upFocusRequester = progressUpTarget,
                            onDownKey = onHideControls,
                            onFocused = onResetHideTimer
                        )
                    }
                }
            }
        }
        PlayerUtilityCaption(utilityFocus, sideInset, Modifier.matchParentSize())
    }

    if (showEngineSwitchConfirm) {
        val targetEngine = if (uiState.internalPlayerEngine == InternalPlayerEngine.MVP_PLAYER) {
            R.string.playback_engine_exoplayer
        } else {
            R.string.playback_engine_mvplayer
        }
        ConfirmDialog(
            title = stringResource(R.string.player_engine_switch_title, stringResource(targetEngine)),
            message = stringResource(R.string.player_engine_switch_message),
            confirmLabel = stringResource(R.string.action_switch),
            onConfirm = {
                showEngineSwitchConfirm = false
                onSwitchPlayerEngine()
            },
            onDismiss = { showEngineSwitchConfirm = false }
        )
    }
}

@Composable
private fun ReportControlButton(
    reportId: String?,
    showReportId: Boolean,
    onClick: () -> Unit,
    enabled: Boolean,
    upFocusRequester: FocusRequester?,
    onDownKey: () -> Unit,
    onFocused: () -> Unit
) {
    Box(contentAlignment = Alignment.Center) {
        ControlButton(
            icon = Icons.Default.BugReport,
            contentDescription = stringResource(R.string.player_report_issue),
            onClick = onClick,
            enabled = enabled,
            upFocusRequester = upFocusRequester,
            onDownKey = onDownKey,
            onFocused = onFocused
        )
        AnimatedVisibility(
            visible = showReportId && !reportId.isNullOrBlank(),
            enter = fadeIn(animationSpec = tween(NuvioMotion.tokens.durations.fast)),
            exit = fadeOut(animationSpec = tween(NuvioMotion.tokens.durations.fast)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = (-30).dp)
        ) {
            Text(
                text = reportId.orEmpty(),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                maxLines = 1,
                modifier = Modifier
                    .background(Color.Black.copy(alpha = 0.78f), RoundedCornerShape(5.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            )
        }
    }
}

@Composable
internal fun ControlButton(
    icon: ImageVector,
    iconPainter: Painter? = null,
    contentDescription: String,
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null,
    upFocusRequester: FocusRequester? = null,
    enabled: Boolean = true,
    onDownKey: (() -> Unit)? = null,
    onFocused: (() -> Unit)? = null,
    contentColor: Color = NuvioTheme.colors.TextPrimary,
    primary: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val compact = LocalCompactPlayerControls.current
    var isFocused by remember { mutableStateOf(false) }
    val utilityFocus = LocalPlayerUtilityFocus.current
    val focusOwner = remember { Any() }
    val buttonBounds = remember { mutableStateOf<Rect?>(null) }
    DisposableEffect(utilityFocus, contentDescription) {
        if (isFocused) utilityFocus?.report(focusOwner, contentDescription, true, buttonBounds.value)
        onDispose { utilityFocus?.report(focusOwner, contentDescription, false, null) }
    }
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    // The press scales the glyph only, keeping the remote focus target stationary.
    val iconScale = animateFloatAsState(if (pressed) 0.96f else 1f, tween(100), label = "playerKeyPress")

    Surface(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        modifier = modifier
            .size(if (primary && !compact) 60.dp else 48.dp)
            .playerGlassKey(primary, enabled, compact) { isFocused }
            .then(if (enabled) Modifier else Modifier.focusProperties { canFocus = false })
            .semantics { role = Role.Button }
            .tvPointerActivation(enabled = enabled, onClick = onClick)
            .then(
                if (focusRequester != null) Modifier.focusRequester(focusRequester)
                else Modifier
            )
            .then(
                if (upFocusRequester != null) {
                    Modifier.focusProperties { up = upFocusRequester }
                } else {
                    Modifier
                }
            )
            .then(if (utilityFocus == null) Modifier else Modifier.onGloballyPositioned { coordinates ->
                val bounds = coordinates.boundsInRoot()
                buttonBounds.value = bounds
                if (isFocused) utilityFocus.report(focusOwner, contentDescription, true, bounds)
            })
            .onPreviewKeyEvent { keyEvent ->
                if (
                    upFocusRequester != null &&
                    keyEvent.nativeKeyEvent.action == KeyEvent.ACTION_DOWN &&
                    keyEvent.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_UP
                ) {
                    upFocusRequester.requestFocusIfAttached()
                } else if (
                    onDownKey != null &&
                    keyEvent.nativeKeyEvent.action == KeyEvent.ACTION_DOWN &&
                    keyEvent.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                ) {
                    onDownKey.invoke()
                    true
                } else {
                    false
                }
            }
            .onFocusChanged {
                isFocused = it.isFocused
                utilityFocus?.report(focusOwner, contentDescription, it.isFocused, buttonBounds.value)
                if (it.isFocused) onFocused?.invoke()
            },
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            focusedContainerColor = Color.Transparent,
            contentColor = if (primary && !compact) Color(0xFF171A1C) else contentColor,
            focusedContentColor = if (compact) Color.White else Color(0xFF171A1C),
            pressedContainerColor = Color.Transparent,
            pressedContentColor = if (compact) Color.White else Color(0xFF171A1C),
            disabledContainerColor = Color.Transparent,
            disabledContentColor = Color.White.copy(alpha = 0.38f),
        ),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border.None),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = 1f),
        shape = ClickableSurfaceDefaults.shape(shape = CircleShape)
    ) {
        Box(Modifier.align(Alignment.Center), contentAlignment = Alignment.Center) {
            val iconModifier = Modifier.size(if (compact) 22.dp else if (primary) 30.dp else 23.dp)
                .graphicsLayer { scaleX = iconScale.value; scaleY = iconScale.value }
            if (iconPainter != null) Icon(iconPainter, contentDescription, iconModifier)
            else Icon(icon, contentDescription, iconModifier)
        }
    }
}
