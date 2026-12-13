package com.nuvio.tv.ui.screens.sports

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.livetv.LiveTvRepository
import com.nuvio.tv.core.livetv.LiveTvState
import com.nuvio.tv.core.sports.*
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import java.time.LocalDate
import java.time.YearMonth

data class SportsScreenState(
    val live: LiveTvState = LiveTvState(),
    val preferences: SportsPreferences? = null,
    val preferencesFailed: Boolean = false,
    val matches: SportsBrowseResult = SportsBrowseResult(),
    val hub: SportsHubState = SportsHubState(),
    val guideTimeMillis: Long = 0,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SportsViewModel @Inject constructor(
    private val repository: LiveTvRepository,
    private val store: SportsPreferencesStore,
    private val dataRepository: SportsDataRepository? = null,
) : ViewModel() {
    private data class ProfileScope(val id: Int, val version: Long)
    private data class PreferenceSnapshot(val scope: ProfileScope, val value: SportsPreferences? = null, val failed: Boolean = false)
    private val reload = MutableStateFlow(0)
    private val profileScope = repository.state.map { ProfileScope(it.profileId, it.storageVersion) }.distinctUntilChanged()
    private val browseScope = MutableStateFlow<ProfileScope?>(null)
    private val storedPreferences = combine(profileScope, reload) { scope, _ -> scope }.flatMapLatest { scope ->
        if (scope.id <= 0) flowOf(PreferenceSnapshot(scope)) else store.observe(scope.id)
            .map { PreferenceSnapshot(scope, it) }
            .onStart { emit(PreferenceSnapshot(scope)) }
            .catch { failure ->
                if (failure is CancellationException) throw failure
                emit(PreferenceSnapshot(scope, failed = true))
            }
    }
    private val preferences = combine(storedPreferences, browseScope) { stored, browsing ->
        if (stored.scope == browsing && stored.value?.completed == false) {
            stored.copy(value = SportsPreferences(completed = true, sports = SportsKind.entries.toSet()))
        } else stored
    }
    private val clock = flow {
        while (currentCoroutineContext().isActive) {
            emit(System.currentTimeMillis())
            delay(30_000)
        }
    }
    private val guideMatches = SportsGuideMatchCache()
    private val fixtureProjection = SportsFixtureProjectionCache()
    private val guideState = combine(repository.state, preferences, clock) { live, prefs, now -> Triple(live, prefs, now) }
        .mapLatest { (live, prefs, now) ->
            if (prefs.scope != ProfileScope(live.profileId, live.storageVersion)) {
                guideMatches.clear()
                SportsScreenState(live)
            } else {
                val matches = if (prefs.value?.completed == true && live.ready) withContext(Dispatchers.Default) {
                    val context = currentCoroutineContext()
                    guideMatches.matches(live, prefs.value, now) { context.ensureActive() }
                } else {
                    guideMatches.clear()
                    SportsBrowseResult()
                }
                SportsScreenState(live, prefs.value, prefs.failed, matches, guideTimeMillis = now)
            }
        }// A retained hidden page has no STARTED collector. Stop its clock/matcher immediately,
        // retaining the replayed state so returning to Sports does not blank the current feed.
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 0), SportsScreenState())

    private val hubActive = MutableStateFlow(false)
    private val hubController = dataRepository?.let { data -> SportsHubController(data, viewModelScope) { id, version ->
        repository.state.value.let { it.profileId == id && it.storageVersion == version }
    } }
    val state: StateFlow<SportsScreenState> = hubController?.let { controller ->
        combine(guideState, controller.state) { guide, hub -> guide to hub }.mapLatest { (guide, hub) ->
            val live = repository.state.value
            if (guide.live.profileId != live.profileId || guide.live.storageVersion != live.storageVersion) {
                SportsScreenState(live)
            } else if (hub.profileId != live.profileId || hub.storageVersion != live.storageVersion) {
                guide.copy(hub = SportsHubState(profileId = live.profileId, storageVersion = live.storageVersion))
            } else withContext(Dispatchers.Default) {
                val context = currentCoroutineContext()
                // The current profile's preferences must be loaded before attaching private watch links.
                val matchingLive = if (guide.preferences?.completed == true && !guide.preferencesFailed) live else live.copy(ready = false)
                val projected = guide.copy(hub = fixtureProjection.project(hub, matchingLive, guide.guideTimeMillis) { context.ensureActive() })
                val latest = repository.state.value
                if (latest.profileId == live.profileId && latest.storageVersion == live.storageVersion) projected
                else SportsScreenState(latest)
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 0), SportsScreenState())
    } ?: guideState

    private val mutableSaving = MutableStateFlow(false)
    val saving = mutableSaving.asStateFlow()
    private val mutableSaveFailed = MutableStateFlow(false)
    val saveFailed = mutableSaveFailed.asStateFlow()
    private var saveJob: Job? = null
    private val saveGeneration = AtomicLong()

    init {
        viewModelScope.launch {
            profileScope.collect {
                if (browseScope.value != it) browseScope.value = null
                saveGeneration.incrementAndGet()
                saveJob?.cancel()
                mutableSaving.value = false
                mutableSaveFailed.value = false
                hubController?.configure(it.id, it.version, null)
            }
        }
        if (hubController != null) viewModelScope.launch {
            hubActive.flatMapLatest { active -> if (active) preferences else emptyFlow() }.collect { snapshot ->
                hubController.configure(snapshot.scope.id, snapshot.scope.version, snapshot.value)
            }
        }
    }

    fun retryPreferences() { reload.value++ }
    fun browseAllSports(profileId: Int, storageVersion: Long) {
        val scope = ProfileScope(profileId, storageVersion)
        if (profileId > 0 && repository.state.value.let { ProfileScope(it.profileId, it.storageVersion) } == scope) {
            browseScope.value = scope
        }
    }

    fun setActive(active: Boolean) { hubActive.value = active; hubController?.setActive(active) }
    fun selectDay(day: LocalDate) { hubController?.selectDay(day) }
    fun search(query: String) { hubController?.search(query) }
    fun closeSearch() { hubController?.closeSearch() }
    fun setDashboardVisible(visible: Boolean) { hubController?.setDashboardVisible(visible) }
    fun openCountry(entity: SportsEntity) { hubController?.openCountry(entity) }
    fun openTeam(entity: SportsEntity) { hubController?.openTeam(entity) }
    fun openCompetition(entity: SportsEntity) { hubController?.openCompetition(entity) }
    fun selectFixtureMonth(month: YearMonth) { hubController?.selectMonth(month) }
    fun closeDetail() { hubController?.closeDetail() }
    fun refreshHub() { hubController?.refresh() }
    fun toggleFollow(entity: SportsEntity) {
        if (!hubActive.value || entity.key.kind == SportsEntityKind.Country) return
        val current = state.value
        val prefs = current.preferences ?: return
        save(current.live.profileId, current.live.storageVersion, prefs.toggled(entity)) {}
    }

    fun save(profileId: Int, storageVersion: Long, preferences: SportsPreferences, onSaved: () -> Unit) {
        if (mutableSaving.value || preferences.sports.isEmpty()) return
        val scope = ProfileScope(profileId, storageVersion)
        if (scope != repository.state.value.let { ProfileScope(it.profileId, it.storageVersion) }) return
        val generation = saveGeneration.incrementAndGet()
        mutableSaving.value = true
        mutableSaveFailed.value = false
        saveJob = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    check(scope == repository.state.value.let { ProfileScope(it.profileId, it.storageVersion) })
                    store.save(profileId, preferences)
                }
                if (generation == saveGeneration.get() && scope == repository.state.value.let { ProfileScope(it.profileId, it.storageVersion) }) onSaved()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (generation == saveGeneration.get()) mutableSaveFailed.value = true
            } finally {
                if (generation == saveGeneration.get()) mutableSaving.value = false
            }
        }
    }
}
