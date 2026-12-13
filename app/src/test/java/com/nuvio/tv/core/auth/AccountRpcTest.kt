package com.nuvio.tv.core.auth

import com.nuvio.tv.domain.model.ServerCapabilities
import com.nuvio.tv.domain.model.ServerConfiguration
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.auth.user.UserInfo
import io.github.jan.supabase.auth.user.UserSession
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicReference

class AccountRpcTest {
    @Test fun requestKeepsExactlyOneOriginalBearerWhenSessionChangesInTransit() = runBlocking {
        fun session(ownerId: String): UserSession {
            val info = mockk<UserInfo> { every { id } returns ownerId }
            return mockk { every { user } returns info; every { accessToken } returns "test-session-$ownerId" }
        }
        val first = session("one")
        val second = session("two")
        val current = AtomicReference(first)
        val auth = mockk<Auth> {
            every { sessionStatus } returns MutableStateFlow(SessionStatus.Initializing)
            every { currentSessionOrNull() } answers { current.get() }
        }
        val sentHeaders = mutableListOf<List<String>>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            current.set(second)
            sentHeaders += chain.request().headers.values("Authorization")
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200)
                .message("OK").body("[]".toResponseBody()).build()
        }.build()
        val manager = spyk(AuthManager(auth, mockk(), client, client, mockk(), mockk(), mockk(),
            ServerConfiguration("https://collections.test", "test-key", ServerCapabilities(true, false), false)))
        every { manager.currentUserId } answers { current.get().user?.id }
        assertEquals("[]", manager.accountRpc("one", "sync_pull_collections", buildJsonObject {}))
        val refused = runCatching { manager.accountRpc("one", "sync_push_collections", buildJsonObject {}) }
        assertTrue(refused.exceptionOrNull() is IllegalStateException)
        assertEquals(listOf(listOf("Bearer test-session-one")), sentHeaders)
    }
}
