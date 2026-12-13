package com.nuvio.tv.core.di

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.get
import kotlinx.coroutines.test.runTest
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class UnconfiguredBackendTest {
    @Test
    fun `disabled backend rejects requests before the engine opens a call`() = runTest {
        val calls = AtomicInteger()
        val transport = OkHttpClient.Builder()
            .eventListener(object : EventListener() {
                override fun callStart(call: Call) { calls.incrementAndGet() }
            })
            .dns { throw AssertionError("Disabled backend must never resolve DNS") }
            .build()
        val client = HttpClient(OkHttp) {
            engine { preconfigured = transport }
            install(UnconfiguredBackendPlugin)
        }
        try {
            for (path in listOf("/auth/v1/token", "/rest/v1/profiles", "/storage/v1/object/avatar")) {
                val failure = runCatching { client.get(UNCONFIGURED_BACKEND_URL + path) }.exceptionOrNull()
                assertTrue(failure is IllegalStateException)
                assertEquals(BACKEND_NOT_CONFIGURED_MESSAGE, failure?.message)
            }
            assertEquals(0, calls.get())
        } finally {
            client.close()
            transport.dispatcher.executorService.shutdown()
            transport.connectionPool.evictAll()
        }
    }
}
