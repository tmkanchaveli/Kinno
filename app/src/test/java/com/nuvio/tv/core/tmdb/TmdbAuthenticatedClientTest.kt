package com.nuvio.tv.core.tmdb

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class TmdbAuthenticatedClientTest {
    @Test fun `key is injected at transport and removed from returned request`() = runTest {
        val keys = TmdbApiKeyStore(MemoryTmdbKeys(TEST_KEY_A))
        val chain = mockk<Interceptor.Chain>()
        every { chain.request() } returns Request.Builder()
            .url("https://api.themoviedb.org/3/discover/tv?api_key=obsolete&language=en")
            .header("Authorization", "obsolete").build()
        every { chain.proceed(any()) } answers {
            val sent = firstArg<Request>()
            assertTrue(sent.url.queryParameter("api_key") == TEST_KEY_A)
            assertEquals(listOf(TEST_KEY_A), sent.url.queryParameterValues("api_key"))
            assertNull(sent.header("Authorization"))
            response(sent)
        }
        TmdbApiKeyInterceptor(keys).intercept(chain).use {
            assertNull(it.request.url.queryParameter("api_key"))
            assertFalse(it.toString().contains(TEST_KEY_A))
            assertNull(it.networkResponse)
        }
    }

    @Test fun `unconfigured key and foreign destinations never proceed`() {
        val keys = TmdbApiKeyStore(MemoryTmdbKeys())
        listOf(
            "https://api.themoviedb.org/3/movie/1",
            "https://example.invalid/3/movie/1",
            "http://api.themoviedb.org/3/movie/1",
            "https://api.themoviedb.org:8443/3/movie/1"
        ).forEach { url ->
            val chain = mockk<Interceptor.Chain>()
            every { chain.request() } returns Request.Builder().url(url).build()
            assertTrue(runCatching { TmdbApiKeyInterceptor(keys).intercept(chain) }.exceptionOrNull() is IOException)
            verify(exactly = 0) { chain.proceed(any()) }
        }
    }

    @Test fun `failure cannot retain credential-bearing cause or message`() {
        val keys = TmdbApiKeyStore(MemoryTmdbKeys(TEST_KEY_A))
        val chain = chain()
        every { chain.proceed(any()) } throws IOException("Failed api_key=$TEST_KEY_A")
        val failure = runCatching { TmdbApiKeyInterceptor(keys).intercept(chain) }.exceptionOrNull()!!
        assertFalse(failure.toString().contains(TEST_KEY_A))
        assertNull(failure.cause)
    }

    @Test fun `response from superseded key is rejected`() {
        val keys = TmdbApiKeyStore(MemoryTmdbKeys(TEST_KEY_A))
        val chain = chain()
        every { chain.proceed(any()) } answers {
            runBlocking { keys.saveKey(TEST_KEY_B) }
            response(firstArg())
        }
        assertTrue(runCatching { TmdbApiKeyInterceptor(keys).intercept(chain) }.exceptionOrNull() is IOException)
    }

    @Test fun `redirect response never exposes its location or follows credentials`() {
        val keys = TmdbApiKeyStore(MemoryTmdbKeys(TEST_KEY_A))
        val chain = chain()
        every { chain.proceed(any()) } answers {
            response(firstArg()).newBuilder().code(302).header("Location", "https://example.invalid/?api_key=$TEST_KEY_A").build()
        }
        val failure = runCatching { TmdbApiKeyInterceptor(keys).intercept(chain) }.exceptionOrNull()!!
        assertFalse(failure.toString().contains(TEST_KEY_A))
        assertTrue(failure is IOException)
    }

    @Test fun `authenticated client isolates caches interceptors redirects and dispatcher`() {
        val inherited = Interceptor { throw AssertionError("Inherited logger must never receive a request") }
        val base = OkHttpClient.Builder().addInterceptor(inherited).addNetworkInterceptor(inherited).build()
        val client = tmdbAuthenticatedClient(base, TmdbApiKeyStore(MemoryTmdbKeys(TEST_KEY_A)))
        assertEquals(1, client.interceptors.size)
        assertTrue(client.interceptors.single() is TmdbApiKeyInterceptor)
        assertTrue(client.networkInterceptors.isEmpty())
        assertNull(client.cache)
        assertFalse(client.followRedirects)
        assertFalse(client.followSslRedirects)
        assertNotSame(base.dispatcher, client.dispatcher)
    }

    private fun chain(): Interceptor.Chain = mockk<Interceptor.Chain>().also {
        every { it.request() } returns Request.Builder().url("https://api.themoviedb.org/3/movie/1").build()
    }
    private fun response(request: Request): Response = Response.Builder().request(request)
        .protocol(Protocol.HTTP_1_1).code(200).message("OK").body("{}".toResponseBody()).build()
}
