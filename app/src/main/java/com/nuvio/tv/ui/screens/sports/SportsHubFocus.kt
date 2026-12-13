package com.nuvio.tv.ui.screens.sports

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nuvio.tv.ui.navigation.LocalPrimaryPageActive
import kotlinx.coroutines.flow.first

/** Explicit page returns own focus once. Ordinary primary-tab reactivation never arms this. */
@Stable
internal class SportsHubFocusState {
    val targets = mutableStateMapOf<String, FocusRequester>()
    var pending by mutableStateOf<String?>(null)
    var lastFocused: String? = null
    fun focused(key: String) {
        lastFocused = key
        if (pending == key) pending = null
    }
}

@Composable
internal fun Modifier.sportsHubFocus(state: SportsHubFocusState, key: String): Modifier {
    val requester = remember(state, key) { FocusRequester() }
    DisposableEffect(state, key, requester) {
        state.targets[key] = requester
        onDispose { if (state.targets[key] === requester) state.targets.remove(key) }
    }
    return focusRequester(requester).onFocusChanged { if (it.isFocused) state.focused(key) }
}

@Composable
internal fun SportsHubRestoreFocus(state: SportsHubFocusState) {
    val active = LocalPrimaryPageActive.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val key = state.pending
    val target = key?.let { state.targets[it] }
    DisposableEffect(active) {
        if (!active) state.pending = null
        onDispose { }
    }
    LaunchedEffect(active, key, target, lifecycle) {
        if (!active || key == null || target == null) return@LaunchedEffect
        lifecycle.currentStateFlow.first { it == Lifecycle.State.RESUMED }
        repeat(3) {
            withFrameNanos { }
            if (state.pending != key || lifecycle.currentState != Lifecycle.State.RESUMED) return@LaunchedEffect
            if (runCatching { target.requestFocus() }.getOrDefault(false)) {
                // onFocus acknowledges the actual target; already-focused targets need no replay.
                if (state.pending == key) state.pending = null
                return@LaunchedEffect
            }
        }
    }
}
