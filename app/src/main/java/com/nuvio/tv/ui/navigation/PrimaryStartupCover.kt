package com.nuvio.tv.ui.navigation

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag

/** Layout and D-pad focus stay live. The first revealed frame draws Home behind the fading cover. */
internal fun Modifier.skipCoveredHomeDraw(opaqueCover: Boolean): Modifier =
    if (opaqueCover) drawWithContent {} else this

/** An OK press begun under the cover must not open a title on release. */
@Composable
internal fun Modifier.guardStartupActivation(covered: Boolean): Modifier {
    val held = remember { mutableSetOf<Key>() }
    val readyAt = remember(covered) { if (covered) 0L else SystemClock.uptimeMillis() }
    return onPreviewKeyEvent { event ->
        val activates = event.key == Key.DirectionCenter || event.key == Key.Enter ||
            event.key == Key.NumPadEnter || event.key == Key.Spacebar
        // Android can move focus away without delivering an old key's release.
        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) held.remove(event.key)
        when {
            event.key in held -> {
                if (event.type == KeyEventType.KeyUp) held.remove(event.key)
                true
            }
            // A launch key can start before the Home subtree has received focus.
            activates && (covered || event.nativeKeyEvent.downTime in 1L until readyAt) -> {
                if (event.type == KeyEventType.KeyDown) held.add(event.key)
                true
            }
            else -> false
        }
    }
}

@Composable
internal fun PrimaryStartupCover(
    visible: Boolean,
    fadeOnExit: Boolean = false,
    onHidden: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val visibility = remember { MutableTransitionState(visible) }.apply { targetState = visible }
    val hidden = !visible && visibility.isIdle && !visibility.currentState
    LaunchedEffect(hidden) { if (hidden) onHidden() }
    AnimatedVisibility(
        visibleState = visibility,
        enter = EnterTransition.None,
        exit = if (fadeOnExit) fadeOut(tween(160)) else ExitTransition.None,
    ) {
        val shield = if (visible) Modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) awaitPointerEvent().changes.forEach { it.consume() }
            }
        } else Modifier
        Box(Modifier.fillMaxSize().then(shield).testTag("primary_startup_cover")) { content() }
    }
}
