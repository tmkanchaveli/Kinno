package com.nuvio.tv.ui.screens.livetv

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec

/** Keep visible Live TV rows stationary; preserve the caller's animation preference. */
@OptIn(ExperimentalFoundationApi::class)
internal fun liveTvStationaryBringIntoViewSpec(inherited: BringIntoViewSpec): BringIntoViewSpec =
    object : BringIntoViewSpec {
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override val scrollAnimationSpec = inherited.scrollAnimationSpec

        override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
            liveTvRowScrollDistance(offset, size, containerSize)
    }

/**
 * Positive distance moves a row toward the viewport start. Move only far enough to
 * reveal a clipped edge, rather than recentering on every focus change. A large-text
 * row spanning the whole viewport stays put: neither edge can be revealed together.
 */
internal fun liveTvRowScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
    if (!offset.isFinite() || !size.isFinite() || !containerSize.isFinite() || size <= 0f || containerSize <= 0f) return 0f
    val end = offset + size
    if (!end.isFinite()) return 0f
    if (offset >= 0f && end <= containerSize) return 0f
    if (size > containerSize) {
        if (offset <= 0f && end >= containerSize) return 0f
        return if (offset > 0f) offset else end - containerSize
    }
    return if (offset < 0f) offset else end - containerSize
}
