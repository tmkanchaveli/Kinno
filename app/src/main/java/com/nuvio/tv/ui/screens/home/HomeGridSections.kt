package com.nuvio.tv.ui.screens.home

internal fun GridItem.isGridCard(): Boolean =
    this is GridItem.Content || this is GridItem.SeeAll || this is GridItem.CollectionFolder

internal fun GridItem.SeeAll.gridKey() = "see_all_${addonBaseUrl.hashCode()}_${catalogId}_${addonId}_$type"

/** Fit catalog previews to the viewport. A collection has no overflow destination, so keep every folder. */
internal fun visibleGridSections(
    items: List<Pair<GridItem, String>>,
    columns: Int,
    rows: Int,
): List<Pair<GridItem, String>> {
    if (columns <= 1) return items
    val capacity = columns * rows
    return buildList {
        var index = 0
        while (index < items.size) {
            val (header, _) = items[index]
            add(items[index++])
            if (header !is GridItem.SectionDivider) continue

            val start = index
            while (index < items.size && items[index].first is GridItem.Content) index++
            val contents = items.subList(start, index)
            val existingMore = items.getOrNull(index)?.takeIf { it.first is GridItem.SeeAll }
            if (existingMore != null) index++
            if (existingMore == null && contents.size <= capacity) {
                addAll(contents)
                continue
            }

            val count = minOf(contents.size, capacity - 1)
            // Keep the last See All tile with a poster rather than on a line by itself.
            val displayed = if (count >= columns && count % columns == 0) count - 1 else count
            addAll(contents.subList(0, displayed))
            add(existingMore ?: GridItem.SeeAll(header.catalogId, header.addonId, header.addonBaseUrl, header.type)
                .let { it to it.gridKey() })
        }
    }
}

internal class GridSectionNames(private val starts: List<Int>, private val names: List<String>) {
    fun at(visibleIndex: Int): String? {
        val position = starts.binarySearch(visibleIndex)
        return names.getOrNull(if (position >= 0) position else -position - 2)
    }
}

internal fun gridSectionNames(items: List<Pair<GridItem, String>>, leadingItemCount: Int): GridSectionNames {
    val starts = mutableListOf<Int>()
    val names = mutableListOf<String>()
    items.forEachIndexed { index, (item, _) ->
        val name = when (item) {
            is GridItem.SectionDivider -> item.catalogName
            is GridItem.CollectionHeader -> item.title
            else -> return@forEachIndexed
        }
        starts += leadingItemCount + index
        names += name
    }
    return GridSectionNames(starts, names)
}
