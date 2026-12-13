package com.nuvio.tv.core.sync

import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.ProfileSyncSnapshot
import com.nuvio.tv.domain.model.UserProfile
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
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class ProfileMutationRetryTest {
    private fun legacyBackend() = mockk<ProtectedProfileSync> {
        coEvery { flushIfPending(any()) } returns false
        coEvery { pin(any(), any(), any(), any(), any()) } returns null
    }
    @Test fun changingAccountsDuringTheSlotCheckDoesNotSetAnotherAccountsPin() = runTest {
        var owner = "account-A"
        val auth = mockk<AuthManager>(relaxed = true) { every { currentUserId } answers { owner } }
        val manager = mockk<ProfileManager> {
            coEvery { isUnconfirmedRemoteSlot(2) } answers { owner = "account-B"; false }
        }
        val rpc = mockk<Postgrest>()
        val service = ProfileSyncService(auth, rpc, manager, mockk(), legacyBackend())

        assertTrue(service.setProfilePin(2, "1357") is SetProfilePinResult.Failure)
        coVerify(exactly = 0) { rpc.rpc("set_profile_pin", any<JsonObject>()) }
    }

    @Test fun aSuccessfulVerificationForThePreviousAccountDoesNotUnlockTheNewOne() = runTest {
        var owner = "account-A"
        val auth = mockk<AuthManager>(relaxed = true) { every { currentUserId } answers { owner } }
        val manager = mockk<ProfileManager>(relaxed = true)
        val rpc = mockk<Postgrest>()
        every { rpc.serializer } returns KotlinXSerializer()
        coEvery { rpc.rpc("verify_profile_pin", any<JsonObject>()) } answers {
            owner = "account-B"
            PostgrestResult("""[{"unlocked":true}]""", Headers.Empty, rpc)
        }
        assertTrue(ProfileSyncService(auth, rpc, manager, mockk(), legacyBackend()).verifyProfilePin(2, "1357").isFailure)
        coVerify(exactly = 1) { rpc.rpc("verify_profile_pin", any<JsonObject>()) }
    }

    @Test fun retryAfterCommittedDeleteDoesNotClearTheSlotOrRewriteOtherProfiles() = runTest {
        val auth = mockk<AuthManager>(relaxed = true) { every { currentUserId } returns "owner" }
        val manager = mockk<ProfileManager>(relaxed = true)
        val identity = mockk<SyncClientIdentity>()
        val rpc = mockk<Postgrest>()
        every { rpc.serializer } returns KotlinXSerializer()
        coEvery { rpc.rpc("sync_pull_profiles") } returns PostgrestResult(
            """[{"profile_index":1},{"profile_index":3,"name":"Other device's edit"}]""", Headers.Empty, rpc
        )
        val primary = UserProfile(1, "", "#1E88E5")
        val other = primary.copy(id = 3, name = "Other device's edit")
        val snapshot = ProfileSyncSnapshot(listOf(primary, other), setOf(2), setOf(1, 3))
        coEvery { manager.reconcileProfiles("owner", listOf(primary, other)) } returns snapshot

        ProfileSyncService(auth, rpc, manager, identity, legacyBackend()).pushToRemote().getOrThrow()

        coVerify(exactly = 0) { rpc.rpc("sync_delete_profile_data", any<JsonObject>()) }
        coVerify(exactly = 0) { rpc.rpc("sync_push_profiles", any<JsonObject>()) }
        coVerify(exactly = 1) { manager.acknowledgeProfiles("owner", snapshot) }
    }

    @Test fun failedProfilePushRemainsPendingAndNextPullRetries() = runTest {
        val auth = mockk<AuthManager>(relaxed = true) { every { currentUserId } returns "owner" }
        val manager = mockk<ProfileManager>(relaxed = true)
        val identity = mockk<SyncClientIdentity> { every { currentClientId() } returns "test-client" }
        val rpc = mockk<Postgrest>()
        every { rpc.serializer } returns KotlinXSerializer()
        coEvery { rpc.rpc("sync_pull_profiles") } answers {
            PostgrestResult("""[{"profile_index":1}]""", Headers.Empty, rpc)
        }
        val snapshot = ProfileSyncSnapshot(
            listOf(UserProfile(1, "A", "#000000"), UserProfile(2, "B", "#ffffff")), setOf(2), setOf(1)
        )
        coEvery { manager.reconcileProfiles("owner", any()) } returns snapshot
        var offline = true
        coEvery { rpc.rpc("sync_push_profiles", any<JsonObject>()) } answers {
            if (offline) throw IOException("offline")
            PostgrestResult("", Headers.Empty, rpc)
        }
        val service = ProfileSyncService(auth, rpc, manager, identity, legacyBackend())
        assertTrue(service.pushToRemote().isFailure)
        coVerify(exactly = 0) { manager.acknowledgeProfiles(any(), any()) }
        offline = false
        service.pullFromRemote().getOrThrow()
        coVerify(exactly = 2) { rpc.rpc("sync_push_profiles", any<JsonObject>()) }
        coVerify(exactly = 1) { manager.acknowledgeProfiles("owner", snapshot) }
    }
}
