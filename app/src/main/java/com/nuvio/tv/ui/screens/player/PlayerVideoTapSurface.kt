package com.nuvio.tv.ui.screens.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.nuvio.tv.ui.util.tvPointerActivation

/** A sibling above native video and below controls; it never participates in remote focus. */
@Composable
internal fun PlayerVideoTapSurface(
    enabled: Boolean,
    onTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier.fillMaxSize().testTag("player_video_tap")
        .tvPointerActivation(enabled = enabled, onClick = onTap))
}
