package com.nuvio.tv.ui.screens.home

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.transformLatest

// Give the next repeat time to supersede the first poster before starting its image request.
internal const val HOME_HERO_TAP_DWELL_MS = 130L
private const val HOME_HERO_REPEAT_DWELL_MS = 400L

/** A first key-down alone cannot distinguish a tap from the beginning of a held direction. */
internal class HomeHeroTap {
    private var downTime = -1L
    private var direction = 0
    private var row: String? = null
    private var index = -1
    var awaitingFocus = false
        private set

    fun cancel() {
        downTime = -1L
        awaitingFocus = false
    }

    fun down(time: Long, code: Int, repeat: Int, rowKey: String?, item: Int, lastMove: Long, settled: Boolean) {
        val isolated = settled && time - lastMove >= HOME_HERO_REPEAT_DWELL_MS
        awaitingFocus = false
        downTime = if (isolated && repeat == 0 && rowKey != null) time else -1L
        direction = code
        row = rowKey
        index = item
    }

    fun release(time: Long, end: Long, code: Int) {
        awaitingFocus = downTime >= 0 && time == downTime && end - time in 0 until HOME_HERO_TAP_DWELL_MS &&
            code == direction
    }

    // A card can report focus one Compose frame after Android delivers the key-up.
    fun takeFor(rowKey: String?, item: Int, now: Long): Boolean {
        if (!awaitingFocus) return false
        val sameShelf = row == rowKey && now - downTime in 0 until HOME_HERO_TAP_DWELL_MS
        if (sameShelf && item == index) return false
        val adjacent = sameShelf && kotlin.math.abs(index - item) == 1
        cancel()
        return adjacent
    }
}

internal fun homeHeroFocusDwell(previous: Long, now: Long): Long =
    if (previous > 0 && now - previous in 0 until HOME_HERO_TAP_DWELL_MS) HOME_HERO_REPEAT_DWELL_MS
    else HOME_HERO_TAP_DWELL_MS

internal data class HomeHeroCommitRequest(
    val itemKey: String?,
    val scrolling: Boolean,
    val navigationAtMillis: Long,
    val settleMillis: Long,
) {
    companion object {
        val Idle = HomeHeroCommitRequest(null, false, 0L, 0L)

        inline fun forSelection(
            selectedKey: String?,
            settledKey: String?,
            pending: (String) -> HomeHeroCommitRequest,
        ): HomeHeroCommitRequest =
            if (selectedKey == null || selectedKey == settledKey) Idle else pending(selectedKey)
    }
}

/** Keep focus immediate; publish a paired preview only after the selected poster settles. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal fun Flow<HomeHeroCommitRequest>.settledHomeHeroKeys(
    nowMillis: () -> Long = android.os.SystemClock::uptimeMillis,
): Flow<String> = transformLatest { request ->
    val key = request.itemKey ?: return@transformLatest
    if (request.scrolling) return@transformLatest
    val elapsed = (nowMillis() - request.navigationAtMillis).coerceAtLeast(0L)
    delay((request.settleMillis - elapsed).coerceAtLeast(0L))
    emit(key)
}
