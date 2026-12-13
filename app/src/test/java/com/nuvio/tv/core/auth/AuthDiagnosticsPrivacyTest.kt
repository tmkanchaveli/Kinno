package com.nuvio.tv.core.auth

import com.nuvio.tv.core.auth.diagnostics.AuthDiagnosticsSession
import com.nuvio.tv.data.remote.dto.AuthDiagnosticReportRequestDto
import com.nuvio.tv.data.repository.AuthDiagnosticReportRepository
import com.nuvio.tv.data.repository.authDiagnosticQueueFile
import com.nuvio.tv.domain.model.ServerCapabilities
import com.nuvio.tv.domain.model.ServerConfiguration
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AuthDiagnosticsPrivacyTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test fun failuresKeepHttpStatusAndTimingWithoutCredentialsOrExceptionMessages() = runTest {
        val captured = slot<AuthDiagnosticReportRequestDto>()
        val repository = mockk<AuthDiagnosticReportRepository>()
        coEvery { repository.submit(capture(captured)) } returns Result.success("fixture-report")
        val session = AuthDiagnosticsSession(
            repository, "qr_login", serverConfiguration = ServerConfiguration(
                backendUrl = "https://example.test/private/fixture-path",
                publishableKey = "fixture-key",
                capabilities = ServerCapabilities(emailPasswordAuth = false, tvLogin = true),
                isCustom = false,
                tvLoginWebBaseUrl = "https://example.test/link?code=fixture-query"
            )
        )
        session.recordRequest("/pair", "POST")
        session.recordResponse("/pair", "POST", 403, false, 123)
        session.finishFailure("rejected", "/pair", 403,
            IllegalStateException("fixture-code", IllegalArgumentException("fixture-nonce")))

        val report = captured.captured
        val response = report.timeline.single { it.type == "response" }.response!!
        assertEquals(403, response.statusCode)
        assertEquals(123, response.bodyBytes)
        assertTrue(response.headers.isEmpty())
        assertNull(response.body)
        assertTrue(report.exceptions.single().causeChain.contains(IllegalArgumentException::class.java.name))
        listOf("fixture-path", "fixture-query", "fixture-key", "fixture-code", "fixture-nonce").forEach {
            assertFalse("Unexpected credential in report", report.toString().contains(it))
        }
    }

    @Test fun retiresOldReportsBeforeReadingAndDropsQueuesWhenReportingIsDisabled() {
        val directory = temporaryFolder.newFolder()
        val old = directory.resolve("auth_diagnostics_queue.jsonl").apply { writeText("fixture-code") }
        val unrelated = directory.resolve("profile-data").apply { writeText("fixture-profile") }
        val current = authDiagnosticQueueFile(directory, reportsEnabled = true)
        assertFalse(old.exists())
        current.writeText("safe-metadata")
        assertEquals("safe-metadata", authDiagnosticQueueFile(directory, reportsEnabled = true).readText())
        authDiagnosticQueueFile(directory, reportsEnabled = false)
        assertFalse(current.exists())
        assertTrue(unrelated.isFile)
    }
}
