package com.nuvio.tv.ui.screens.library

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.ui.focus.FocusRequester
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames

// The title, view switcher and Saved filters occupy full-span grid items before the posters.
internal fun savedPosterGridIndex(posterIndex: Int, hasListActions: Boolean): Int =
    posterIndex + if (hasListActions) 4 else 3

internal suspend fun LazyGridState.requestSavedPosterFocus(
    key: String,
    posterIndex: Int,
    hasListActions: Boolean,
    requester: FocusRequester
): Boolean {
    if (layoutInfo.visibleItemsInfo.none { it.key == key }) {
        scrollToItem(savedPosterGridIndex(posterIndex, hasListActions))
    }
    return requester.requestFocusAfterFrames(frames = 1)
}
