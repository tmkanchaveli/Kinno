package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.ui.util.StableList
import com.nuvio.tv.ui.util.asStable
import org.junit.Assert.*
import org.junit.Test

class HomeCategoryTest {
    @Test fun `category changes consistently scope hero catalog and grid without modifying source`() {
        val movie = preview("movie", ContentType.MOVIE)
        val series = preview("series", ContentType.SERIES)
        val movieRow = catalog(movie)
        val seriesRow = catalog(series)
        val source = HomeUiState(catalogRows = listOf(movieRow, seriesRow), heroItems = listOf(movie, series),
            homeRows = listOf(HomeRow.Catalog(movieRow), HomeRow.Catalog(seriesRow)),
            gridItems = listOf(GridItem.Hero(listOf(movie, series)),
                GridItem.Content(movie, "", "movie", "Movies"), GridItem.Content(series, "", "series", "TV Shows")))
        val scoped = source.forCategory(HomeCategory.MOVIES)
        assertEquals(listOf(movieRow), scoped.catalogRows)
        assertEquals(listOf(movie), scoped.heroItems)
        assertEquals(listOf(HomeRow.Catalog(movieRow)), scoped.homeRows)
        assertEquals(2, scoped.gridItems.size)
        assertEquals(listOf(movie), (scoped.gridItems.first() as GridItem.Hero).items)
        assertEquals(2, source.catalogRows.size)
        assertSame(source, source.forCategory(HomeCategory.ALL))
    }

    @Test fun `presentation removes excluded focus targets but preserves source row identities`() {
        val movie = item("movie", "movie")
        val series = item("series", "series")
        val rows = listOf(
            HeroCarouselRow("mixed", "Mixed", 3, listOf(movie, series).asStable()),
            HeroCarouselRow("other", "Other", 8, listOf(item("other", "movie")).asStable())
        )
        val source = ModernHomePresentationState(rows.asStable(), buildCarouselRowLookups(rows))
        val scoped = source.forCategory(HomeCategory.SERIES)
        assertEquals(listOf("mixed"), scoped.rows.list.map { it.key })
        assertEquals(listOf("series"), scoped.rows.list.single().items.list.map { it.key })
        assertEquals("mixed", scoped.lookups.rowKeyByGlobalRowIndex.map[3])
        assertEquals(setOf("series"), scoped.lookups.activeItemKeysByRow.map["mixed"])
        assertFalse(scoped.lookups.rowIndexByKey.map.containsKey("other"))
        assertSame(source, source.forCategory(HomeCategory.ALL))
    }

    @Test fun `only loading placeholders for the selected category survive`() {
        val rows = listOf(
            HeroCarouselRow("movies", "Movies", 0, StableList(), apiType = "movie", isLoading = true),
            HeroCarouselRow("shows", "TV Shows", 1, StableList(), apiType = "series", isLoading = true),
            HeroCarouselRow("empty", "Empty", 2, StableList(), apiType = "series")
        )
        val scoped = ModernHomePresentationState(rows.asStable()).forCategory(HomeCategory.SERIES)
        assertEquals(listOf("shows"), scoped.rows.list.map { it.key })
    }

    private fun preview(id: String, type: ContentType) = MetaPreview(id, type, name = id,
        poster = null, posterShape = PosterShape.POSTER, background = null, logo = null,
        description = null, releaseInfo = null, imdbRating = null, genres = emptyList())

    private fun catalog(item: MetaPreview) = CatalogRow("addon", "Addon", "", item.id, item.id,
        item.type, items = listOf(item))

    private fun item(id: String, type: String) = ModernCarouselItem(id, id, null, null,
        HeroPreview(id, null, null, null, yearText = null, imdbText = null, genres = StableList(),
            poster = null, backdrop = null, imageUrl = null),
        ModernPayload.Catalog(id, id, type, "", id, null, type))
}
