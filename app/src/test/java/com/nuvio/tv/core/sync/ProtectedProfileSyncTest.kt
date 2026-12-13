package com.nuvio.tv.core.sync

import android.content.Context
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.data.local.ProfileDataStore
import com.nuvio.tv.data.local.ProfileSlotConflict
import com.nuvio.tv.data.local.ProfileSyncSnapshot
import com.nuvio.tv.domain.model.UserProfile
import com.squareup.moshi.Moshi
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.result.PostgrestResult
import io.github.jan.supabase.serializer.KotlinXSerializer
import io.ktor.http.Headers
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class ProtectedProfileSyncTest {
    @get:Rule val directory = TemporaryFolder()
    private val moshi = Moshi.Builder().build()
    private val context = mockk<Context>(relaxed = true) {
        every { applicationContext } returns this
        every { filesDir } answers { directory.root }
    }
    private val auth = mockk<AuthManager> { every { currentUserId } returns "owner" }
    private val rpc = mockk<Postgrest> { every { serializer } returns KotlinXSerializer() }
    private val profile = UserProfile(2, "A", "#123456")

    private fun response(json: String) = PostgrestResult(json, Headers.Empty, rpc)

    @Test fun lostCreateResponseReplaysExactRequestAfterReloadBeforeSendingTheNewerEdit() = runTest {
        val store = ProfileDataStore(context, moshi)
        store.clearAll()
        store.upsertProfile(profile, "owner")
        coEvery { rpc.rpc("kinno_profile_sync_v2_enabled") } returns response("true")
        val requests = mutableListOf<JsonObject>()
        coEvery { rpc.rpc("kinno_mutate_profile_v2", any<JsonObject>()) } answers {
            requests.add(secondArg())
            if (requests.size == 1) throw IOException("simulated lost HTTP response")
            response("""{"status":"applied","profile_index":2,"profile_id":"row-a","updated_at":"revision-${requests.size}"}""")
        }
        val first = ProtectedProfileSync(store, rpc, auth)
        assertTrue(runCatching { first.flushIfPending("owner") }.exceptionOrNull() is IOException)
        val reloaded = ProfileDataStore(context, moshi)
        reloaded.upsertProfile(profile.copy(name = "B"), "owner")
        assertEquals(true, ProtectedProfileSync(reloaded, rpc, auth).flushIfPending("owner"))
        assertEquals(3, requests.size)
        assertEquals(requests[0], requests[1])
        assertEquals("update", requests[2]["p_kind"]!!.jsonPrimitive.content)
        assertNotEquals(requests[0]["p_operation_id"], requests[2]["p_operation_id"])
        assertEquals("row-a", requests[2]["p_expected_id"]!!.jsonPrimitive.content)
        assertEquals("revision-2", requests[2]["p_expected_revision"]!!.jsonPrimitive.content)
        assertTrue(reloaded.syncSnapshot("owner").pending.isEmpty())
        assertNull(reloaded.syncSnapshot("owner").inFlight)
        coVerify(exactly = 1) { rpc.rpc("kinno_profile_sync_v2_enabled") }
        coVerify(exactly = 0) { rpc.rpc("sync_push_profiles", any<JsonObject>()) }
    }

    @Test fun unavailableEnrollmentCheckKeepsTheOfflineEditPending() = runTest {
        val store = ProfileDataStore(context, moshi)
        store.clearAll()
        store.upsertProfile(profile, "owner")
        coEvery { rpc.rpc("kinno_profile_sync_v2_enabled") } throws IOException("unavailable")
        val result = runCatching { ProtectedProfileSync(store, rpc, auth).flushIfPending("owner") }
        assertTrue(result.exceptionOrNull() is IOException)
        assertEquals(setOf(2), store.syncSnapshot("owner").pending)
        coVerify(exactly = 0) { rpc.rpc("sync_push_profiles", any<JsonObject>()) }
    }

    @Test fun existingAccountUsesLegacyUntilEnabledAndARejectedCreateStaysLocal() = runTest {
        val store = ProfileDataStore(context, moshi)
        store.clearAll()
        store.upsertProfile(profile, "owner")
        coEvery { rpc.rpc("kinno_profile_sync_v2_enabled") } returnsMany listOf(response("false"), response("true"))
        coEvery { rpc.rpc("kinno_mutate_profile_v2", any<JsonObject>()) } returns
            response("""{"status":"conflict","profile_index":2,"profile_id":"other-row","updated_at":"newer"}""")
        val client = ProtectedProfileSync(store, rpc, auth)
        assertEquals(false, client.flushIfPending("owner"))
        assertTrue(runCatching { client.flushIfPending("owner") }.exceptionOrNull() is ProfileSlotConflict)
        assertEquals(setOf(2), store.knownConflictIds())
        assertEquals(profile, store.syncSnapshot("owner").profilesById[2])
        assertTrue(store.isUnconfirmedSlot(2, "owner"))
    }

    @Test fun pinVerificationIsBoundToTheObservedRowAndRejectsItsReplacement() = runTest {
        val store = ProfileDataStore(context, moshi)
        store.clearAll()
        val snapshot = ProfileSyncSnapshot(listOf(profile.copy(id = 1), profile), emptySet(), setOf(1, 2),
            serverIds = mapOf(2 to "previous-row"), revisions = mapOf(2 to "previous-revision"))
        store.replaceRemoteProfiles("owner", snapshot, emptySet(), emptySet())
        store.markProtected("owner")
        val requests = mutableListOf<JsonObject>()
        coEvery { rpc.rpc("kinno_profile_pin_v2", any<JsonObject>()) } answers {
            requests.add(secondArg())
            response("""{"status":"conflict","unlocked":false,"retry_after_seconds":0}""")
        }
        val result = runCatching { ProtectedProfileSync(store, rpc, auth).pin("owner", "verify", 2, "1357", null) }
        assertTrue(result.exceptionOrNull() is ProfileSlotConflict)
        assertEquals("previous-row", requests.single()["p_expected_id"]!!.jsonPrimitive.content)
        coVerify(exactly = 0) { rpc.rpc("verify_profile_pin", any<JsonObject>()) }
    }
}
