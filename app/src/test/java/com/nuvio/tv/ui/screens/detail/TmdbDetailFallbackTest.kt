package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.core.tmdb.TmdbEnrichment
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaTrailer
import org.junit.Assert.*
import org.junit.Test

class TmdbDetailFallbackTest {
    @Test fun `standalone TMDB detail retains metadata without relabelling its score as IMDb`() {
        val enrichment = fixture()
        val meta = enrichment.toDetailFallbackMeta("tmdb:123", ContentType.SERIES, "series", "Fallback", true)
        assertNull(meta.imdbRating)
        assertEquals(8.8, enrichment.rating!!, 0.0)
        assertEquals("Synthetic series", meta.name)
        assertEquals("/synthetic-poster.jpg", meta.poster)
        assertEquals("/synthetic-backdrop.jpg", meta.background)
        assertEquals("Synthetic description", meta.description)
        assertEquals("tmdb:123", meta.id)
        assertEquals("series", meta.apiType)
        assertEquals(enrichment.trailers, meta.trailers)
    }

    @Test fun `fallback still respects disabled trailers and title fallback`() {
        val enrichment = fixture().copy(localizedTitle = null, originalTitle = "Original title")
        val meta = enrichment.toDetailFallbackMeta("tmdb:123", ContentType.SERIES, "series", "Fallback", false)
        assertTrue(meta.trailers.isEmpty())
        assertEquals("Original title", meta.name)
        val unnamed = enrichment.copy(originalTitle = null)
            .toDetailFallbackMeta("tmdb:123", ContentType.SERIES, "series", "Fallback", false)
        assertEquals("Fallback", unnamed.name)
        assertNull(unnamed.imdbRating)
    }

    private fun fixture() = TmdbEnrichment(
        localizedTitle = "Synthetic series", description = "Synthetic description", genres = listOf("Drama"),
        backdrop = "/synthetic-backdrop.jpg", logo = null, poster = "/synthetic-poster.jpg",
        directorMembers = emptyList(), writerMembers = emptyList(), castMembers = emptyList(),
        releaseInfo = "2026", rating = 8.8, runtimeMinutes = 45, director = emptyList(), writer = emptyList(),
        productionCompanies = emptyList(), networks = emptyList(), ageRating = null, status = null,
        countries = listOf("US"), language = "en", collectionId = null, collectionName = null,
        trailers = listOf(MetaTrailer(source = "YouTube", ytId = "synthetic01")),
    )
}
