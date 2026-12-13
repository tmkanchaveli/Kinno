package com.nuvio.tv.domain.model

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeCustomizationPreferencesTest {
    @Test fun emptyPreferencesPreserveAllCurrentSectionsAndTabsInDefaultOrder() {
        val prefs = HomeCustomizationPreferences()
        assertEquals(listOf("network", "movies", "genre"), orderedKnownIds(prefs.sectionOrder, listOf("network", "movies", "genre")))
        assertEquals(listOf(213, 2739, 13), orderedKnownIds(prefs.networkOrder, listOf(213, 2739, 13)))
        assertEquals(emptySet<String>(), prefs.hiddenSections)
        assertEquals(emptySet<Int>(), prefs.hiddenNetworks)
        assertEquals(emptySet<Int>(), prefs.hiddenGenres)
    }

    @Test fun explicitOrderDropsObsoleteAndDuplicateIdsThenAppendsNewlyAvailableValues() {
        assertEquals(listOf("genre", "movies", "network", "anime"),
            orderedKnownIds(listOf("genre", "removed", "genre", "movies"), listOf("network", "movies", "genre", "anime", "anime")))
        assertEquals(listOf(13, 213, 2739), orderedKnownIds(listOf(13, 999, 13), listOf(213, 2739, 13)))
    }

    @Test fun normalizationIsBoundedAndKeepsUnknownIdsForFutureCatalogVersions() {
        val prefs = HomeCustomizationPreferences(
            sectionOrder = listOf(" network ", "", "network", "future:section"),
            hiddenSections = setOf(" future:section ", ""),
            networkOrder = listOf(13, 0, -1, 13, 999), hiddenNetworks = setOf(0, 999),
            genreOrder = (1..200).toList(), hiddenGenres = setOf(-1, 35),
        ).normalized()
        assertEquals(listOf("network", "future:section"), prefs.sectionOrder)
        assertEquals(setOf("future:section"), prefs.hiddenSections)
        assertEquals(listOf(13, 999), prefs.networkOrder)
        assertEquals(setOf(999), prefs.hiddenNetworks)
        assertEquals((1..128).toList(), prefs.genreOrder)
        assertEquals(setOf(35), prefs.hiddenGenres)
        assertEquals(prefs, prefs.normalized())
    }

    @Test fun hidingAllKnownTabsIsExplicitAndDoesNotResetTheirSavedOrder() {
        val prefs = HomeCustomizationPreferences(networkOrder = listOf(13, 213), hiddenNetworks = setOf(13, 213))
        assertEquals(emptyList<Int>(), orderedKnownIds(prefs.networkOrder, listOf(213, 13)).filterNot { it in prefs.hiddenNetworks })
        assertEquals(listOf(13, 213), orderedKnownIds(prefs.copy(hiddenNetworks = emptySet()).networkOrder, listOf(213, 13)))
    }
}
