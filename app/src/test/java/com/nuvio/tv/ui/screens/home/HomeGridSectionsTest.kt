package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.CollectionFolder
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeGridSectionsTest {
    private fun catalog(name: String, count: Int, more: Boolean = false) = buildList<Pair<GridItem, String>> {
        val header = GridItem.SectionDivider(name, name, "https://provider.test", "addon", "movie")
        add(header to name)
        for (index in 1..count) {
            val id = "$name-$index"
            val meta = MetaPreview(id, ContentType.MOVIE, name = id, poster = null, posterShape = PosterShape.POSTER,
                background = null, logo = null, description = null, releaseInfo = null, imdbRating = null, genres = emptyList())
            add(GridItem.Content(meta, header.addonBaseUrl, name, name, header.addonId) to id)
        }
        if (more) {
            val tile = GridItem.SeeAll(name, header.addonId, header.addonBaseUrl, header.type)
            add(tile to tile.gridKey())
        }
    }

    @Test fun actualViewportCreatesOneUsableOverflowAndLeavesFittingCatalogsAlone() {
        val small = visibleGridSections(catalog("A", 20), 6, 3)
        assertEquals(17, small.count { it.first is GridItem.Content })
        val (item, key) = small.single { it.first is GridItem.SeeAll }
        val expected = GridItem.SeeAll("A", "addon", "https://provider.test", "movie")
        assertEquals(expected, item)
        assertEquals(expected.gridKey(), key)
        assertEquals(small, visibleGridSections(catalog("A", 20, more = true), 6, 3))
        assertFalse(visibleGridSections(catalog("A", 20), 8, 3).any { it.first is GridItem.SeeAll })
    }

    @Test fun allFoldersCanBeFocusedAndStickyHeadersFollowTheActualEmittedPositions() {
        val folders = listOf(GridItem.CollectionHeader("collection", "My folders") to "folders") +
            (1..20).map { i -> GridItem.CollectionFolder("collection", "My folders", false, CollectionFolder("$i", "Folder $i")) to "f$i" }
        val items = visibleGridSections(catalog("A", 20) + catalog("B", 3) + folders, 6, 3)
        val header = gridSectionNames(items, leadingItemCount = 3) // Hero, Continue Watching and Upcoming
        assertNull(header.at(2))
        assertEquals("A", header.at(3))
        assertEquals("A", header.at(21))
        assertEquals("B", header.at(22))
        assertEquals("My folders", header.at(26))
        assertEquals("My folders", header.at(items.lastIndex + 3))
        assertEquals(folders, items.takeLast(folders.size))
        assertTrue(folders.drop(1).all { it.first.isGridCard() })
    }
}
