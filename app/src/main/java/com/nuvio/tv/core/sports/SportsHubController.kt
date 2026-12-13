package com.nuvio.tv.core.sports

import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** UI projection owns no HTTP credentials or channel IDs. All work stops with the visible page. */
internal class SportsHubController(
    private val data: SportsDataRepository,
    private val scope: CoroutineScope,
    private val today: () -> LocalDate = LocalDate::now,
    private val isCurrentProfile: (Int, Long) -> Boolean,
) {
    private val mutableState = MutableStateFlow(SportsHubState(day = today()))
    val state = mutableState.asStateFlow()
    @Volatile private var profileId = 0
    @Volatile private var storageVersion = 0L
    private var preferences: SportsPreferences? = null
    @Volatile private var active = false
    @Volatile private var generation = 0L
    @Volatile private var todayRequest = 0L
    @Volatile private var searchRequest = 0L
    @Volatile private var detailRequest = 0L
    private var todayJob: Job? = null
    private var searchJob: Job? = null
    private var detailJob: Job? = null
    private var country: SportsEntity? = null
    private var searchVisible = false
    private var dashboardVisible = true
    private var followsToday = true

    fun configure(id: Int, version: Long, value: SportsPreferences?) {
        val contextChanged = id != profileId || version != storageVersion
        val preferencesChanged = value != preferences
        if (!contextChanged && !preferencesChanged) return
        stop()
        profileId = id
        storageVersion = version
        preferences = value
        if (contextChanged) {
            country = null
            searchVisible = false
            followsToday = true
            mutableState.value = SportsHubState(profileId = id, storageVersion = version, day = today())
        } else if (value != null && preferencesChanged) {
            mutableState.update { it.copy(fixtures = it.fixtures.filter { fixture -> value.includesFixture(fixture) },
                followedTeams = it.followedTeams.filter(value::follows),
                followedCompetitions = it.followedCompetitions.filter(value::follows)) }
        }
        if (active && value?.completed == true && id > 0) resume()
    }

    fun setActive(value: Boolean) {
        if (active == value) return
        active = value
        if (!value) stop() else if (preferences?.completed == true && profileId > 0) resume()
    }

    private fun stop() {
        generation++
        todayRequest++; searchRequest++; detailRequest++
        todayJob?.cancel(); searchJob?.cancel(); detailJob?.cancel()
        todayJob = null; searchJob = null; detailJob = null
        mutableState.update { it.copy(loading = false, search = it.search.copy(loading = false), detail = it.detail?.copy(loading = false)) }
    }

    private fun current(epoch: Long): Boolean = active && generation == epoch && isCurrentProfile(profileId, storageVersion)

    private fun resume() {
        if (dashboardVisible) loadToday()
        val current = mutableState.value
        if (searchVisible && current.detail == null) loadSearch(current.search.query, country, debounce = false)
        current.detail?.let { loadDetail(it.entity, it.month) }
    }

    fun selectDay(day: LocalDate) {
        followsToday = day == today()
        if (mutableState.value.day == day) return
        mutableState.update { it.copy(day = day, fixtures = emptyList(), updatedAtMillis = null, stale = false, error = null) }
        loadToday()
    }

    fun setDashboardVisible(value: Boolean) {
        if (dashboardVisible == value) return
        dashboardVisible = value
        if (value) loadToday() else {
            todayRequest++
            todayJob?.cancel(); todayJob = null
            mutableState.update { it.copy(loading = false) }
        }
    }

    fun refresh() {
        loadToday(force = true)
        mutableState.value.detail?.let { loadDetail(it.entity, it.month, force = true) }
    }

    private fun loadToday(force: Boolean = false) {
        todayJob?.cancel()
        val request = ++todayRequest
        val prefs = preferences?.takeIf { it.completed } ?: return
        if (!active || !dashboardVisible || profileId <= 0) return
        val epoch = generation
        var day = mutableState.value.day
        todayJob = scope.launch {
            val followed = data.followed(prefs)
            if (!current(epoch) || request != todayRequest) return@launch
            mutableState.update { it.copy(followedTeams = followed.first, followedCompetitions = followed.second) }
            // A small caller-owned directory lookup runs alongside the first useful Today
            // results. It is cancelled with this visible dashboard job, never a global worker.
            launch {
                try {
                    data.enrichLegacyFollows(prefs) { enriched ->
                        mutableState.update {
                            if (!current(epoch) || request != todayRequest) it
                            else it.copy(followedTeams = enriched.first, followedCompetitions = enriched.second)
                        }
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { /* Keep the unresolved saved favorite visible. */ }
            }
            var first = true
            while (isActive && current(epoch) && request == todayRequest) {
                if (followsToday && day != today()) {
                    day = today()
                    mutableState.update { it.copy(day = day, fixtures = emptyList(), updatedAtMillis = null, stale = false) }
                }
                mutableState.update { it.copy(loading = true, error = null) }
                try {
                    val page = data.today(prefs, day, force && first) { progress ->
                        mutableState.update {
                            if (!current(epoch) || request != todayRequest) it
                            else it.copy(fixtures = progress.items, updatedAtMillis = progress.fetchedAtMillis, stale = progress.stale)
                        }
                    }
                    if (!current(epoch) || request != todayRequest) return@launch
                    val refreshedFollows = data.followed(prefs)
                    if (!current(epoch) || request != todayRequest) return@launch
                    mutableState.update { it.copy(fixtures = page.items, loading = false, updatedAtMillis = page.fetchedAtMillis,
                        stale = page.stale, followedTeams = refreshedFollows.first, followedCompetitions = refreshedFollows.second,
                        error = if (page.stale) "Some sports data could not be refreshed." else null) }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) {
                    if (current(epoch) && request == todayRequest) mutableState.update {
                        it.copy(loading = false, stale = it.fixtures.isNotEmpty(), error = "Sports data is unavailable. Try again.")
                    }
                }
                first = false
                val live = mutableState.value.fixtures.any { it.status == SportsFixtureStatus.Live }
                delay(if ((day == today() || day == today().minusDays(1)) && live) 60_000L else 5 * 60_000L)
            }
        }
    }

    fun search(query: String) { searchVisible = true; country = null; loadSearch(query.take(160), null, debounce = true) }

    fun closeSearch() { searchVisible = false; cancelSearch() }

    private fun cancelSearch() {
        searchRequest++
        searchJob?.cancel(); searchJob = null
        mutableState.update { it.copy(search = it.search.copy(loading = false)) }
    }

    fun openCountry(entity: SportsEntity) {
        country = SportsHubCatalog.countries.firstOrNull { it.key == entity.key } ?: return
        searchVisible = true
        loadSearch("", country, debounce = false)
    }

    private fun loadSearch(query: String, country: SportsEntity?, debounce: Boolean) {
        searchJob?.cancel()
        val request = ++searchRequest
        val epoch = generation
        mutableState.update { it.copy(search = SportsSearchState(query, loading = active)) }
        if (!active || profileId <= 0) return
        searchJob = scope.launch {
            if (debounce && query.isNotBlank()) delay(250)
            try {
                val result = data.search(query, country) { progress ->
                    mutableState.update {
                        if (!current(epoch) || request != searchRequest) it else it.copy(search = progress)
                    }
                }
                if (current(epoch) && request == searchRequest) mutableState.update { it.copy(search = result) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                if (current(epoch) && request == searchRequest) mutableState.update {
                    it.copy(search = it.search.copy(loading = false, error = "Sports search is unavailable. Try again."))
                }
            }
        }
    }

    fun openTeam(entity: SportsEntity) {
        if (entity.key.kind != SportsEntityKind.Team || entity.sport != SportsKind.Soccer) return
        loadDetail(entity, YearMonth.now())
    }

    fun openCompetition(entity: SportsEntity) {
        val known = SportsHubCatalog.competitions.firstOrNull { it.key == entity.key } ?: return
        loadDetail(known, YearMonth.now())
    }

    fun selectMonth(month: YearMonth) {
        // Bound date navigation, requests and cached season history to a useful local window.
        val today = YearMonth.now()
        if (month < today.minusMonths(12) || month > today.plusMonths(18)) return
        mutableState.value.detail?.let { loadDetail(it.entity, month) }
    }

    fun closeDetail() {
        detailRequest++
        detailJob?.cancel(); detailJob = null
        mutableState.update { it.copy(detail = null) }
        if (searchVisible && active) loadSearch(mutableState.value.search.query, country, debounce = false)
    }

    private fun loadDetail(entity: SportsEntity, month: YearMonth, force: Boolean = false) {
        cancelSearch()
        detailJob?.cancel()
        val request = ++detailRequest
        val epoch = generation
        val old = mutableState.value.detail
        val next = if (old?.entity?.key == entity.key && old.month == month) old.copy(loading = active, error = null)
            else SportsEntityDetailState(entity, month, loading = active)
        mutableState.update { it.copy(detail = next) }
        if (!active || profileId <= 0) return
        detailJob = scope.launch {
            try {
                val detail = data.detail(entity, month, force)
                if (current(epoch) && request == detailRequest) mutableState.update { it.copy(detail = detail) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                if (current(epoch) && request == detailRequest) mutableState.update {
                    it.copy(detail = it.detail?.copy(loading = false, error = "Details are unavailable. Try again.", stale = it.detail.fixtures.isNotEmpty()))
                }
            }
        }
    }
}
