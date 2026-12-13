package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.KinnoTvButton
import com.nuvio.tv.ui.util.tvPointerActivation

/** A failed/empty shelf keeps its row identity and recovery target in the remote focus order. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun HomeCuratedStatusRow(
    title: String, failed: Boolean, cardHeight: Dp, showLabels: Boolean,
    focusRequester: FocusRequester, requestFocus: Boolean, onFocus: () -> Unit,
    onPendingFocusCleared: () -> Unit, onRetry: () -> Unit,
    onNavigatePreviousRow: () -> Boolean, onNavigateNextRow: () -> Unit,
) {
    LaunchedEffect(requestFocus) {
        if (requestFocus) {
            withFrameNanos { }
            if (focusRequester.requestFocus()) onPendingFocusCleared()
        }
    }
    Column(Modifier.fillMaxWidth().heightIn(min = cardHeight + if (showLabels) 90.dp else 50.dp)
        .padding(start = modernHomeGutter, end = 32.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = NuvioTheme.colors.TextPrimary)
        Text(stringResource(if (failed) R.string.home_curated_error else R.string.home_curated_empty),
            style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextSecondary)
        KinnoTvButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp).focusRequester(focusRequester)
            .onFocusChanged { if (it.isFocused) onFocus() }
            .onPreviewKeyEvent {
                if (it.type != KeyEventType.KeyDown) false else when (it.key) {
                    Key.DirectionUp -> onNavigatePreviousRow()
                    Key.DirectionDown -> { onNavigateNextRow(); true }
                    else -> false
                }
            }.tvPointerActivation(onClick = { onFocus(); onRetry() }),
            scale = ButtonDefaults.scale(focusedScale = 1f)) {
            Text(stringResource(R.string.home_networks_retry))
        }
    }
}
