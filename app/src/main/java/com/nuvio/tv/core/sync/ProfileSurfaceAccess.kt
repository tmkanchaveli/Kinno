package com.nuvio.tv.core.sync

import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.ProfileStorageOwner
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject

internal data class ProfileSurfaceOwner(val storage: ProfileStorageOwner, val accountId: String?) {
    val profileId: Int get() = storage.profileId
}

internal class ProfileSurfaceAccess(private val auth: AuthManager, private val profiles: ProfileManager) {
    fun capture() = ProfileSurfaceOwner(profiles.storageOwner(profiles.activeProfileId.value), auth.currentUserId)

    suspend fun <T : Any> local(owner: ProfileSurfaceOwner, block: suspend (Int) -> T): T? =
        profiles.withCurrentStorageOwner(owner.storage) {
            if (auth.currentUserId == owner.accountId) block(owner.profileId) else null
        }

    suspend fun rpc(owner: ProfileSurfaceOwner, name: String, params: JsonObject): String {
        val account = requireNotNull(owner.accountId)
        suspend fun request(): String {
            check(local(owner) { true } == true) { "Profile storage owner changed" }
            return auth.accountRpc(account, name, params)
        }
        return try {
            request()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (auth.currentUserId != account || !auth.refreshSessionIfJwtExpired(error)) throw error
            request()
        }
    }
}
