package com.nuvio.tv.ui.screens.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import com.nuvio.tv.ui.navigation.LocalPrimaryPageActive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelChildren

/** Retained Home keeps its composition, but never keeps navigation or preview jobs running hidden. */
@Composable
internal fun HomePageLaunchedEffect(vararg keys: Any?, block: suspend CoroutineScope.() -> Unit) {
    val active = LocalPrimaryPageActive.current
    LaunchedEffect(active, *keys) {
        if (active) block()
    }
}

/** Pointer/focus jobs can outlive a frame; cancel them as soon as this retained page leaves. */
@Composable
internal fun rememberHomePageCoroutineScope(): CoroutineScope {
    val active = LocalPrimaryPageActive.current
    val scope = rememberCoroutineScope()
    DisposableEffect(active, scope) {
        if (!active) scope.coroutineContext.cancelChildren()
        onDispose { if (active) scope.coroutineContext.cancelChildren() }
    }
    return scope
}

/** Navigation now hides Modern Home instead of disposing it; keep the existing exit snapshot. */
@Composable
internal fun HomePageOnExitEffect(onExit: () -> Unit) {
    val active = LocalPrimaryPageActive.current
    val latestExit = rememberUpdatedState(onExit)
    DisposableEffect(active) {
        onDispose { if (active) latestExit.value() }
    }
}
