package com.nuvio.tv.core.profile

import com.nuvio.tv.domain.model.AuthState

enum class ProfilePinAccess { UNKNOWN, LOCKED, OPEN }

internal enum class StartupProfileDecision { WAIT, PICK, ENTER }

internal fun startupProfileDecision(
    automaticCandidate: Boolean, admitted: Boolean, access: ProfilePinAccess, checking: Boolean
): StartupProfileDecision = when {
    admitted -> StartupProfileDecision.ENTER
    !automaticCandidate -> StartupProfileDecision.PICK
    access == ProfilePinAccess.OPEN -> StartupProfileDecision.ENTER
    access == ProfilePinAccess.UNKNOWN && checking -> StartupProfileDecision.WAIT
    else -> StartupProfileDecision.PICK
}

/** Only a lock response from this account can admit a cloud profile. */
data class ProfilePinSnapshot(val userId: String, val states: Map<Int, Boolean>) {
    companion object {
        fun access(auth: AuthState, snapshot: ProfilePinSnapshot?, id: Int, knownLocks: ProfilePinSnapshot? = null): ProfilePinAccess =
            when (auth) {
                AuthState.Loading -> ProfilePinAccess.UNKNOWN
                AuthState.SignedOut -> ProfilePinAccess.OPEN
                is AuthState.FullAccount -> when (snapshot?.takeIf { it.userId == auth.userId }?.states?.get(id)) {
                    true -> ProfilePinAccess.LOCKED
                    false -> ProfilePinAccess.OPEN
                    null -> if (knownLocks?.userId == auth.userId && knownLocks.states[id] == true) {
                        ProfilePinAccess.LOCKED
                    } else ProfilePinAccess.UNKNOWN
                }
            }
    }
}
