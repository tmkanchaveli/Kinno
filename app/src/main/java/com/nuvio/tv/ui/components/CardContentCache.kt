package com.nuvio.tv.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer

/** Reuse the clipped card raster; focus chrome remains in LightweightCard outside this layer.
 * Child image/fade invalidations still repaint it. Resizing and video use the normal path.
 */
internal fun Modifier.cacheCardContent(enabled: () -> Boolean): Modifier =
    graphicsLayer {
        // Place before all original card clips/background, after focus chrome.
        clip = false
        compositingStrategy = if (enabled()) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }
