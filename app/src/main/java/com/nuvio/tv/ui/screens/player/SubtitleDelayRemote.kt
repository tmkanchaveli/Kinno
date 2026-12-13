package com.nuvio.tv.ui.screens.player

import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal enum class SubtitleDelayFocusTarget { SLIDER, RESET, SYNC_LINE }

/** Remote focus stays inside the delay overlay until Back. Opening Sync consumes one confirm release. */
internal class SubtitleDelayRemote {
    var focus by mutableStateOf(SubtitleDelayFocusTarget.SLIDER)
    private var openingTimingDialog = false

    fun clearTimingConfirm() {
        openingTimingDialog = false
    }

    fun consumeTimingConfirmRelease(action: Int, code: Int): Boolean {
        if (!openingTimingDialog || action != KeyEvent.ACTION_UP || !isConfirm(code)) return false
        openingTimingDialog = false
        return true
    }

    fun handle(action: Int, code: Int, rtl: Boolean, onEvent: (PlayerEvent) -> Unit): Boolean {
        if (code == KeyEvent.KEYCODE_BACK) return false
        if (action != KeyEvent.ACTION_DOWN) return true
        when (focus) {
            SubtitleDelayFocusTarget.SLIDER -> when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> onEvent(PlayerEvent.OnAdjustSubtitleDelay(-SUBTITLE_DELAY_STEP_MS))
                KeyEvent.KEYCODE_DPAD_RIGHT -> onEvent(PlayerEvent.OnAdjustSubtitleDelay(SUBTITLE_DELAY_STEP_MS))
                KeyEvent.KEYCODE_DPAD_DOWN -> focus = SubtitleDelayFocusTarget.SYNC_LINE
            }
            SubtitleDelayFocusTarget.RESET, SubtitleDelayFocusTarget.SYNC_LINE -> when {
                isConfirm(code) -> {
                    val sync = focus == SubtitleDelayFocusTarget.SYNC_LINE
                    focus = SubtitleDelayFocusTarget.SLIDER
                    openingTimingDialog = sync
                    onEvent(if (sync) PlayerEvent.OnShowSubtitleTimingDialog else PlayerEvent.OnResetSubtitleDelay())
                }
                code == KeyEvent.KEYCODE_DPAD_UP -> focus = SubtitleDelayFocusTarget.SLIDER
                code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    val towardEnd = (code == KeyEvent.KEYCODE_DPAD_RIGHT) != rtl
                    focus = if (towardEnd) SubtitleDelayFocusTarget.SYNC_LINE else SubtitleDelayFocusTarget.RESET
                }
            }
        }
        return true
    }

    private fun isConfirm(code: Int): Boolean = code == KeyEvent.KEYCODE_DPAD_CENTER ||
        code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER
}
