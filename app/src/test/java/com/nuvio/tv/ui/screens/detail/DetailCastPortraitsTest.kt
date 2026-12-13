package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.domain.model.MetaCastMember
import org.junit.Assert.*
import org.junit.Test

class DetailCastPortraitsTest {
    @Test fun missingStructuredCastIsPopulatedWithRealPortraitUrls() {
        val remote = listOf(MetaCastMember("Actor", "Helen", "https://image.tmdb.org/t/p/w500/a.jpg", 7))
        assertTrue(needsCastPortraits(emptyList()))
        assertEquals(remote, mergeCastPortraits(emptyList(), remote))
        assertFalse(needsCastPortraits(remote))
    }
    @Test fun existingPhotoNameRoleAndCrewArePreservedWhileMissingPortraitsAreFilled() {
        val first = MetaCastMember("Preferred name", "Original role", "https://addon.example/actor.jpg", 7)
        val second = MetaCastMember("Second", photo = " ", tmdbId = 8)
        val crew = MetaCastMember("Writer", "Writer", "https://addon.example/writer.jpg", 9)
        val result = mergeCastPortraits(listOf(crew, first, second), listOf(
            MetaCastMember("Localized name", "Remote role", "https://image.tmdb.org/a.jpg", 7),
            MetaCastMember("Second", "Lead", "https://image.tmdb.org/b.jpg", 8)
        ))
        assertEquals(first, result[0]); assertEquals(crew, result[2])
        assertEquals("https://image.tmdb.org/b.jpg", result[1].photo)
        assertEquals("Lead", result[1].character)
    }
    @Test fun uniqueNamesCanHydrateMissingIdsWithoutConfusingDifferentPeopleWithTheSameName() {
        val remote = MetaCastMember("Actor", "Role", "https://image.tmdb.org/a.jpg", 7)
        assertEquals(remote.photo, mergeCastPortraits(listOf(MetaCastMember(" actor ")), listOf(remote))[0].photo)
        val conflicting = MetaCastMember("Actor", tmdbId = 8)
        assertNull(mergeCastPortraits(listOf(conflicting), listOf(remote))[0].photo)
        val ambiguous = listOf(MetaCastMember("Actor"), MetaCastMember("Actor", "Other role"))
        assertTrue(mergeCastPortraits(ambiguous, listOf(remote)).take(2).all { it.photo == null })
    }
    @Test fun unavailableRemoteCreditsDoNotRemoveExistingCredits() {
        val existing = listOf(MetaCastMember("Actor"), MetaCastMember("Director", "Director"))
        assertSame(existing, mergeCastPortraits(existing, emptyList()))
        assertTrue(needsCastPortraits(existing))
    }
    @Test fun brokenOrBlankPhotoValuesTriggerHydrationAndValidLocalImagesAreRetained() {
        listOf(null, "", " ", "null", "/relative.jpg", "https://").forEach { assertFalse(it, hasCastPortrait(it)) }
        listOf("https://image.tmdb.org/a.jpg", "file:///cache/a.png", "content://images/7").forEach {
            assertTrue(it, hasCastPortrait(it))
        }
    }
}
