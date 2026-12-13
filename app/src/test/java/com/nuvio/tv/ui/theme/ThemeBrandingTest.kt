package com.nuvio.tv.ui.theme

import com.nuvio.tv.R
import com.nuvio.tv.domain.model.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Test

class ThemeBrandingTest {
    @Test
    fun everyThemeUsesTheKinnoWordmark() {
        AppTheme.entries.forEach { theme ->
            assertEquals(theme.name, R.drawable.kinno_wordmark_vector, theme.brandWordmarkResource)
        }
    }
}
