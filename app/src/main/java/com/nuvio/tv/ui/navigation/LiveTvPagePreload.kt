package com.nuvio.tv.ui.navigation

import androidx.compose.runtime.*
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavBackStackEntry
import com.nuvio.tv.core.livetv.LiveTvRepository
import com.nuvio.tv.core.livetv.LiveTvState
import com.nuvio.tv.core.livetv.liveTvSnapshotSignature
import com.nuvio.tv.data.local.ProfileDataStore
import dagger.Lazy
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal data class LiveTvPreloadIdentity(
    val profileId: Int,
    val storageVersion: Long,
    val configuration: String,
    val channels: LiveTvPreloadSnapshot,
    val programs: LiveTvPreloadSnapshot,
)

/** Identity only: comparing a large guide on the UI thread would defeat optional preparation. */
internal class LiveTvPreloadSnapshot(private val value: Any) {
    override fun equals(other: Any?): Boolean = other is LiveTvPreloadSnapshot && value === other.value
    override fun hashCode(): Int = System.identityHashCode(value)
}

internal fun liveTvPreloadReady(profileId: Int?, state: LiveTvState): Boolean =
    profileId != null && profileId == state.profileId && state.ready && !state.storageFailed &&
        (state.channels.isNotEmpty() || !state.refreshing)

/** Starts the existing encrypted-cache/refresh pipeline on IO; never starts a player or forces refresh. */
@HiltViewModel
internal class LiveTvPagePreloadViewModel @Inject constructor(
    private val repository: Lazy<LiveTvRepository>,
    profiles: ProfileDataStore,
) : ViewModel() {
    // Unlike the profile manager's seeded state, this first value is persisted.
    private val persistedProfile = MutableStateFlow<Int?>(null)
    init { viewModelScope.launch { profiles.activeProfileId.collect { persistedProfile.value = it } } }

    fun readiness(): Flow<PrimaryPagePreloadRequest?> = flow {
        val live = withContext(Dispatchers.IO) { repository.get() }
        emitAll(combine(persistedProfile, live.state) { profile, state ->
            if (!liveTvPreloadReady(profile, state)) null
            else {
                val sources = state.settings.sources
                val guide = state.settings.epgSources
                val identity = LiveTvPreloadIdentity(requireNotNull(profile), state.storageVersion,
                    liveTvSnapshotSignature(sources, guide),
                    LiveTvPreloadSnapshot(state.channels), LiveTvPreloadSnapshot(state.programs))
                PrimaryPagePreloadRequest(Screen.LiveTv.route, identity) {
                    val current = live.state.value
                    persistedProfile.value == profile && current.profileId == profile && current.ready &&
                        current.storageVersion == identity.storageVersion &&
                        current.settings.sources == sources && current.settings.epgSources == guide &&
                        current.channels === state.channels && current.programs === state.programs
                }
            }
        }.distinctUntilChanged { old, new -> old?.key == new?.key }.flowOn(Dispatchers.Default))
    }
}

/** The Home anchor owns the data observer and the same live playback VM is created by the real page. */
@Composable
internal fun rememberLiveTvPagePreload(
    anchor: NavBackStackEntry,
    homeActive: Boolean,
    input: PrimaryPreloadInput,
): PrimaryPagePreloadRequest? {
    val model: LiveTvPagePreloadViewModel = hiltViewModel(anchor, key = "retained-primary:live:preload")
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var request by remember(anchor) { mutableStateOf<PrimaryPagePreloadRequest?>(null) }
    LaunchedEffect(anchor, homeActive, lifecycle, model, input) {
        if (!homeActive) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            withTimeoutOrNull(PRIMARY_PRELOAD_EXPIRY_MILLIS) {
                awaitPrimaryPreloadSlice(input) { homeActive && anchor.lifecycle.currentState != Lifecycle.State.DESTROYED }
            } ?: return@repeatOnLifecycle
            model.readiness().collect { request = it }
        }
    }
    return request?.takeIf { it.isCurrent() }
}
