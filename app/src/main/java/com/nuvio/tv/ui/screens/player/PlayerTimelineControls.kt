@file:OptIn(
    ExperimentalTvMaterial3Api::class,
    androidx.compose.ui.ExperimentalComposeUiApi::class
)

package com.nuvio.tv.ui.screens.player

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.screens.detail.requestFocusIfAttached
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.KinnoPetrol
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

// Leave room below the rail for its thumb. The full 48dp remains a remote focus target.
private val thumbBottomInset = 10.dp

@Composable
internal fun PlayerControlsProgressBarHost(
    seekArtwork: PlayerSeekArtworkSession?,
    viewModel: PlayerViewModel,
    chapters: List<PlayerChapter>,
    focusRequester: FocusRequester,
    upFocusRequester: FocusRequester? = null,
    downFocusRequester: FocusRequester? = null,
    onUpKey: (() -> Unit)? = null,
    onFocused: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    onVodSeekDirection: ((KeyEvent) -> Boolean)? = null,
    inline: Boolean = false,
) {
    val playbackTimeline by viewModel.playbackTimeline.collectAsState()
    val player by viewModel.uiState.collectAsState()
    val visibleChapters = if (playbackTimeline.isLive) emptyList() else chapters
    val target = player.pendingPreviewSeekPosition.takeIf { player.seekBrowseActive && !playbackTimeline.isLive }
    if (target == null && !inline) ChapterTitle(chapters = visibleChapters, positionMs = playbackTimeline.currentPosition)
    val times = if (inline) playerTransportTimes(playbackTimeline.currentPosition, playbackTimeline.duration) else null
    Row(
        modifier = Modifier.fillMaxWidth().then(if (inline) Modifier.testTag("player_time_readout") else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        times?.let { PlayerTransportTimestamp(it.first, inline = true) }
        Box(Modifier.weight(1f)) {
            ProgressBar(
                chapters = visibleChapters,
                currentPosition = target ?: playbackTimeline.currentPosition,
                duration = playbackTimeline.seekableLiveEdgeMs ?: playbackTimeline.duration,
                livePositionText = if (playbackTimeline.isLive) playerLivePositionText(playbackTimeline) else null,
                onSeekTo = { position ->
                    val event = if (target == null) PlayerEvent.OnSeekTo(position) else PlayerEvent.OnBrowseSeekBy(position - target)
                    viewModel.onEvent(event)
                },
                onSeekPreview = { delta ->
                    viewModel.onEvent(PlayerEvent.OnPreviewSeekBy(delta))
                },
                onSeekCommit = {
                    viewModel.onEvent(PlayerEvent.OnCommitPreviewSeek)
                },
                focusRequester = focusRequester,
                upFocusRequester = upFocusRequester,
                downFocusRequester = downFocusRequester,
                onUpKey = onUpKey,
                onFocused = onFocused,
                onClick = onClick,
                bufferedPosition = playbackTimeline.bufferedPosition,
                onVodSeekDirection = onVodSeekDirection.takeUnless { playbackTimeline.isLive },
                browsePreview = if (target == null) null else {
                    { PlayerSeekPreview(seekArtwork, target, visibleChapters) }
                },
                onCancelBrowse = { viewModel.onEvent(PlayerEvent.OnCancelPreviewSeek) },
                inline = inline,
            )
        }
        times?.let { PlayerTransportTimestamp(it.second, secondary = true, inline = true) }
    }
}

@Composable
internal fun PlayerControlsTimeTextHost(viewModel: PlayerViewModel) {
    val playbackTimeline by viewModel.playbackTimeline.collectAsState()
    val player by viewModel.uiState.collectAsState()
    if (player.seekBrowseActive && !playbackTimeline.isLive) {
        PlayerSeekHints()
    } else if (playbackTimeline.isLive) {
        PlayerLiveTime(playbackTimeline)
    } else {
        PlayerTransportTime(playbackTimeline.currentPosition, playbackTimeline.duration)
    }
}

@Composable
private fun playerLivePositionText(timeline: PlaybackTimelineState): String {
    val edge = timeline.seekableLiveEdgeMs
        ?: return stringResource(R.string.player_live_watched, formatTime(timeline.watchedDurationMs))
    val behind = LivePlaybackUiPolicy.timeBehindLiveMs(edge, timeline.currentPosition)
    return if (behind == 0L) stringResource(R.string.player_live_edge)
    else stringResource(R.string.player_live_watched, "−${formatTime(behind)}")
}

@Composable
private fun PlayerLiveTime(timeline: PlaybackTimelineState) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        val atEdge = timeline.seekableLiveEdgeMs?.let { LivePlaybackUiPolicy.timeBehindLiveMs(it, timeline.currentPosition) == 0L }
        if (atEdge == true) {
            Box(Modifier.size(7.dp).background(Color.White, CircleShape))
        }
        Text(
            text = playerLivePositionText(timeline),
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 18.sp, fontFeatureSettings = "tnum"),
            color = Color.White,
            maxLines = 1
        )
    }
}

@Composable
internal fun ProgressBar(
    currentPosition: Long,
    duration: Long,
    onSeekPreview: (Long) -> Unit,
    onSeekCommit: () -> Unit,
    focusRequester: FocusRequester? = null,
    upFocusRequester: FocusRequester? = null,
    downFocusRequester: FocusRequester? = null,
    onUpKey: (() -> Unit)? = null,
    onFocused: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    /** Position (ms) up to which content is buffered. Pass 0 to skip the overlay. */
    bufferedPosition: Long = 0L,
    /** Each chapter after the first gets a mark where it starts. */
    chapters: List<PlayerChapter> = emptyList(),
    onSeekTo: ((Long) -> Unit)? = null,
    interactive: Boolean = true,
    livePositionText: String? = null,
    onVodSeekDirection: ((KeyEvent) -> Boolean)? = null,
    browsePreview: (@Composable () -> Unit)? = null,
    onCancelBrowse: (() -> Unit)? = null,
    inline: Boolean = false,
) {
    val playedBrush = remember(inline) { SolidColor(if (inline) KinnoPetrol.Amber else Color(0xFFEAECEE)) }
    val seekBarLabel = stringResource(R.string.cd_seek_bar)
    val progress = if (duration > 0) {
        (currentPosition.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    } else 0f

    val bufferedProgress = if (duration > 0 && bufferedPosition > currentPosition) {
        (bufferedPosition.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    } else 0f

    var isFocused by remember { mutableStateOf(false) }
    var keyHeld by remember { mutableStateOf(false) }
    val showPreview = (keyHeld || !interactive || browsePreview != null) && duration > 0
    val confirmLabel = stringResource(R.string.profile_confirm)
    val cancelLabel = stringResource(R.string.action_cancel)
    val positionText = livePositionText ?: remember(currentPosition / 1000) { formatTime(currentPosition) }
    val timeDescription = remember(positionText, duration / 1000, duration > 0, livePositionText) {
        if (duration > 0 && livePositionText == null) "$positionText / ${formatTime(duration)}" else positionText
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (browsePreview == null) Modifier.height(48.dp) else Modifier)
            .drawBehind {
                if (isFocused) {
                    val stroke = 1.25.dp.toPx()
                    val height = (thumbBottomInset * 2).toPx().coerceAtMost(size.height)
                    val centerY = if (inline) size.height / 2 else size.height - thumbBottomInset.toPx()
                    val topLeft = Offset(stroke / 2, centerY - height / 2 + stroke / 2)
                    val bounds = Size((size.width - stroke).coerceAtLeast(0f), height - stroke)
                    val radius = CornerRadius(8.dp.toPx())
                    drawRoundRect(Color.White.copy(alpha = 0.08f), topLeft, bounds, radius)
                    drawRoundRect(Color.White.copy(alpha = 0.85f), topLeft, bounds, radius, style = Stroke(stroke))
                }
            }
            .then(
                if (focusRequester != null) Modifier.focusRequester(focusRequester)
                else Modifier
            )
            .then(
                if (upFocusRequester != null || downFocusRequester != null) {
                    Modifier.focusProperties {
                        upFocusRequester?.let { up = it }
                        downFocusRequester?.let { down = it }
                    }
                } else {
                    Modifier
                }
            )
            .onFocusChanged {
                isFocused = it.isFocused
                if (it.isFocused) onFocused?.invoke()
                else keyHeld = false
            }
            .semantics {
                contentDescription = seekBarLabel
                stateDescription = timeDescription
                progressBarRangeInfo = if (duration > 0) ProgressBarRangeInfo(progress, 0f..1f)
                    else ProgressBarRangeInfo.Indeterminate
                if (browsePreview != null && onCancelBrowse != null) {
                    customActions = listOf(
                        CustomAccessibilityAction(confirmLabel) {
                            onSeekCommit()
                            true
                        },
                        CustomAccessibilityAction(cancelLabel) {
                            onCancelBrowse()
                            true
                        }
                    )
                }
                if (interactive && duration > 0 && onSeekTo != null) {
                    setProgress { fraction ->
                        if (!fraction.isFinite()) return@setProgress false
                        onSeekTo((fraction.coerceIn(0f, 1f).toDouble() * duration).roundToLong())
                        true
                    }
                }
            }
            .onPreviewKeyEvent { keyEvent ->
                if (!interactive) return@onPreviewKeyEvent false
                if (onVodSeekDirection != null && (keyEvent.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_LEFT ||
                    keyEvent.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                    return@onPreviewKeyEvent onVodSeekDirection(keyEvent.nativeKeyEvent)
                }
                if (keyEvent.nativeKeyEvent.action == KeyEvent.ACTION_UP) {
                    when (keyEvent.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT,
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            keyHeld = false
                            onSeekCommit()
                            return@onPreviewKeyEvent true
                        }
                        KeyEvent.KEYCODE_DPAD_CENTER,
                        KeyEvent.KEYCODE_ENTER,
                        KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                            if (onClick != null) return@onPreviewKeyEvent true
                        }
                    }
                    return@onPreviewKeyEvent false
                }

                if (keyEvent.nativeKeyEvent.action == KeyEvent.ACTION_DOWN) {
                    when (keyEvent.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_DPAD_CENTER,
                        KeyEvent.KEYCODE_ENTER,
                        KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                            if (onClick != null) {
                                // Ignore key-repeat so holding OK doesn't toggle repeatedly.
                                if (keyEvent.nativeKeyEvent.repeatCount == 0) onClick()
                                true
                            } else {
                                false
                            }
                        }
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            downFocusRequester?.requestFocusIfAttached() == true
                        }
                        KeyEvent.KEYCODE_DPAD_UP -> {
                            if (upFocusRequester != null) {
                                upFocusRequester.requestFocusIfAttached()
                            } else if (onUpKey != null) {
                                onUpKey.invoke()
                                true
                            } else {
                                false
                            }
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            keyHeld = true
                            onSeekPreview(
                                PlayerScrubRates.deltaMsForKeyRepeat(
                                    repeatCount = keyEvent.nativeKeyEvent.repeatCount,
                                    forward = false
                                )
                            )
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            keyHeld = true
                            onSeekPreview(
                                PlayerScrubRates.deltaMsForKeyRepeat(
                                    repeatCount = keyEvent.nativeKeyEvent.repeatCount,
                                    forward = true
                                )
                            )
                            true
                        }
                        else -> false
                    }
                } else {
                    false
                }
            }
            .focusable(enabled = interactive),
        contentAlignment = Alignment.BottomCenter
    ) {
        val railHeight = if (inline) 4.dp else if (isFocused || showPreview) 8.dp else 6.dp
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (inline) Modifier.align(Alignment.Center) else Modifier.offset(y = railHeight / 2 - thumbBottomInset))
                .height(railHeight)
                .clip(CircleShape)
                .background(Color(0xFF54585B))
                .playerProgressFill(
                    progress = { progress },
                    bufferedProgress = { bufferedProgress },
                    bufferedColor = Color(0xFF85898D),
                    playedBrush = playedBrush
                )
                // Chapter marks, drawn over the fill.
                .drawBehind {
                    if (chapters.isNotEmpty() && duration > 0) {
                        val markWidth = 2.dp.toPx()
                        chapters.forEach { chapter ->
                            val fraction = chapter.startMs.toFloat() / duration.toFloat()
                            if (fraction <= 0f || fraction >= 1f) return@forEach
                            drawRect(
                                color = Color.Black.copy(alpha = 0.6f),
                                topLeft = Offset(size.width * fraction - markWidth / 2f, 0f),
                                size = Size(markWidth, size.height)
                            )
                        }
                    }
                }
        )
        // Keep the marker inside the rail at both endpoints.
        if (duration > 0) Box(Modifier.matchParentSize().drawBehind {
            val radius = (if (inline) 5.dp else if (isFocused || showPreview) 8.dp else 6.dp).toPx()
            val center = Offset((size.width * progress).coerceIn(radius, (size.width - radius).coerceAtLeast(radius)),
                if (inline) size.height / 2 else size.height - thumbBottomInset.toPx())
            drawCircle(Color.White, radius, center)
        })
        if (browsePreview != null) {
            PlayerSeekAnchor(progress, Modifier.fillMaxWidth().padding(bottom = 27.dp), browsePreview)
        } else if (showPreview) {
            PlayerScrubPositionLabel(positionText, progress,
                Modifier.fillMaxWidth().align(Alignment.TopCenter).padding(top = 2.dp))
        }
    }
}

/** The name of the chapter at [positionMs], or "Chapter N" when the file gives it none. */
@Composable
internal fun playerChapterTitleAt(chapters: List<PlayerChapter>, positionMs: Long): String? {
    val index = PlayerChapters.indexAt(chapters, positionMs)
    if (index < 0) return null
    return chapters[index].title?.takeIf { it.isNotBlank() } ?: stringResource(R.string.player_chapter_number, index + 1)
}

@Composable
private fun ChapterTitle(chapters: List<PlayerChapter>, positionMs: Long) {
    val title = playerChapterTitleAt(chapters, positionMs) ?: return
    Text(
        text = title,
        style = MaterialTheme.typography.bodyMedium,
        color = Color.White.copy(alpha = 0.9f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(bottom = NuvioTheme.spacing.xs)
    )
}

@Composable
private fun SeekOverlay(
    timeline: PlaybackTimelineState,
    chapters: List<PlayerChapter>,
    target: Long?,
    browsePreview: (@Composable () -> Unit)?,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val duration = timeline.seekableLiveEdgeMs ?: timeline.duration
    val visibleChapters = if (timeline.isLive) emptyList() else chapters
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .playerTransportScrim()
            .padding(horizontal = NuvioTheme.spacing.xxl, vertical = NuvioTheme.spacing.xl)
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            if (target == null) ChapterTitle(chapters = visibleChapters, positionMs = timeline.currentPosition)
            ProgressBar(
                currentPosition = target ?: timeline.currentPosition,
                duration = duration,
                onSeekPreview = {},
                onSeekCommit = onConfirm,
                bufferedPosition = timeline.bufferedPosition,
                chapters = visibleChapters,
                interactive = false,
                browsePreview = browsePreview,
                onCancelBrowse = onCancel,
                livePositionText = if (timeline.isLive) playerLivePositionText(timeline) else null,
            )
            if (target != null) {
                PlayerSeekHints()
            } else if (timeline.isLive) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Text(stringResource(R.string.player_live_edge),
                        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        color = Color.White)
                }
            } else {
                PlayerTransportTime(timeline.currentPosition, duration)
            }
        }
    }
}

@Composable
internal fun SeekOverlayHost(viewModel: PlayerViewModel, chapters: List<PlayerChapter>, seekArtwork: PlayerSeekArtworkSession?) {
    val playbackTimeline by viewModel.playbackTimeline.collectAsState()
    val player by viewModel.uiState.collectAsState()
    val target = player.pendingPreviewSeekPosition.takeIf { player.seekBrowseActive && !playbackTimeline.isLive }
    SeekOverlay(playbackTimeline, chapters, target,
        browsePreview = if (target == null) null else { { PlayerSeekPreview(seekArtwork, target, chapters) } },
        onConfirm = { viewModel.onEvent(PlayerEvent.OnCommitPreviewSeek) },
        onCancel = { viewModel.onEvent(PlayerEvent.OnCancelPreviewSeek) })
}

internal fun formatTime(millis: Long): String {
    if (millis <= 0) return "0:00"

    val hours = TimeUnit.MILLISECONDS.toHours(millis)
    val minutes = TimeUnit.MILLISECONDS.toMinutes(millis) % 60
    val seconds = TimeUnit.MILLISECONDS.toSeconds(millis) % 60

    return if (hours > 0) {
        String.format("%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format("%d:%02d", minutes, seconds)
    }
}
