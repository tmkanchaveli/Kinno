package com.nuvio.tv.ui.screens.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.layout.LocalPinnableContainer

/** Owns only this shelf's handle; focus restoration owns and releases its own pins. */
@Composable
internal fun RetainHomeContinueWatchingRow(
    pageActive: Boolean,
    profileIdentity: Int?,
    activeRowKey: State<String?>? = null,
    cwVisible: State<Boolean>? = null,
) {
    // Read at the outer LazyColumn item, before entering its nested LazyRow.
    val container = LocalPinnableContainer.current
    val armed = remember(container, profileIdentity, activeRowKey, cwVisible) { mutableStateOf(false) }
    val retain = remember(pageActive, armed) {
        derivedStateOf(structuralEqualityPolicy()) {
            if (!pageActive || activeRowKey == null) return@derivedStateOf pageActive
            when (activeRowKey.value) {
                MODERN_CONTINUE_WATCHING_ROW_KEY -> true
                // After entry the pin survives the neighbouring rails. Observing scroll
                // geometry again cannot change that decision until focus leaves them.
                null, HOME_NETWORK_ROW_KEY, HOME_GENRE_ROW_KEY -> armed.value || cwVisible?.value == true
                else -> false
            }
        }
    }.value
    SideEffect { armed.value = retain }
    DisposableEffect(container, retain, profileIdentity) {
        val handle = if (retain) container?.pin() else null
        onDispose { handle?.release() }
    }
}
