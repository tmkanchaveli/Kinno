package com.nuvio.tv.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogArtworkPlaceholderTest {
    @Test
    fun identifiesTitleOnlyProviderGradient() {
        assertTrue(isUnillustratedCatalogArtwork(380, 214) { x, y ->
            if (y > 145 && x > 100) 0xFFFFFF else ((30 + y / 8) shl 16) or 0x0400
        })
    }

    @Test
    fun keepsAnIllustratedPosterWithDarkAreas() {
        assertFalse(isUnillustratedCatalogArtwork(380, 214) { x, y ->
            if (x in 125..225 && y in 54..120) 0xA75218 else 0x101319
        })
    }
}
