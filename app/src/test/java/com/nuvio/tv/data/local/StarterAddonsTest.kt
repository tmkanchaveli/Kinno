package com.nuvio.tv.data.local

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StarterAddonsTest {
    private val starter = listOf("https://v3-cinemeta.strem.io", "https://opensubtitles-v3.strem.io")

    @Test fun emptyAndBundledConfigurationsCanOfferSetup() {
        assertTrue(AddonPreferences.hasOnlyStarterAddons(emptyList()))
        assertTrue(AddonPreferences.hasOnlyStarterAddons(starter))
        assertTrue(AddonPreferences.hasOnlyStarterAddons(starter.map { "$it/manifest.json" }))
        assertTrue(AddonPreferences.hasOnlyStarterAddons(listOf(starter.last() + "/")))
    }

    @Test fun preserveCustomSourcesEvenWhenTheirManifestsCannotLoad() {
        assertFalse(AddonPreferences.hasOnlyStarterAddons(starter + "https://example.org/manifest.json"))
        assertFalse(AddonPreferences.hasOnlyStarterAddons(listOf(starter.first() + "/custom")))
        assertFalse(AddonPreferences.hasOnlyStarterAddons(listOf("https://v3-cinemeta.strem.io.example.org")))
    }
}
