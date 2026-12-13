package com.nuvio.tv.core.diagnostics

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Test

class SentryNetworkBreadcrumbPrivacyTest {
    @Test
    fun `network breadcrumb contains only origin without URL credentials`() {
        val url = "https://basic-user:basic-password@provider.example:8443/live/panel-user/panel-password/123.ts?token=query-secret#fragment-secret".toHttpUrl()
        assertEquals("https://provider.example:8443/", networkBreadcrumbOrigin(url))
    }

    @Test
    fun `network breadcrumb removes opaque token path and query for LAN provider`() {
        val url = "http://192.168.1.5:8080/opaque-secret?username=panel-user&password=panel-password".toHttpUrl()
        assertEquals("http://192.168.1.5:8080/", networkBreadcrumbOrigin(url))
    }
}
