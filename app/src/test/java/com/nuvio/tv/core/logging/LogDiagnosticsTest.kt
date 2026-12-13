package com.nuvio.tv.core.logging

import org.junit.Assert.*
import org.junit.Test

class LogDiagnosticsTest {
    @Test fun urlsNeverExposeUserInfoPathOrQueryCredentials() {
        val url = "https://fixture-user:fixture-password@example.test/live/path-user/path-password/1.ts?token=query-secret"
        assertEquals("host=example.test", url.urlForLog())
        val text = redactDiagnosticText("Opening $url failed: HTTP 403")
        listOf("fixture-user", "fixture-password", "path-user", "path-password", "query-secret").forEach { assertFalse(text.contains(it)) }
        assertTrue(text.contains("HTTP 403"))
    }

    @Test fun encodedAndJsonEscapedUrlsAreRemoved() {
        listOf(
            "https%3A%2F%2Fexample.test%2Flive%2Fencoded-user%2Fencoded-secret%2F1.ts",
            "https%253A%252F%252Fexample.test%252Flive%252Fencoded-user%252Fencoded-secret",
            "https:\\/\\/example.test\\/live\\/encoded-user\\/encoded-secret\\/1.ts"
        ).forEach { assertFalse(redactDiagnosticText(it).contains("encoded-secret")) }
    }

    @Test fun arbitraryHeaderValuesAreOmittedBeforeTruncation() {
        listOf(
            "headers={X-Custom: header-secret, Authorization: Bearer second-secret}",
            "http-header-fields=X-Custom: header-secret",
            "{\"Cookie\":\"session=header-secret; other=second-secret\"}",
            "Authorization: Basic header-secret"
        ).forEach { line ->
            assertFalse(line.rawForLog().contains("header-secret"))
            assertFalse(line.bodySnippetForLog(200).contains("second-secret"))
        }
    }

    @Test fun bareXtreamPathsAndCredentialFieldsAreRemoved() {
        val text = redactDiagnosticText("open '/live/path-user/path-secret/1.ts' password=field-secret username='field-user' token=token-secret")
        listOf("path-user", "path-secret", "field-secret", "field-user", "token-secret").forEach { assertFalse(text.contains(it)) }
    }

    @Test fun exceptionSummariesAndInvalidUrlsStayRedacted() {
        val failure = IllegalStateException("Failed https://example.test/live/user-secret/password-secret/1.ts", IllegalArgumentException("token=cause-secret"))
        val summary = failure.diagnosticSummary()
        assertTrue(summary.contains("IllegalStateException"))
        assertFalse(summary.contains("password-secret"))
        assertFalse(summary.contains("cause-secret"))
        assertEquals("[redacted-url]", "not a url with password-secret".urlForLog())
    }
}
