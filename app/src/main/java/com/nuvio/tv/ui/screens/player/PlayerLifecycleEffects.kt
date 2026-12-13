package com.nuvio.tv.ui.screens.player

import android.os.Process
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.nuvio.tv.core.player.FrameRateUtils
import com.nuvio.tv.data.local.FrameRateMatchingMode

@Composable
internal fun PlayerLifecycleEffects(viewModel: PlayerViewModel, frameRateMatchingMode: FrameRateMatchingMode) {
    val activity = LocalActivity.current
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, activity, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    viewModel.pauseForLifecycle()
                }
                Lifecycle.Event.ON_STOP -> {
                    // This back stack entry also stops when the player is navigated away from or
                    // exited, where the normal release has to run; only act when the app itself
                    // left the foreground.
                    val hostActivity = activity as? ComponentActivity
                    if (
                        hostActivity != null &&
                        isAppBackgroundStop(
                            isFinishing = hostActivity.isFinishing,
                            isChangingConfigurations = hostActivity.isChangingConfigurations,
                            hostState = hostActivity.lifecycle.currentState
                        )
                    ) {
                        viewModel.releaseForBackground()
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    // Re-create the MediaSession so media controls work in foreground.
                    // Don't auto-resume playback — let the user press play.
                    viewModel.resumeForLifecycle()
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Inherit the previous UI-thread priority again when this screen leaves composition.
    DisposableEffect(Unit) {
        val tid = Process.myTid()
        val previousPriority = runCatching { Process.getThreadPriority(tid) }.getOrDefault(0)
        runCatching {
            Process.setThreadPriority(tid, Process.THREAD_PRIORITY_DISPLAY)
        }
        onDispose {
            runCatching {
                Process.setThreadPriority(tid, previousPriority)
            }
        }
    }

    // Frame rate matching lifecycle.
    LaunchedEffect(activity, viewModel) {
        viewModel.attachHostActivity(activity)
        viewModel.startInitialPlaybackIfNeeded()
    }
    DisposableEffect(activity, viewModel) {
        onDispose {
            viewModel.attachHostActivity(null)
        }
    }
    LaunchedEffect(activity, frameRateMatchingMode) {
        if (activity != null &&
            frameRateMatchingMode == FrameRateMatchingMode.OFF
        ) {
            FrameRateUtils.restoreOriginalDisplayMode(activity)
        }
    }
    // Restore original display mode when leaving the player
    val currentFrameRateMatchingMode by rememberUpdatedState(frameRateMatchingMode)
    DisposableEffect(activity) {
        onDispose {
            if (activity != null) {
                if (currentFrameRateMatchingMode == FrameRateMatchingMode.START_STOP) {
                    FrameRateUtils.restoreOriginalDisplayMode(activity)
                } else {
                    FrameRateUtils.cleanupDisplayListener()
                    FrameRateUtils.clearOriginalDisplayMode()
                }
            }
        }
    }
}
