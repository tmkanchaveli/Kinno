package com.nuvio.tv.ui.screens.player

import android.content.Context
import android.os.Build
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.CaptioningManager
import android.view.accessibility.CaptioningManager.CaptionStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import com.nuvio.tv.core.player.TvCaptionAppearance
import com.nuvio.tv.core.player.appearance
import com.nuvio.tv.data.local.SubtitleStyleSettings

private const val DEFAULT_DOCK_TIMEOUT_MS = 3_000

internal fun Context.playerDockTimeoutMillis(): Long? {
    val manager = getSystemService(AccessibilityManager::class.java) ?: return DEFAULT_DOCK_TIMEOUT_MS.toLong()
    // A screen reader may be exploring an individual button without sending any D-pad events.
    if (manager.isTouchExplorationEnabled) return null
    val timeout = if (Build.VERSION.SDK_INT >= 29) {
        manager.getRecommendedTimeoutMillis(DEFAULT_DOCK_TIMEOUT_MS, AccessibilityManager.FLAG_CONTENT_ICONS or
            AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS)
    } else DEFAULT_DOCK_TIMEOUT_MS
    return timeout.coerceAtLeast(DEFAULT_DOCK_TIMEOUT_MS).toLong()
}

/** Recheck before dismissal in case spoken navigation or a longer timeout was enabled mid-session. */
internal suspend fun awaitPlayerDockTimeout(timeoutMillis: () -> Long?): Boolean {
    var waited = 0L
    while (true) {
        val timeout = timeoutMillis() ?: return false
        if (waited >= timeout) return true
        delay(timeout - waited)
        waited = timeout
    }
}

@Composable
internal fun rememberCaptionEditorStyle(profile: SubtitleStyleSettings): SubtitleStyleSettings =
    rememberTvCaptionAppearance(profile.followSystemAppearance)?.forEditor(profile) ?: profile

@Composable
internal fun rememberTvCaptionAppearance(follow: Boolean): TvCaptionAppearance? {
    val context = LocalContext.current
    val manager = remember(context, follow) { if (follow) context.getSystemService(CaptioningManager::class.java) else null }
    var appearance by remember(manager) { mutableStateOf(manager?.appearance()) }
    DisposableEffect(manager) {
        val listener = object : CaptioningManager.CaptioningChangeListener() {
            override fun onFontScaleChanged(fontScale: Float) { appearance = manager?.appearance() }
            override fun onUserStyleChanged(userStyle: CaptionStyle) { appearance = manager?.appearance() }
        }
        manager?.addCaptioningChangeListener(listener)
        appearance = manager?.appearance()
        onDispose { manager?.removeCaptioningChangeListener(listener) }
    }
    return appearance
}
