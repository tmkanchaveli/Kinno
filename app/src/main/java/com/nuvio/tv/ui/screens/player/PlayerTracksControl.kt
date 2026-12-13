@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.player

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ClosedCaption
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.KinnoTvButton

@Composable
internal fun PlayerTracksControl(
    panelOpeners: PlayerPanelOpeners,
    upFocusRequester: FocusRequester?,
    onHideControls: () -> Unit,
    onFocused: () -> Unit,
    onOpenSubtitles: () -> Unit,
) {
    ControlButton(
        icon = Icons.Outlined.ClosedCaption,
        contentDescription = stringResource(R.string.player_audio_and_subtitles,
            stringResource(R.string.subtitle_dialog_title), stringResource(R.string.audio_dialog_title)),
        focusRequester = panelOpeners.tracks,
        upFocusRequester = upFocusRequester,
        onDownKey = onHideControls,
        onFocused = onFocused,
        onClick = {
            panelOpeners.opener = panelOpeners.tracks
            // Match the remote's CC key even while tracks are still loading.
            onOpenSubtitles()
        },
    )
}

@Composable
internal fun TrackSectionButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    KinnoTvButton(onClick = onClick, modifier = modifier, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
        Text(text = label, style = MaterialTheme.typography.labelLarge)
    }
}
