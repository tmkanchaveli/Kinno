package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey

/** Older profiles stored individual appearance keys, including deliberately chosen default values. */
internal object ProfileCaptionAppearance {
    val followSystem = booleanPreferencesKey("subtitle_follow_system_appearance")
    val subtitleSizeKey = intPreferencesKey("subtitle_size")
    val subtitleBoldKey = booleanPreferencesKey("subtitle_bold")
    val subtitleTextColorKey = intPreferencesKey("subtitle_text_color")
    val subtitleBackgroundColorKey = intPreferencesKey("subtitle_background_color")
    val subtitleOutlineEnabledKey = booleanPreferencesKey("subtitle_outline_enabled")
    val subtitleOutlineColorKey = intPreferencesKey("subtitle_outline_color")
    val subtitleOutlineWidthKey = intPreferencesKey("subtitle_outline_width")
    val subtitleHdrStyleEnabledKey = booleanPreferencesKey("subtitle_hdr_style_enabled")
    private val appearanceKeys = setOf(subtitleSizeKey, subtitleBoldKey, subtitleTextColorKey,
        subtitleBackgroundColorKey, subtitleOutlineEnabledKey, subtitleOutlineColorKey, subtitleOutlineWidthKey)

    fun followsSystem(prefs: Preferences): Boolean = prefs[followSystem]
        ?: (prefs[subtitleHdrStyleEnabledKey] != true && prefs.asMap().keys.none(appearanceKeys::contains))

    fun <T> setCustom(prefs: MutablePreferences, key: Preferences.Key<T>, value: T, deviceStyle: SubtitleStyleSettings? = null) {
        // The first edit starts from what the viewer sees. Toggling modes alone retains the
        // previous custom preset, and editing an already-custom profile leaves its other keys alone.
        if (deviceStyle != null) {
            prefs[subtitleSizeKey] = deviceStyle.size
            prefs[subtitleTextColorKey] = deviceStyle.textColor
            prefs[subtitleBackgroundColorKey] = deviceStyle.backgroundColor
            prefs[subtitleBoldKey] = deviceStyle.bold
            prefs[subtitleOutlineEnabledKey] = deviceStyle.outlineEnabled
            prefs[subtitleOutlineColorKey] = deviceStyle.outlineColor
        }
        prefs[key] = value
        prefs[followSystem] = false
    }
}
