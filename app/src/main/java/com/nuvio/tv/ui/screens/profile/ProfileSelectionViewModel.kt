package com.nuvio.tv.ui.screens.profile

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfilePinAccess
import com.nuvio.tv.core.profile.ProfilePinSnapshot
import com.nuvio.tv.data.local.ProfileStorageOwner
import com.nuvio.tv.data.local.ProfileLockStateDataStore
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.data.local.ProfileSlotConflict
import com.nuvio.tv.core.sync.ProfileSettingsSyncService
import com.nuvio.tv.core.sync.ProfileSyncService
import com.nuvio.tv.core.sync.SetProfilePinResult
import com.nuvio.tv.data.remote.supabase.AvatarCatalogItem
import com.nuvio.tv.data.remote.supabase.AvatarRepository
import com.nuvio.tv.data.remote.supabase.ProfileBackgroundCatalogItem
import com.nuvio.tv.data.remote.supabase.ProfileBackgroundRepository
import com.nuvio.tv.data.remote.supabase.SupabaseProfilePinVerifyResult
import com.nuvio.tv.data.repository.MemberAccessRepository
import com.nuvio.tv.domain.model.CosmeticEntitlement
import com.nuvio.tv.domain.model.UserProfile
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface CreateProfileResult {
    data class Created(
        val profile: UserProfile,
        val settingsCopyResult: Result<Unit>?,
        val syncPending: Boolean,
        val slotConflict: Boolean
    ) : CreateProfileResult

    data object Failed : CreateProfileResult
}

enum class ProfileSelectionFailure { SYNC_PENDING, SLOT_CONFLICT, PIN_REQUIRED, PIN_UNAVAILABLE, UNEXPECTED }

enum class ProfilePinAction { SELECT, DELETE }

private data class VerifiedProfileAction(val account: AuthState, val slot: ProfileStorageOwner, val action: ProfilePinAction)

@HiltViewModel
class ProfileSelectionViewModel @Inject constructor(
    private val profileManager: ProfileManager,
    private val profileSyncService: ProfileSyncService,
    private val profileSettingsSyncService: ProfileSettingsSyncService,
    private val avatarRepository: AvatarRepository,
    private val profileBackgroundRepository: ProfileBackgroundRepository,
    memberAccessRepository: MemberAccessRepository,
    private val authManager: AuthManager,
    private val profileLockStateDataStore: ProfileLockStateDataStore,
    private val themeDataStore: com.nuvio.tv.data.local.ThemeDataStore
) : ViewModel() {
    val activeProfileId: StateFlow<Int> = profileManager.activeProfileId
    val profiles: StateFlow<List<UserProfile>> = profileManager.profiles

    val canAddProfile: Boolean
        get() = profileManager.canCreateProfile

    private val _avatarCatalog = MutableStateFlow<List<AvatarCatalogItem>>(emptyList())
    val avatarCatalog: StateFlow<List<AvatarCatalogItem>> = _avatarCatalog.asStateFlow()

    val hasProfileAvatarAccess: StateFlow<Boolean> = memberAccessRepository.access
        .map { access -> access.entitlements.includes(CosmeticEntitlement.PROFILE_AVATARS) }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val hasProfileBackgroundAccess: StateFlow<Boolean> = memberAccessRepository.access
        .map { access -> access.entitlements.includes(CosmeticEntitlement.PROFILE_BACKGROUNDS) }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val profileBackgroundCatalog: StateFlow<List<ProfileBackgroundCatalogItem>> = combine(
        profileBackgroundRepository.catalog,
        hasProfileBackgroundAccess
    ) { catalog, hasAccess -> if (hasAccess) catalog else emptyList() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _isCreating = MutableStateFlow(false)
    val isCreating: StateFlow<Boolean> = _isCreating.asStateFlow()

    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

    private val _isCopyingSettings = MutableStateFlow(false)
    val isCopyingSettings: StateFlow<Boolean> = _isCopyingSettings.asStateFlow()

    private val pinSnapshot = MutableStateFlow<ProfilePinSnapshot?>(null)
    private val knownLocks = profileLockStateDataStore.knownLocks.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private var pinRefresh: Job? = null
    private var verifiedAction: VerifiedProfileAction? = null
    val profilePinEnabled = combine(authManager.authState, pinSnapshot, knownLocks) { account, snapshot, locks ->
        val owner = (account as? AuthState.FullAccount)?.userId
        locks?.takeIf { it.userId == owner }?.states.orEmpty() + snapshot?.takeIf { it.userId == owner }?.states.orEmpty()
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    fun pinAccess(id: Int) = ProfilePinSnapshot.access(authManager.authState.value, pinSnapshot.value, id, knownLocks.value)

    val conflictingProfileIds get() = profileManager.conflictingProfileIds

    fun retryProfileSync() {
        viewModelScope.launch { profileSyncService.pushToRemote() }
    }

    private val _isPinOperationInProgress = MutableStateFlow(false)
    val isPinOperationInProgress: StateFlow<Boolean> = _isPinOperationInProgress.asStateFlow()

    // Declared before init: the theme collector below can emit synchronously on
    // Main.immediate when the theme stores are already cached.
    private val _profileThemes = MutableStateFlow<Map<Int, com.nuvio.tv.domain.model.AppTheme>>(emptyMap())
    val profileThemes: StateFlow<Map<Int, com.nuvio.tv.domain.model.AppTheme>> = _profileThemes.asStateFlow()

    init {
        viewModelScope.launch {
            combine(authManager.authState, profiles) { account, list -> account to list }.collectLatest {
                verifiedAction = null
                refreshProfilePinStates()
            }
        }
        viewModelScope.launch {
            hasProfileAvatarAccess.collectLatest { hasAccess ->
                loadAvatarCatalog(hasAccess)
            }
        }
        viewModelScope.launch {
            hasProfileBackgroundAccess.collectLatest { hasAccess ->
                if (hasAccess) {
                    profileBackgroundRepository.ensureLoaded()
                } else {
                    profileBackgroundRepository.invalidateCache()
                }
            }
        }
        viewModelScope.launch {
            profiles.flatMapLatest { profileList ->
                if (profileList.isEmpty()) {
                    flowOf(emptyMap())
                } else {
                    combine(
                        profileList.map { profile ->
                            themeDataStore.observeThemeForProfile(profile.id)
                                .map { theme -> profile.id to (theme ?: com.nuvio.tv.domain.model.AppTheme.WHITE) }
                        }
                    ) { entries -> entries.toMap() }
                }
            }.collectLatest { themes ->
                _profileThemes.value = themes
            }
        }
    }

    fun loadAvatarCatalog() {
        viewModelScope.launch {
            loadAvatarCatalog(hasProfileAvatarAccess.value)
        }
    }

    private suspend fun loadAvatarCatalog(hasMemberAccess: Boolean) {
        try {
            _avatarCatalog.value = avatarRepository.getAvatarCatalog(hasMemberAccess)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.e("ProfileSelectionVM", "Failed to load avatar catalog", error)
        }
    }

    fun getAvatarImageUrl(avatarId: String?): String? {
        if (avatarId == null) return null
        return avatarRepository.getAvatarImageUrl(avatarId, _avatarCatalog.value)
    }

    fun loadProfileBackground(id: String) {
        if (hasProfileBackgroundAccess.value) profileBackgroundRepository.loadSelectedAndPreload(id)
    }

    fun preloadProfileBackgrounds() {
        if (hasProfileBackgroundAccess.value) profileBackgroundRepository.preloadImages()
    }

    var isSelectingProfile = false
        private set

    fun selectProfile(id: Int, onComplete: () -> Unit, onFailure: (ProfileSelectionFailure) -> Unit) {
        if (isSelectingProfile) return
        val account = authManager.authState.value
        val slot = profileManager.storageOwner(id)
        val verified = consumeVerification(VerifiedProfileAction(account, slot, ProfilePinAction.SELECT))
        isSelectingProfile = true
        viewModelScope.launch {
            try {
                if (profileManager.isUnconfirmedRemoteSlot(id)) {
                    // Other integrations use the active numeric slot. Keep this selection on the
                    // picker until the server confirms that its slot belongs to this profile.
                    profileSyncService.pushToRemote()
                    if (profileManager.isUnconfirmedRemoteSlot(id)) {
                        onFailure(if (profileManager.hasKnownSlotConflict(id)) ProfileSelectionFailure.SLOT_CONFLICT
                            else ProfileSelectionFailure.SYNC_PENDING)
                        return@launch
                    }
                }
                val admitted = profileManager.setActiveProfile(slot) {
                    account == authManager.authState.value && (verified || pinAccess(id) == ProfilePinAccess.OPEN)
                }
                if (!admitted) {
                    val failure = if (pinAccess(id) == ProfilePinAccess.LOCKED) ProfileSelectionFailure.PIN_REQUIRED
                        else ProfileSelectionFailure.PIN_UNAVAILABLE
                    if (failure == ProfileSelectionFailure.PIN_UNAVAILABLE) refreshProfilePinStates()
                    onFailure(failure)
                    return@launch
                }
                onComplete()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e("ProfileSelectionVM", "Failed to select profile", error)
                onFailure(ProfileSelectionFailure.UNEXPECTED)
            } finally {
                isSelectingProfile = false
            }
        }
    }

    fun createProfile(
        name: String,
        avatarColorHex: String,
        avatarId: String? = null,
        copyFromProfileId: Int? = null,
        copyProviderCredentials: Boolean = false,
        onComplete: (CreateProfileResult) -> Unit = {}
    ) {
        if (_isCreating.value) return
        viewModelScope.launch {
            _isCreating.value = true
            val result = try {
                val profile = profileManager.createProfile(
                    name = name,
                    avatarColorHex = avatarColorHex,
                    avatarId = avatarId
                )
                if (profile != null) {
                    val sync = profileSyncService.pushToRemote()
                    val slotConflict = (sync.exceptionOrNull() as? ProfileSlotConflict)?.ids?.contains(profile.id) == true
                    val copyResult = copyFromProfileId?.let { sourceProfileId ->
                        profileSettingsSyncService.copyProfileSetup(
                            sourceProfileId = sourceProfileId,
                            targetProfileId = profile.id,
                            copyProviderCredentials = copyProviderCredentials
                        )
                    }
                    refreshProfilePinStates()
                    CreateProfileResult.Created(profile, copyResult, sync.isFailure, slotConflict)
                } else {
                    CreateProfileResult.Failed
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e("ProfileSelectionVM", "Failed to create profile", error)
                CreateProfileResult.Failed
            } finally {
                _isCreating.value = false
            }
            onComplete(result)
        }
    }

    fun copyProfileSettings(
        sourceProfileId: Int,
        targetProfileId: Int,
        copyProviderCredentials: Boolean,
        onComplete: (Result<Unit>) -> Unit
    ) {
        if (_isCopyingSettings.value) return
        viewModelScope.launch {
            _isCopyingSettings.value = true
            val result = try {
                profileSettingsSyncService.copyProfileSetup(
                    sourceProfileId = sourceProfileId,
                    targetProfileId = targetProfileId,
                    copyProviderCredentials = copyProviderCredentials
                )
            } finally {
                _isCopyingSettings.value = false
            }
            onComplete(result)
        }
    }

    fun updateProfile(profile: UserProfile) {
        if (_isSaving.value) return
        viewModelScope.launch {
            _isSaving.value = true
            profileManager.updateProfile(profile)
            profileSyncService.pushToRemote()
            refreshProfilePinStates()
            _isSaving.value = false
        }
    }

    fun deleteProfile(id: Int, onDenied: () -> Unit) {
        val target = VerifiedProfileAction(authManager.authState.value, profileManager.storageOwner(id), ProfilePinAction.DELETE)
        val verified = consumeVerification(target)
        viewModelScope.launch {
            val deleted = profileManager.deleteProfile(id) {
                authManager.authState.value == target.account && profileManager.storageOwner(id) == target.slot &&
                    (verified || pinAccess(id) == ProfilePinAccess.OPEN)
            }
            if (!deleted) {
                onDenied()
                return@launch
            }
            profileSyncService.pushToRemote()
            refreshProfilePinStates()
        }
    }

    fun refreshProfilePinStates() {
        pinRefresh?.cancel()
        pinSnapshot.value = null
        val account = authManager.authState.value as? AuthState.FullAccount ?: return
        val slots = profiles.value.associate { it.id to profileManager.storageOwner(it.id) }
        pinRefresh = viewModelScope.launch {
            var attempt = 0
            while (attempt < 4) {
                val result = profileSyncService.pullProfileLockStates()
                if (result.isSuccess) {
                    if (authManager.authState.value == account) {
                        val states = result.getOrThrow().filterKeys {
                            slots[it] == profileManager.storageOwner(it)
                        }
                        pinSnapshot.value = ProfilePinSnapshot(account.userId, states)
                        profileLockStateDataStore.rememberLocks(account.userId, states)
                    }
                    return@launch
                }
                Log.e(
                    "ProfileSelectionVM",
                    "Failed to refresh profile PIN states (attempt=$attempt)",
                    result.exceptionOrNull()
                )
                attempt++
                delay(2000L * attempt)
            }
        }
    }

    private fun consumeVerification(target: VerifiedProfileAction): Boolean {
        val matched = verifiedAction == target
        verifiedAction = null
        return matched
    }

    fun discardVerification() { verifiedAction = null }

    fun setProfilePin(
        profileId: Int,
        pin: String,
        currentPin: String? = null,
        onComplete: (SetProfilePinResult) -> Unit
    ) {
        if (_isPinOperationInProgress.value) return
        val account = authManager.authState.value as? AuthState.FullAccount
        viewModelScope.launch {
            _isPinOperationInProgress.value = true
            val result = profileSyncService.setProfilePin(profileId, pin, currentPin)
            // Server reporting CurrentPinRequired means a PIN exists remotely —
            // reconcile local cache so we never forget it again.
            if (result is SetProfilePinResult.Success || result is SetProfilePinResult.CurrentPinRequired) {
                if (account != null && authManager.authState.value == account) {
                    profileLockStateDataStore.rememberLocks(account.userId, mapOf(profileId to true))
                }
                refreshProfilePinStates()
            }
            _isPinOperationInProgress.value = false
            onComplete(result)
        }
    }

    fun clearProfilePin(profileId: Int, currentPin: String? = null, onComplete: (Boolean) -> Unit) {
        if (_isPinOperationInProgress.value) return
        viewModelScope.launch {
            _isPinOperationInProgress.value = true
            val success = profileSyncService.clearProfilePin(profileId, currentPin).isSuccess
            if (success) {
                refreshProfilePinStates()
            }
            _isPinOperationInProgress.value = false
            onComplete(success)
        }
    }

    fun verifyProfilePin(profileId: Int, pin: String, action: ProfilePinAction? = null,
                         onComplete: (Result<SupabaseProfilePinVerifyResult>) -> Unit) {
        if (_isPinOperationInProgress.value) return
        verifiedAction = null
        val target = action?.let { VerifiedProfileAction(authManager.authState.value, profileManager.storageOwner(profileId), it) }
        viewModelScope.launch {
            _isPinOperationInProgress.value = true
            val result = profileSyncService.verifyProfilePin(profileId, pin)
            if (result.getOrNull()?.unlocked == true && target != null && authManager.authState.value == target.account &&
                profileManager.storageOwner(profileId) == target.slot) verifiedAction = target
            _isPinOperationInProgress.value = false
            onComplete(result)
        }
    }
}
