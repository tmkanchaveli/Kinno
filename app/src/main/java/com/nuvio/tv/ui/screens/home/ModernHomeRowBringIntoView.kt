package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import kotlin.math.abs

/** TV rows settle each focused card at the content anchor, retaining the caller's motion preference. */
@OptIn(ExperimentalFoundationApi::class)
internal fun modernHomeRowBringIntoViewSpec(
    inherited: BringIntoViewSpec,
    startPaddingPx: Float,
    isRtl: Boolean,
): BringIntoViewSpec = object : BringIntoViewSpec {
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override val scrollAnimationSpec = inherited.scrollAnimationSpec

    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
        modernHomeRowScrollDistance(offset, size, containerSize, startPaddingPx, isRtl)
}

internal fun modernHomeRowScrollDistance(
    offset: Float,
    size: Float,
    containerSize: Float,
    startPaddingPx: Float,
    isRtl: Boolean,
): Float {
    if (!offset.isFinite() || !size.isFinite() || !containerSize.isFinite() ||
        !startPaddingPx.isFinite() || size == 0f || containerSize <= 0f
    ) return 0f
    val childSize = abs(size)
    val end = offset + childSize
    if (!end.isFinite()) return 0f
    // Match the upstream TV focus anchor. This is real row movement, not a
    // ticker: each new card comes to the same reading position.
    val fits = childSize <= containerSize
    val anchor = containerSize - startPaddingPx
    return if (isRtl) {
        end - if (fits && anchor < childSize) childSize else anchor
    } else {
        offset - if (fits && anchor < childSize) containerSize - childSize else startPaddingPx
    }
}
