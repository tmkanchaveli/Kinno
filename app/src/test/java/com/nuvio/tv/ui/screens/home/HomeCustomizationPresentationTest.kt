package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.HomeCustomizationPreferences
import com.nuvio.tv.core.homecatalogs.HOME_CATALOGS
import com.nuvio.tv.ui.screens.settings.HomeCustomizationGroup
import com.nuvio.tv.ui.screens.settings.changeHomeCustomization
import com.nuvio.tv.ui.screens.settings.homeCustomizationOptions
import com.nuvio.tv.ui.util.StableList
import com.nuvio.tv.ui.util.asStable
import org.junit.Assert.*
import org.junit.Test

class HomeCustomizationPresentationTest {
    private fun base() = (listOf(MODERN_CONTINUE_WATCHING_ROW_KEY) + HOME_ADDED_SECTION_KEYS + "addon-original")
        .map { HeroCarouselRow(it, it, 0, StableList()) }
        .let { ModernHomePresentationState(it.asStable(), buildCarouselRowLookups(it)) }
    @Test fun defaultsExactlyPreserveCurrentOrderAndInstances() {
        val base = base(); val result = customizeAddedHomeRows(base, HomeCustomizationPreferences())
        assertEquals(base.rows.list, result.rows.list)
        base.rows.list.indices.forEach { assertSame(base.rows.list[it], result.rows.list[it]) }
    }
    @Test fun visibilityOnlySettingsFollowNewDefaultsAndExplicitOldOrderIsRetained() {
        val curated = HOME_CATALOGS.map { HOME_CURATED_PREFIX + it.id }
        val toggled = changeHomeCustomization(HomeCustomizationPreferences(), HomeCustomizationGroup.ROWS, curated.first(), null)
        assertTrue(toggled.sectionOrder.isEmpty())
        val defaultRows = customizeAddedHomeRows(base(), toggled).rows.list.map { it.key }
        assertEquals(listOf(MODERN_CONTINUE_WATCHING_ROW_KEY, HOME_NETWORK_ROW_KEY, HOME_GENRE_ROW_KEY) +
            curated.drop(1) + "addon-original", defaultRows)

        val oldSections = listOf(HOME_NETWORK_ROW_KEY) + curated.take(3) + HOME_GENRE_ROW_KEY + curated.drop(3)
        val oldGenres = listOf(28, 12, 35, 80, 99, 10751, 14, 27, 878, 53)
        val explicit = toggled.copy(sectionOrder = oldSections, genreOrder = oldGenres, hiddenGenres = setOf(80))
        assertEquals(listOf(MODERN_CONTINUE_WATCHING_ROW_KEY) + oldSections.filterNot { it in explicit.hiddenSections } +
            "addon-original", customizeAddedHomeRows(base(), explicit).rows.list.map { it.key })
        assertEquals(oldGenres.filterNot { it == 80 } + 18, explicit.enabledGenres().map { it.id })
    }
    @Test fun reorderedHiddenRowsLeaveContinueWatchingAndAddonIntact() {
        val keys = HOME_ADDED_SECTION_KEYS.reversed()
        val result = customizeAddedHomeRows(base(), HomeCustomizationPreferences(sectionOrder = keys,
            hiddenSections = setOf(HOME_NETWORK_ROW_KEY)))
        assertEquals(listOf(MODERN_CONTINUE_WATCHING_ROW_KEY) + keys.filterNot { it == HOME_NETWORK_ROW_KEY } + "addon-original",
            result.rows.list.map { it.key })
        result.rows.list.forEachIndexed { index, row -> assertEquals(index, result.lookups.rowIndexByKey.map[row.key]) }
    }
    @Test fun allHiddenIsExplicitAndDoesNotTurnBackIntoDefaults() {
        val prefs = HomeCustomizationPreferences(hiddenSections = HOME_ADDED_SECTION_KEYS.toSet(),
            hiddenNetworks = HOME_NETWORKS.mapTo(mutableSetOf()) { it.id }, hiddenGenres = HOME_GENRES.mapTo(mutableSetOf()) { it.id })
        assertEquals(listOf(MODERN_CONTINUE_WATCHING_ROW_KEY, "addon-original"), customizeAddedHomeRows(base(), prefs).rows.list.map { it.key })
        assertTrue(prefs.enabledNetworks().isEmpty()); assertTrue(prefs.enabledGenres().isEmpty())
    }
    @Test fun controlsOnlyMutateTheirInventoryAndUnknownActionsAreIgnored() {
        val original = HomeCustomizationPreferences(hiddenSections = setOf(HOME_GENRE_ROW_KEY), networkOrder = listOf(999999))
        val moved = changeHomeCustomization(original, HomeCustomizationGroup.NETWORKS, "2739", -1)
        assertEquals(999999, moved.networkOrder.last()); assertEquals(2739, moved.networkOrder.first()); assertEquals(original.hiddenSections, moved.hiddenSections)
        val hidden = changeHomeCustomization(moved, HomeCustomizationGroup.NETWORKS, "2739", null)
        assertFalse(homeCustomizationOptions(HomeCustomizationGroup.NETWORKS, hidden).first().visible)
        assertEquals(hidden, changeHomeCustomization(hidden, HomeCustomizationGroup.NETWORKS, "not-known", 1))
        assertEquals(hidden, changeHomeCustomization(hidden, HomeCustomizationGroup.NETWORKS, "2739", -1))
    }
}
