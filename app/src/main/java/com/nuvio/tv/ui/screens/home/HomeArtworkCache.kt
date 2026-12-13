package com.nuvio.tv.ui.screens.home

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer

/** Apply after the artwork inset so the raster includes the decorative chrome extension. */
internal fun Modifier.cacheHomeArtwork(active: Boolean, hasTrailer: () -> Boolean): Modifier =
    graphicsLayer {
        compositingStrategy = if (active && !hasTrailer()) {
            CompositingStrategy.Offscreen
        } else {
            CompositingStrategy.Auto
        }
        clip = false
    }
