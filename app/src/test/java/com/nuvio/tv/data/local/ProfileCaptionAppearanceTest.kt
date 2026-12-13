package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileCaptionAppearanceTest {
    @Test fun newProfileAndUnrelatedLegacySubtitleChoicesInheritDeviceAppearance() {
        val prefs = mutablePreferencesOf()
        assertTrue(ProfileCaptionAppearance.followsSystem(prefs))
        prefs[stringPreferencesKey("subtitle_preferred_language")] = "fr"
        prefs[intPreferencesKey("subtitle_vertical_offset")] = 12
        prefs[booleanPreferencesKey("subtitle_hdr_style_enabled")] = false
        assertTrue(ProfileCaptionAppearance.followsSystem(prefs))
    }

    @Test fun existingCustomizedAppearanceSurvivesTheUpgradeIncludingExplicitDefaultValues() {
        val prefs = mutablePreferencesOf(ProfileCaptionAppearance.subtitleSizeKey to 100)
        assertFalse(ProfileCaptionAppearance.followsSystem(prefs))
        assertFalse(ProfileCaptionAppearance.followsSystem(mutablePreferencesOf(ProfileCaptionAppearance.subtitleBoldKey to false)))
        assertFalse(ProfileCaptionAppearance.followsSystem(mutablePreferencesOf(ProfileCaptionAppearance.subtitleHdrStyleEnabledKey to true)))
    }

    @Test fun explicitSystemModeKeepsTheCustomChoiceAndAnEditCanSwitchBackAtomically() {
        val prefs = mutablePreferencesOf(ProfileCaptionAppearance.subtitleTextColorKey to 12345)
        prefs[ProfileCaptionAppearance.followSystem] = true
        assertTrue(ProfileCaptionAppearance.followsSystem(prefs))
        ProfileCaptionAppearance.setCustom(prefs, ProfileCaptionAppearance.subtitleSizeKey, 170)
        assertFalse(ProfileCaptionAppearance.followsSystem(prefs))
        assertEquals(170, prefs[ProfileCaptionAppearance.subtitleSizeKey])
        assertEquals(12345, prefs[ProfileCaptionAppearance.subtitleTextColorKey])
    }

    @Test fun firstManualEditKeepsTheOtherDeviceCaptionValues() {
        val prefs = mutablePreferencesOf()
        val device = SubtitleStyleSettings(size = 170, bold = true, textColor = 12345, backgroundColor = 67890)
        ProfileCaptionAppearance.setCustom(prefs, ProfileCaptionAppearance.subtitleSizeKey, 180, device)
        assertFalse(ProfileCaptionAppearance.followsSystem(prefs))
        assertEquals(180, prefs[ProfileCaptionAppearance.subtitleSizeKey])
        assertEquals(true, prefs[ProfileCaptionAppearance.subtitleBoldKey])
        assertEquals(12345, prefs[ProfileCaptionAppearance.subtitleTextColorKey])
        assertEquals(67890, prefs[ProfileCaptionAppearance.subtitleBackgroundColorKey])
    }
}
