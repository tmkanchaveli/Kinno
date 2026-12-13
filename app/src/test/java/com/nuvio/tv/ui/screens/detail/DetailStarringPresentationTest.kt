package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.domain.model.MetaCastMember
import org.junit.Assert.*
import org.junit.Test

class DetailStarringPresentationTest {
    @Test fun actorsComeFirstWithoutLosingPhotosRolesOrCrewCredits() {
        val writer = MetaCastMember("Writer", "Writer", "writer-photo", 1)
        val actor = MetaCastMember("Actor", "Helen", "actor-photo", 2)
        val director = MetaCastMember("Director", " director ", "director-photo", 3)
        val other = MetaCastMember("Other actor", null, null, 4)
        val result = castWithActorsFirst(listOf(writer, actor, director, other))
        assertEquals(listOf(actor, other, writer, director), result)
        listOf(actor, other, writer, director).forEachIndexed { i, item -> assertSame(item, result[i]) }
        assertEquals("actor-photo", result.first().photo); assertEquals("Helen", result.first().character)
    }
    @Test fun namesOnlyCastAndDifferentRolesForSamePersonStayAvailable() {
        val actor = MetaCastMember("Actor", "Role", tmdbId = 7)
        val crew = MetaCastMember("Actor", "Creator", tmdbId = 7)
        assertEquals(listOf(actor, crew), castWithActorsFirst(listOf(crew, actor)))
        assertEquals(listOf(MetaCastMember("Name only")), castWithActorsFirst(listOf(MetaCastMember("Name only"))))
        assertTrue(castWithActorsFirst(emptyList()).isEmpty())
    }
    @Test fun existingInitialPanelPriorityAndLegacySavedValuesArePreserved() {
        assertEquals(DetailSection.EPISODES, defaultDetailSection(listOf(DetailSection.EPISODES, DetailSection.STARRING, DetailSection.RATINGS)))
        assertEquals(DetailSection.TRAILER, defaultDetailSection(listOf(DetailSection.STARRING, DetailSection.RATINGS, DetailSection.TRAILER)))
        assertEquals(DetailSection.STARRING, defaultDetailSection(listOf(DetailSection.STARRING, DetailSection.RATINGS)))
        assertEquals(DetailSection.DETAILS, defaultDetailSection(listOf(DetailSection.RATINGS)))
        assertEquals(DetailSection.TRAILER, defaultDetailSection(listOf(DetailSection.STARRING, DetailSection.TRAILER)))
        assertEquals(DetailSection.STARRING, defaultDetailSection(listOf(DetailSection.STARRING)))
        assertEquals(DetailSection.DETAILS, defaultDetailSection(emptyList()))
        assertEquals(DetailSection.DETAILS, defaultDetailSection(listOf(DetailSection.DETAILS)))
    }
    @Test fun oldEnumOrdinalsAndNamesStillRestore() {
        assertEquals(listOf(0, 1, 2, 3), listOf(DetailSection.EPISODES, DetailSection.RATINGS, DetailSection.TRAILER, DetailSection.DETAILS).map { it.ordinal })
        assertEquals(DetailSection.DETAILS, DetailSection.valueOf("DETAILS"))
        assertEquals(4, DetailSection.STARRING.ordinal)
    }
}
