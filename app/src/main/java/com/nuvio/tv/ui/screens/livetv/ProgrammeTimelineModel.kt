package com.nuvio.tv.ui.screens.livetv

internal const val GUIDE_TICK = 30 * 60_000L
private const val KICKOFF_FOOTPRINT = 25 * 60_000L

internal data class GuideEntry(
    val id: String, val title: String, val startMillis: Long, val endMillis: Long? = null,
    val description: String? = null, val imageUrl: String? = null,
)

internal data class GuideRow(
    val id: String, val title: String, val logoUrl: String? = null, val entries: List<GuideEntry>,
)

internal data class GuideCell(val start: Long, val end: Long, val program: GuideEntry?)

@kotlinx.serialization.Serializable
internal data class GuidePosition(
    val rowId: String, val time: Long, val windowStart: Long,
    val firstVisibleRow: Int, val scrollOffset: Int,
)

internal fun GuideEntry.visualEnd(): Long = endMillis
    ?: startMillis.coerceAtMost(Long.MAX_VALUE - KICKOFF_FOOTPRINT) + KICKOFF_FOOTPRINT

/** Resolve overlaps in start order. A kickoff marker has a footprint, never an inferred match duration. */
internal fun guideCells(programs: List<GuideEntry>, start: Long, end: Long): List<GuideCell> {
    if (end <= start) return emptyList()
    val visible = programs.filter { it.startMillis < end && it.visualEnd() > maxOf(start, it.startMillis) }
        .sortedBy { it.startMillis }
    return buildList {
        var cursor = start
        visible.forEachIndexed { index, program ->
            val left = maxOf(cursor, program.startMillis)
            val nextStart = if (program.endMillis == null) visible.getOrNull(index + 1)?.startMillis else null
            val right = minOf(end, program.visualEnd(), nextStart ?: end)
            if (right > left) {
                if (cursor < left) add(GuideCell(cursor, left, null))
                add(GuideCell(left, right, program))
                cursor = right
            }
        }
        if (cursor < end) add(GuideCell(cursor, end, null))
    }
}

internal fun guideCellAt(cells: List<GuideCell>, time: Long): Int {
    if (cells.isEmpty()) return -1
    val found = cells.binarySearchBy(time) { it.start }
    return if (found >= 0) found else (-found - 2).coerceIn(0, cells.lastIndex)
}

/** Share the projection between key handling, the preview, and visible rows. */
internal class GuideWindowCells(private val rows: List<GuideRow>, private val span: Long) {
    private var windowStart: Long? = null
    private val visibleRows = object : LinkedHashMap<Int, List<GuideCell>>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, List<GuideCell>>?): Boolean = size > 24
    }

    fun forRow(index: Int, start: Long): List<GuideCell> {
        if (windowStart != start) {
            windowStart = start
            visibleRows.clear()
        }
        val row = rows.getOrNull(index) ?: return emptyList()
        return visibleRows.getOrPut(index) { guideCells(row.entries, start, start + span) }
    }
}
