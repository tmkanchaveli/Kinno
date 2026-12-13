package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged

/** Keeps the heading in view when the first focused control fits below it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SettingsScrollColumn(
    state: ScrollState,
    modifier: Modifier = Modifier,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    content: @Composable ColumnScope.(firstRowModifier: Modifier) -> Unit
) {
    var firstRowFocused by remember { mutableStateOf(false) }
    val firstRowModifier = Modifier.onFocusChanged { firstRowFocused = it.hasFocus }
    val platformSpec = LocalBringIntoViewSpec.current
    val settingsSpec = remember(state, platformSpec) {
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        object : BringIntoViewSpec {
            override val scrollAnimationSpec = platformSpec.scrollAnimationSpec

            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
                if (firstRowFocused && offset + state.value + size <= containerSize) {
                    -state.value.toFloat()
                } else {
                    platformSpec.calculateScrollDistance(offset, size, containerSize)
                }
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides settingsSpec) {
        Column(modifier.verticalScroll(state), verticalArrangement, horizontalAlignment) {
            // Only this column overrides the TV pivot. Nested controls keep platform scrolling.
            CompositionLocalProvider(LocalBringIntoViewSpec provides platformSpec) {
                content(firstRowModifier)
            }
        }
    }
}
