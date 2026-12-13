package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import com.nuvio.tv.ui.util.StableList
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged

/** Observe the actual row model as well as the viewport; retained Home can resume without scrolling. */
@Composable
internal fun ObserveHomeFeaturedVisibility(
    rows: StableList<HeroCarouselRow>,
    listState: LazyListState,
    binding: HomeFeaturedRailBinding?,
    pageActive: Boolean,
) {
    val latestRows by rememberUpdatedState(rows)
    val latestBinding by rememberUpdatedState(binding)
    DisposableEffect(binding?.state?.profileId, binding?.state?.collection?.id, pageActive) {
        val owner = binding
        if (!pageActive) owner?.setVisible?.invoke(false)
        onDispose { owner?.setVisible?.invoke(false) }
    }
    LaunchedEffect(listState, binding?.state?.profileId, binding?.state?.collection?.id, pageActive) {
        if (!pageActive) return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo
            val first = info.visibleItemsInfo.firstOrNull()?.index ?: -1
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            val key = latestBinding?.state?.rowKey
            val currentRows = latestRows.list
            key != null && last >= 0 && (first.coerceAtLeast(0) - 1..last + 1).any {
                currentRows.getOrNull(it)?.key == key
            }
        }.distinctUntilChanged().collect { visible -> latestBinding?.setVisible?.invoke(visible) }
    }
}
