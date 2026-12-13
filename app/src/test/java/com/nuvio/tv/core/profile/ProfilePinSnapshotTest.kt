package com.nuvio.tv.core.profile

import com.nuvio.tv.domain.model.AuthState
import org.junit.Assert.assertEquals
import org.junit.Test

class ProfilePinSnapshotTest {
    private val owner = AuthState.FullAccount("a", "a@example.test")
    private val snapshot = ProfilePinSnapshot("a", mapOf(1 to false, 2 to true))

    @Test fun rememberedUnlockedProfileGoesFromLoadingStraightToHome() {
        assertEquals(StartupProfileDecision.WAIT,
            startupProfileDecision(true, false, ProfilePinAccess.UNKNOWN, checking = true))
        assertEquals(StartupProfileDecision.ENTER,
            startupProfileDecision(true, false, ProfilePinAccess.OPEN, checking = false))
    }

    @Test fun failedMissingAndLockedRowsKeepTheRealPinChooserAvailable() {
        for (access in listOf(ProfilePinAccess.UNKNOWN, ProfilePinAccess.LOCKED)) {
            assertEquals(StartupProfileDecision.PICK, startupProfileDecision(true, false, access, checking = false))
        }
        assertEquals(StartupProfileDecision.PICK,
            startupProfileDecision(true, false, ProfilePinAccess.LOCKED, checking = true))
        assertEquals(StartupProfileDecision.PICK,
            startupProfileDecision(false, false, ProfilePinAccess.UNKNOWN, checking = true))
        assertEquals(StartupProfileDecision.ENTER,
            startupProfileDecision(false, true, ProfilePinAccess.UNKNOWN, checking = false))
    }

    @Test fun initialMultiProfileAndManualSwitchOpenTheChooserWithEitherSplashSetting() {
        val first = com.nuvio.tv.domain.model.UserProfile(id = 1, name = "First", avatarColorHex = "#111111")
        val second = first.copy(id = 2, name = "Second")
        for (splash in listOf(false, true)) {
            val prefs = com.nuvio.tv.data.local.StartupProfiles(2, listOf(first, second), false, splash)
            assertEquals(false, prefs.canEnterAutomatically(false))
            assertEquals(true, prefs.copy(useRemembered = true).canEnterAutomatically(false))
            assertEquals(false, prefs.copy(useRemembered = true).canEnterAutomatically(true))
            assertEquals(false, prefs.copy(activeId = 3, useRemembered = true).canEnterAutomatically(false))
            assertEquals(true, prefs.copy(profiles = listOf(second)).canEnterAutomatically(false))
        }
    }

    @Test fun cloudAdmissionRequiresAnExplicitUnlockedRowForThisAccount() {
        assertEquals(ProfilePinAccess.UNKNOWN, ProfilePinSnapshot.access(owner, null, 1))
        assertEquals(ProfilePinAccess.UNKNOWN, ProfilePinSnapshot.access(owner.copy(userId = "b"), snapshot, 1))
        assertEquals(ProfilePinAccess.UNKNOWN, ProfilePinSnapshot.access(owner, snapshot, 3))
        assertEquals(ProfilePinAccess.LOCKED, ProfilePinSnapshot.access(owner, snapshot, 2))
        assertEquals(ProfilePinAccess.OPEN, ProfilePinSnapshot.access(owner, snapshot, 1))
    }

    @Test fun localGuestCanEnterOnlyAfterAuthFinishesLoading() {
        assertEquals(ProfilePinAccess.UNKNOWN, ProfilePinSnapshot.access(AuthState.Loading, snapshot, 1))
        assertEquals(ProfilePinAccess.OPEN, ProfilePinSnapshot.access(AuthState.SignedOut, null, 1))
    }

    @Test fun failedRefreshKeepsAKnownLockButNeverAcceptsACachedUnlock() {
        assertEquals(ProfilePinAccess.LOCKED, ProfilePinSnapshot.access(owner, null, 2, snapshot))
        assertEquals(ProfilePinAccess.UNKNOWN, ProfilePinSnapshot.access(owner, null, 1, snapshot))
        assertEquals(ProfilePinAccess.UNKNOWN, ProfilePinSnapshot.access(owner.copy(userId = "b"), null, 2, snapshot))
        assertEquals(ProfilePinAccess.OPEN, ProfilePinSnapshot.access(owner, ProfilePinSnapshot("a", mapOf(2 to false)), 2, snapshot))
    }
}
