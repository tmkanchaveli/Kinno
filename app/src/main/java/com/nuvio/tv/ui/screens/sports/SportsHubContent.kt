@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.sports

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.livetv.LiveTvChannel
import com.nuvio.tv.core.sports.*
import com.nuvio.tv.ui.navigation.LocalPrimaryPageActive
import com.nuvio.tv.ui.screens.livetv.GuidePosition
import com.nuvio.tv.ui.theme.LocalKinnoGlassBackdrop
import com.nuvio.tv.ui.theme.NuvioTheme
import dev.chrisbanes.haze.HazeState
import java.time.LocalDate
import java.time.YearMonth

/** One profile-owned presentation tree; callbacks are explicit activation, never focus or hover. */
@Composable
internal fun SportsHubContent(
    state: SportsScreenState,
    saving: Boolean,
    saveFailed: Boolean,
    busy: Boolean,
    playbackError: Int?,
    entry: FocusRequester,
    onSave: (SportsPreferences, () -> Unit) -> Unit,
    onRetryPreferences: () -> Unit,
    onDay: (LocalDate) -> Unit,
    onQuery: (String) -> Unit,
    onEntity: (SportsEntity) -> Unit,
    onMonth: (YearMonth) -> Unit,
    onCloseDetail: () -> Unit,
    onToggleFollow: (SportsEntity) -> Unit,
    onRefresh: () -> Unit,
    onSources: () -> Unit,
    onPlay: (LiveTvChannel) -> Unit,
    onCloseSearch: () -> Unit = {},
    onDashboardVisible: (Boolean) -> Unit = {},
    onBrowseAll: (() -> Unit)? = null,
) {
    val active = LocalPrimaryPageActive.current
    val currentActive by rememberUpdatedState(active)
    val focus = remember { SportsHubFocusState() }
    val dashboardScroll = remember { SportsDashboardScrollState() }
    val searchScroll = remember { LazyListState() }
    val detailScroll = remember(state.hub.detail?.entity?.key) { LazyListState() }
    var editing by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var guideOpen by remember { mutableStateOf(false) }
    var guidePosition by remember { mutableStateOf<GuidePosition?>(null) }
    // Text editing acknowledges each keystroke before the asynchronous VM/result projection.
    // This owner survives internal detail/Back and is discarded with the profile/storage key.
    var searchQueryDraft by remember { mutableStateOf<String?>(null) }
    var searchCountry by remember { mutableStateOf<SportsEntity?>(null) }
    var selectedSport by remember { mutableStateOf<SportsKind?>(null) }
    var selectedFixture by remember { mutableStateOf<SportsFixture?>(null) }
    var searchOrigin by remember { mutableStateOf<String?>(null) }
    var detailOrigin by remember { mutableStateOf<String?>(null) }
    var fixtureOrigin by remember { mutableStateOf<String?>(null) }
    val prefs = state.preferences
    val detail = state.hub.detail
    // Guide matches are current projections. A removed/cold fixture never keeps stale Watch links.
    val fixture = selectedFixture?.let { selected ->
        (detail?.fixtures.orEmpty() + state.hub.fixtures).firstOrNull { it.id == selected.id }
            ?: selected.copy(watchOptions = emptyList())
    }
    val closeEditor = { editing = false; if (currentActive) focus.pending = "overview:manage" }
    val closeFixture = { selectedFixture = null; focus.pending = fixtureOrigin }
    val closeGuide = {
        guideOpen = false
        guidePosition = null
        focus.pending = "overview:guide"
    }
    val closeDetail = { onCloseDetail(); focus.pending = detailOrigin }
    val closeSearch = { searching = false; onCloseSearch(); focus.pending = searchOrigin ?: "overview:search" }
    val dashboardVisible = active && prefs?.completed == true && !editing && !searching && fixture == null && detail == null
    DisposableEffect(dashboardVisible) {
        onDashboardVisible(dashboardVisible)
        onDispose { onDashboardVisible(false) }
    }
    LaunchedEffect(prefs?.sports) { if (selectedSport !in prefs?.sports.orEmpty()) selectedSport = null }
    BackHandler(enabled = active && (editing && prefs?.completed == true || fixture != null || detail != null || searching || guideOpen)) {
        when {
            editing -> closeEditor()
            fixture != null -> closeFixture()
            detail != null -> closeDetail()
            searching -> closeSearch()
            guideOpen -> closeGuide()
        }
    }
    SportsHubRestoreFocus(focus)
    val localBackdrop = remember { HazeState() }
    val shared = LocalKinnoGlassBackdrop.current
    val backdrop = shared ?: localBackdrop
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.matchParentSize()
            .background(NuvioTheme.colors.Background))
        if (prefs?.completed == true && !editing && !searching && !guideOpen && fixture == null && detail == null) {
            SportsReferenceStadium(Modifier.matchParentSize())
        }
        CompositionLocalProvider(LocalKinnoGlassBackdrop provides backdrop) {
            when {
                state.preferencesFailed -> SportsMessage(stringResource(R.string.sports_preferences_failed),
                    stringResource(R.string.sports_hub_retry), onRetryPreferences, entry)
                prefs == null -> SportsMessage(stringResource(R.string.sports_loading))
                !prefs.completed || editing -> SportsPreferencesEditor(prefs, saving, saveFailed,
                    onSave = { chosen -> onSave(chosen, closeEditor) },
                    onCancel = if (prefs.completed) closeEditor else null,
                    onBrowseAll = if (prefs.completed) null else onBrowseAll?.let { browse ->
                        { browse(); focus.pending = "overview:search" }
                    })
                else -> Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when {
                            fixture != null -> SportsHubFixtureDetail(fixture, busy, focus, entry, closeFixture, onPlay,
                                live = state.live, now = state.guideTimeMillis, onSources = onSources)
                            guideOpen -> SportsTimelineGuide(state, selectedSport, guidePosition, closeGuide,
                                onFixture = { position, match ->
                                    guidePosition = position
                                    fixtureOrigin = null
                                    selectedFixture = match
                                    focus.pending = "fixture-detail:back"
                                }, onPlay = { if (!busy) onPlay(it) })
                            detail != null -> SportsHubEntityDetail(detail, prefs.follows(detail.entity), saving, saveFailed,
                                focus, detailScroll, entry,
                                onFollow = { onToggleFollow(detail.entity) }, onMonth = onMonth,
                                onFixture = { fixtureOrigin = focus.lastFocused; selectedFixture = it; focus.pending = "fixture-detail:back" },
                                onBack = closeDetail, onRetry = onRefresh)
                            searching -> SportsHubSearch(state.hub.search, focus, searchScroll, entry,
                                onQuery = { value ->
                                    val next = value.take(160)
                                    searchQueryDraft = next
                                    searchCountry = null
                                    onQuery(next)
                                },
                                onEntity = {
                                    if (it.key.kind == SportsEntityKind.Country) {
                                        searchCountry = it
                                        searchQueryDraft = ""
                                        focus.pending = "search:input"
                                    } else {
                                        detailOrigin = focus.lastFocused
                                        focus.pending = "detail:back"
                                    }
                                    onEntity(it)
                                }, onBack = closeSearch, country = searchCountry, queryDraft = searchQueryDraft,
                                onClearCountry = {
                                    searchCountry = null; searchQueryDraft = ""; onQuery(""); focus.pending = "search:input"
                                })
                            else -> SportsHubDashboard(state.hub, state.matches, prefs, busy, entry, focus, dashboardScroll,
                                selectedSport, onSport = { selectedSport = it }, onDay = onDay,
                                onSearch = {
                                    searchOrigin = focus.lastFocused; searching = true; searchCountry = null
                                    val query = searchQueryDraft ?: state.hub.search.query
                                    searchQueryDraft = query
                                    onQuery(query); focus.pending = "search:input"
                                },
                                onManage = { editing = true },
                                onGuide = { guideOpen = true },
                                onEntity = { detailOrigin = focus.lastFocused; onEntity(it); focus.pending = "detail:back" },
                                onFixture = { fixtureOrigin = focus.lastFocused; selectedFixture = it; focus.pending = "fixture-detail:back" },
                                onPlay = onPlay, onRefresh = onRefresh, onSources = onSources)
                        }
                    }
                    // Keep the space stable when a late playback result arrives.
                    Box(Modifier.fillMaxWidth().height(22.dp).padding(horizontal = 32.dp)) {
                        val error = playbackError
                        if (error != null) Text(stringResource(error), style = MaterialTheme.typography.bodySmall,
                            color = NuvioTheme.colors.Error)
                        else if (busy) Text(stringResource(R.string.livetv_preparing), style = MaterialTheme.typography.bodySmall,
                            color = NuvioTheme.colors.TextSecondary)
                    }
                }
            }
        }
    }
}
