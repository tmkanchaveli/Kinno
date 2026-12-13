package com.nuvio.tv.domain.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerConfigurationTest {
    private fun configuration(url: String, key: String = "public-test-key") = ServerConfiguration(
        backendUrl = url,
        publishableKey = key,
        capabilities = ServerCapabilities(emailPasswordAuth = true, tvLogin = true),
        isCustom = true
    )

    @Test
    fun `missing partial and malformed configuration disables account services`() {
        assertFalse(configuration("", "").isConfigured)
        assertFalse(configuration("", "public-test-key").isConfigured)
        assertFalse(configuration("https://accounts.example.com", "  ").isConfigured)
        assertFalse(configuration("not a URL").isConfigured)
        assertFalse(configuration("file:///accounts").isConfigured)
        assertFalse(configuration("https://offline.nuviofork.invalid").isConfigured)
    }

    @Test
    fun `configured remote and local self hosted servers stay enabled`() {
        assertTrue(configuration("https://accounts.example.com").isConfigured)
        assertTrue(configuration("http://192.168.1.20:8000").isConfigured)
        assertTrue(configuration("http://localhost:8000").isConfigured)
    }
}
