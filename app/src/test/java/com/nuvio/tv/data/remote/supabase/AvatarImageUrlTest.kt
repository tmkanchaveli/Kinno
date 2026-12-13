package com.nuvio.tv.data.remote.supabase

import com.nuvio.tv.domain.model.ServerCapabilities
import com.nuvio.tv.domain.model.ServerConfiguration
import org.junit.Assert.assertEquals
import org.junit.Test

class AvatarImageUrlTest {
    private fun server(base: String? = null) = ServerConfiguration(
        backendUrl = "https://account.example.test/", publishableKey = "synthetic-public-key",
        capabilities = ServerCapabilities(false, true), isCustom = false, avatarPublicBaseUrl = base)

    @Test fun missingPublicBaseResolvesTheAccountCataloguePath() {
        assertEquals("https://account.example.test/storage/v1/object/public/avatars/animals/cat.png",
            resolvePublicAvatarImageUrl("animals/cat.png", server()))
    }
    @Test fun explicitCdnBaseIsPreserved() {
        assertEquals("https://cdn.example.test/avatars/cat.png",
            resolvePublicAvatarImageUrl("cat.png", server("https://cdn.example.test/avatars/")))
    }
    @Test fun alreadyAbsoluteAccountImageIsUnchanged() {
        val url = "https://images.example.test/upload.png?version=2"
        assertEquals(url, resolvePublicAvatarImageUrl(url, server()))
    }
    @Test fun pathAndBaseSeparatorsAreNormalized() {
        assertEquals("https://account.example.test/storage/v1/object/public/avatars/cat.png",
            resolvePublicAvatarImageUrl(" /cat.png ", server("  ")))
    }
    @Test fun emptyPathDoesNotRequestTheBucketRoot() {
        assertEquals("", resolvePublicAvatarImageUrl(" ", server()))
    }
    @Test fun unconfiguredBuildDoesNotInventAnAccountEndpoint() {
        assertEquals("cat.png", resolvePublicAvatarImageUrl("cat.png", server().copy(
            backendUrl = "https://unconfigured.invalid", publishableKey = "")))
    }
}
