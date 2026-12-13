package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.ui.util.asStable

internal enum class HomeCategory {
    ALL, MOVIES, SERIES;

    fun includes(type: String): Boolean = when (this) {
        ALL -> true
        MOVIES -> type.equals("movie", ignoreCase = true)
        SERIES -> type.equals("series", ignoreCase = true) || type.equals("tv", ignoreCase = true)
    }
}

private fun ContinueWatchingItem.categoryContentType(): String = when (this) {
    is ContinueWatchingItem.InProgress -> progress.contentType
    is ContinueWatchingItem.NextUp -> info.contentType
}

/** Filter existing catalog data locally; mixed collections remain available in All. */
internal fun HomeUiState.forCategory(category: HomeCategory): HomeUiState {
    if (category == HomeCategory.ALL) return this
    return copy(
        catalogRows = catalogRows.filter { category.includes(it.apiType) },
        continueWatchingItems = continueWatchingItems.filter { category.includes(it.categoryContentType()) },
        upcomingItems = upcomingItems.filter { category.includes(it.categoryContentType()) },
        heroItems = heroItems.filter { category.includes(it.apiType) },
        homeRows = homeRows.filter {
            when (it) {
                is HomeRow.Catalog -> category.includes(it.row.apiType)
                is HomeRow.PlaceholderCatalog -> category.includes(it.apiType)
                is HomeRow.CollectionRow -> false
            }
        },
        gridItems = gridItems.mapNotNull {
            when (it) {
                is GridItem.Hero -> it.copy(items = it.items.filter { item -> category.includes(item.apiType) })
                    .takeIf { hero -> hero.items.isNotEmpty() }
                is GridItem.Content -> it.takeIf { category.includes(it.item.apiType) }
                is GridItem.SectionDivider -> it.takeIf { category.includes(it.type) }
                is GridItem.SeeAll -> it.takeIf { category.includes(it.type) }
                is GridItem.CollectionFolder, is GridItem.CollectionHeader -> null
            }
        }
    )
}

internal fun ModernHomePresentationState.forCategory(category: HomeCategory): ModernHomePresentationState {
    if (category == HomeCategory.ALL) return this
    val filteredRows = rows.list.mapNotNull { row ->
        val items = row.items.list.filter {
            when (val payload = it.payload) {
                is ModernPayload.Catalog -> category.includes(payload.itemType)
                is ModernPayload.ContinueWatching -> category.includes(payload.item.categoryContentType())
                is ModernPayload.CollectionFolder -> false
            }
        }
        // Keep scoped loading placeholders, but do not leave empty headings after mixed rows split.
        if (items.isNotEmpty() || (row.isLoading && row.apiType?.let(category::includes) == true)) {
            row.copy(items = items.asStable())
        } else null
    }
    return ModernHomePresentationState(filteredRows.asStable(), buildCarouselRowLookups(filteredRows))
}
