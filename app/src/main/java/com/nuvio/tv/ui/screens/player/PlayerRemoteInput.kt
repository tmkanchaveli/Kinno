package com.nuvio.tv.ui.screens.player

import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import com.nuvio.tv.ui.screens.detail.requestFocusIfAttached

/** Focus targets are owned by the controls that lay them out. */
internal data class PlayerRemoteFocus(
    val progress: FocusRequester,
    val skip: FocusRequester, val nextEpisode: FocusRequester,
) {
    fun moveUp(canSeek: Boolean, skipVisible: Boolean, autoPlay: Boolean, hideControls: () -> Unit) {
        if (canSeek && progress.requestFocusIfAttached()) return
        if (skipVisible && skip.requestFocusIfAttached()) return
        if (autoPlay && nextEpisode.requestFocusIfAttached()) return
        hideControls()
    }
}

internal sealed interface PlayerRemoteCommand {
    data class Send(val event: PlayerEvent) : PlayerRemoteCommand
    data object Consume : PlayerRemoteCommand
    data object Back : PlayerRemoteCommand
    data object Exit : PlayerRemoteCommand
    data object FocusControls : PlayerRemoteCommand
    data object ToggleInfo : PlayerRemoteCommand
}

internal val PlayerUiState.playbackPanelOpen: Boolean
    get() = showEpisodesPanel || showSourcesPanel || showChaptersPanel || showPartyPanel || showAudioOverlay ||
        showSubtitleOverlay || showSpeedDialog

private val PlayerUiState.hiddenPlayingVod: Boolean
    get() = isPlaying && !isLive && !showControls && !playbackEnded && error == null &&
        !showLoadingOverlay && !showPauseOverlay && !showStreamInfoOverlay && !playbackPanelOpen &&
        !showMoreDialog && !showSubtitleTimingDialog && !showSubtitleDelayOverlay && postPlayMode == null &&
        (activeSkipInterval == null || skipIntervalDismissed)

/** Back and Captions take precedence over a focused control. Other keys bubble from that control. */
internal fun playerRemotePreview(
    action: Int, code: Int, postPlayHandlesBack: Boolean, delayVisible: Boolean, panelOpen: Boolean,
): PlayerRemoteCommand? = when {
    code == KeyEvent.KEYCODE_ESCAPE || (code == KeyEvent.KEYCODE_BACK && !postPlayHandlesBack) ->
        if (action == KeyEvent.ACTION_UP) PlayerRemoteCommand.Back else PlayerRemoteCommand.Consume
    code != KeyEvent.KEYCODE_CAPTIONS -> null
    action != KeyEvent.ACTION_UP -> PlayerRemoteCommand.Consume
    delayVisible -> PlayerRemoteCommand.Send(PlayerEvent.OnHideSubtitleDelayOverlay)
    panelOpen -> PlayerRemoteCommand.Consume
    else -> PlayerRemoteCommand.Send(PlayerEvent.OnShowSubtitleOverlay)
}

internal fun playerTransportCommand(
    action: Int, code: Int, repeatCount: Int, state: PlayerUiState,
    canSeek: Boolean, panelOpen: Boolean, skipVisible: Boolean,
): PlayerRemoteCommand? {
    if (panelOpen) return null
    val horizontal = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
    if (action == KeyEvent.ACTION_UP) {
        return if (horizontal && state.isLive && !state.showControls && canSeek) PlayerRemoteCommand.Send(PlayerEvent.OnCommitPreviewSeek) else null
    }
    if (action != KeyEvent.ACTION_DOWN) return null
    if (state.showPauseOverlay) return pausedRemoteCommand(code, state.isLive)

    return when (code) {
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER ->
            if (state.isLive && !state.showControls) PlayerRemoteCommand.Send(PlayerEvent.OnPlayPause) else null
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
            val overlayButtonsNeedFocus = skipVisible && state.postPlayMode is PostPlayMode.AutoPlay
            if (!state.isLive || state.showControls || overlayButtonsNeedFocus || !canSeek) null
            else PlayerRemoteCommand.Send(PlayerEvent.OnPreviewSeekBy(
                PlayerScrubRates.deltaMsForKeyRepeat(repeatCount, forward = code == KeyEvent.KEYCODE_DPAD_RIGHT)
            ))
        }
        KeyEvent.KEYCODE_DPAD_UP -> if (state.showControls) PlayerRemoteCommand.FocusControls
            else PlayerRemoteCommand.Send(PlayerEvent.OnToggleControls)
        KeyEvent.KEYCODE_DPAD_DOWN -> if (state.showControls) null else PlayerRemoteCommand.Send(PlayerEvent.OnToggleControls)
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> PlayerRemoteCommand.Send(PlayerEvent.OnPlayPause)
        KeyEvent.KEYCODE_MEDIA_PLAY -> if (state.isPlaying) PlayerRemoteCommand.Consume else PlayerRemoteCommand.Send(PlayerEvent.OnPlayPause)
        KeyEvent.KEYCODE_MEDIA_PAUSE -> if (state.isPlaying) PlayerRemoteCommand.Send(PlayerEvent.OnPlayPause) else PlayerRemoteCommand.Consume
        KeyEvent.KEYCODE_MEDIA_STOP -> PlayerRemoteCommand.Exit
        KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_CHANNEL_UP,
        KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_CHANNEL_DOWN ->
            if (state.chapters.isEmpty()) null else PlayerRemoteCommand.Send(PlayerEvent.OnSkipChapter(
                forward = code == KeyEvent.KEYCODE_MEDIA_NEXT || code == KeyEvent.KEYCODE_CHANNEL_UP
            ))
        KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND ->
            if (!canSeek) null else PlayerRemoteCommand.Send(PlayerEvent.OnSeekBy(
                PlayerScrubRates.deltaMsForKeyRepeat(repeatCount, forward = code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
            ))
        KeyEvent.KEYCODE_INFO -> PlayerRemoteCommand.ToggleInfo
        else -> null
    }
}

private fun pausedRemoteCommand(code: Int, isLive: Boolean): PlayerRemoteCommand? = when (code) {
    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER ->
        if (isLive) PlayerRemoteCommand.Send(PlayerEvent.OnPlayPause) else null
    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY -> PlayerRemoteCommand.Send(PlayerEvent.OnPlayPause)
    KeyEvent.KEYCODE_MEDIA_PAUSE -> PlayerRemoteCommand.Consume
    KeyEvent.KEYCODE_MEDIA_STOP -> PlayerRemoteCommand.Exit
    else -> PlayerRemoteCommand.Send(PlayerEvent.OnDismissPauseOverlay)
}

@Composable
internal fun Modifier.reopenHiddenVodDock(
    viewModel: PlayerViewModel,
    playbackActive: Boolean,
): Modifier {
    var reopenDownTime by remember(viewModel) { mutableLongStateOf(-1L) }
    return onPreviewKeyEvent { key ->
        val event = key.nativeKeyEvent
        if (event.keyCode != KeyEvent.KEYCODE_DPAD_DOWN) return@onPreviewKeyEvent false
        if (event.downTime == reopenDownTime) {
            if (event.action == KeyEvent.ACTION_UP) reopenDownTime = -1L
            return@onPreviewKeyEvent true
        }
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0 || !playbackActive ||
            !viewModel.uiState.value.hiddenPlayingVod || viewModel.controller.vodSourceWait.offer.value != null ||
            viewModel.postPlayRecommendationUiState.value.isVisible) return@onPreviewKeyEvent false

        // An outgoing dock button can still own focus between the timer firing and the next frame.
        reopenDownTime = event.downTime
        viewModel.onEvent(PlayerEvent.OnToggleControls)
        true
    }
}

internal fun Modifier.playerRemoteInput(
    viewModel: PlayerViewModel,
    state: PlayerUiState,
    delayRemote: SubtitleDelayRemote,
    focus: PlayerRemoteFocus,
    panelOpen: Boolean,
    postPlayHandlesBack: Boolean,
    skipVisible: Boolean,
    rtl: Boolean,
    onBack: () -> Unit,
    onExit: () -> Unit,
    onToggleInfo: () -> Unit,
): Modifier {
    fun perform(command: PlayerRemoteCommand?): Boolean {
        when (command) {
            null -> return false
            PlayerRemoteCommand.Consume -> Unit
            PlayerRemoteCommand.Back -> onBack()
            PlayerRemoteCommand.Exit -> onExit()
            PlayerRemoteCommand.ToggleInfo -> onToggleInfo()
            PlayerRemoteCommand.FocusControls ->
                focus.moveUp(viewModel.playbackTimeline.value.canSeek, skipVisible, state.postPlayMode is PostPlayMode.AutoPlay, viewModel::hideControls)
            is PlayerRemoteCommand.Send -> viewModel.onEvent(command.event)
        }
        return true
    }

    return onPreviewKeyEvent { key ->
        val event = key.nativeKeyEvent
        delayRemote.consumeTimingConfirmRelease(event.action, event.keyCode) ||
            perform(playerRemotePreview(event.action, event.keyCode, postPlayHandlesBack, state.showSubtitleDelayOverlay, panelOpen))
    }.onKeyEvent { key ->
        val event = key.nativeKeyEvent
        (state.showSubtitleDelayOverlay && delayRemote.handle(event.action, event.keyCode, rtl, viewModel::onEvent)) ||
            perform(playerTransportCommand(event.action, event.keyCode, event.repeatCount, state,
                viewModel.playbackTimeline.value.canSeek, panelOpen, skipVisible))
    }
}
