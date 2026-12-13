@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.nuvio.tv.ui.screens.sports

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.key.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.nuvio.tv.ui.navigation.LocalPrimaryPageActive
import kotlinx.coroutines.cancelChildren
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.*
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.LocalContentViewportHeight
import com.nuvio.tv.R
import com.nuvio.tv.core.livetv.LiveTvChannel
import com.nuvio.tv.core.sports.*
import com.nuvio.tv.ui.screens.livetv.LabeledInput
import com.nuvio.tv.ui.screens.livetv.LiveTvButton
import com.nuvio.tv.ui.screens.livetv.LiveTvViewModel
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.KinnoMaterialBackground
import com.nuvio.tv.ui.theme.kinnoControlSurface
import com.nuvio.tv.ui.theme.useKinnoPetrol
import com.nuvio.tv.ui.theme.LocalKinnoGlassBackdrop
import dev.chrisbanes.haze.HazeState
import com.nuvio.tv.ui.util.tvPointerActivation
import coil3.compose.AsyncImage
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch

@Composable
fun SportsScreen(
    onSources: () -> Unit,
    onPlay: (LiveTvChannel, Int) -> Unit,
    viewModel: SportsViewModel = hiltViewModel(),
    playback: LiveTvViewModel = hiltViewModel(),
) {
    val pageActive = LocalPrimaryPageActive.current
    val currentPageActive by rememberUpdatedState(pageActive)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state by viewModel.state.collectAsStateWithLifecycle()
    val saving by viewModel.saving.collectAsStateWithLifecycle()
    val saveFailed by viewModel.saveFailed.collectAsStateWithLifecycle()
    val busy by playback.busy.collectAsStateWithLifecycle()
    val playbackError by playback.error.collectAsStateWithLifecycle()
    val latestOnPlay by rememberUpdatedState(onPlay)
    DisposableEffect(playback, pageActive) {
        if (!pageActive) playback.cancelPendingPlayback()
        onDispose { playback.cancelPendingPlayback() }
    }
    LaunchedEffect(playback, lifecycle, pageActive) {
        if (!pageActive) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            playback.playback.collect { if (currentPageActive && playback.isPlaybackCurrent(it)) latestOnPlay(it.channel, it.profileId) }
        }
    }
    DisposableEffect(viewModel, pageActive) {
        if (!pageActive) viewModel.setActive(false)
        onDispose { viewModel.setActive(false) }
    }
    LaunchedEffect(viewModel, lifecycle, pageActive) {
        if (!pageActive) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.setActive(true)
            try { kotlinx.coroutines.awaitCancellation() } finally { viewModel.setActive(false) }
        }
    }
    key(state.live.profileId, state.live.storageVersion) {
        SportsHubContent(state, saving, saveFailed, busy, playbackError, LocalContentFocusRequester.current,
            onSave = { chosen, completed -> viewModel.save(state.live.profileId, state.live.storageVersion, chosen, completed) },
            onRetryPreferences = viewModel::retryPreferences,
            onDay = viewModel::selectDay, onQuery = viewModel::search,
            onEntity = { entity -> when (entity.key.kind) {
                SportsEntityKind.Country -> viewModel.openCountry(entity)
                SportsEntityKind.Competition -> viewModel.openCompetition(entity)
                SportsEntityKind.Team -> viewModel.openTeam(entity)
            } },
            onMonth = viewModel::selectFixtureMonth, onCloseDetail = viewModel::closeDetail,
            onToggleFollow = viewModel::toggleFollow, onRefresh = viewModel::refreshHub,
            onCloseSearch = viewModel::closeSearch, onDashboardVisible = viewModel::setDashboardVisible,
            onBrowseAll = { viewModel.browseAllSports(state.live.profileId, state.live.storageVersion) },
            onSources = onSources,
            onPlay = { channel ->
                val current = playback.state.value
                if (currentPageActive && !playback.busy.value && current.profileId == state.live.profileId &&
                    current.storageVersion == state.live.storageVersion) {
                    current.channels.firstOrNull { it.id == channel.id }?.let(playback::play)
                }
            })
    }
}

@Composable
internal fun SportsPreferencesEditor(
    initial: SportsPreferences,
    saving: Boolean,
    failed: Boolean,
    onSave: (SportsPreferences) -> Unit,
    onCancel: (() -> Unit)? = null,
    onBrowseAll: (() -> Unit)? = null,
) {
    var sports by remember(initial) { mutableStateOf(initial.sports) }
    var leagues by remember(initial) { mutableStateOf(initial.soccerLeagueIds) }
    var teams by remember(initial) { mutableStateOf(initial.soccerTeamIds) }
    var search by remember { mutableStateOf("") }
    val matches = remember(search) {
        if (search.trim().length < 2) emptyList() else SportsCatalog.soccerTeams.filter { choice ->
            choice.name.contains(search.trim(), true) || choice.aliases.any { it.contains(search.trim(), true) }
        }.take(8)
    }
    val entry = LocalContentFocusRequester.current
    val continueFocus = remember { FocusRequester() }
    val localGlassBackdrop = remember { HazeState() }
    val sharedGlassBackdrop = LocalKinnoGlassBackdrop.current
    val glassBackdrop = sharedGlassBackdrop ?: localGlassBackdrop
    Box(Modifier.fillMaxSize()) {
        // Capture only the page ground, never the choices, labels or glass effects.
        Box(Modifier.matchParentSize()
            .background(NuvioTheme.colors.Background))
        CompositionLocalProvider(LocalKinnoGlassBackdrop provides glassBackdrop) {
            Column(Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(stringResource(R.string.sports_choose), style = MaterialTheme.typography.headlineMedium)
                Text(stringResource(R.string.sports_choose_hint), style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextSecondary)
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(4.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    item(key = "sports") {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SportsKind.entries.forEachIndexed { index, kind ->
                                SportsChoiceButton(kind.displayName(), kind in sports,
                                    modifier = Modifier.testTag("sports_choice_${kind.name}")
                                        .then(if (index == 0) Modifier.focusRequester(entry) else Modifier)
                                        .focusProperties { if (!saving && (sports.isNotEmpty() || onBrowseAll != null)) down = continueFocus },
                                    enabled = !saving, liquid = true) { sports = if (kind in sports) sports - kind else sports + kind }
                            }
                        }
                        // Keep the next step directly below the choices, ahead of optional leagues.
                        if (failed) Text(stringResource(R.string.sports_save_failed),
                            style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.Error)
                        FlowRow(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            // Reuse the focus node if Down arrives while the last choice is toggling.
                            val browseFirst = sports.isEmpty() && onBrowseAll != null
                            SportsEditorActionButton(
                                label = stringResource(when {
                                    browseFirst -> R.string.sports_explore_without_interests
                                    initial.completed -> R.string.livetv_save
                                    else -> R.string.sports_continue
                                }),
                                onClick = {
                                    if (sports.isEmpty()) onBrowseAll?.invoke()
                                    else onSave(initial.copy(completed = true, sports = sports, soccerLeagueIds = leagues, soccerTeamIds = teams))
                                },
                                enabled = !saving && (sports.isNotEmpty() || browseFirst), primary = true,
                                modifier = Modifier.testTag(if (browseFirst) "sports_browse_all" else "sports_save")
                                    .focusRequester(continueFocus))
                            onCancel?.let { SportsEditorActionButton(stringResource(R.string.livetv_cancel), it,
                                enabled = !saving, modifier = Modifier.testTag("sports_cancel")) }
                            if (!browseFirst) onBrowseAll?.let { SportsHubAction(stringResource(R.string.sports_explore_without_interests), it,
                                enabled = !saving, modifier = Modifier.testTag("sports_browse_all")) }
                        }
                    }
                    if (SportsKind.Soccer in sports) {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(stringResource(R.string.sports_leagues), style = MaterialTheme.typography.titleMedium)
                                Text(stringResource(R.string.sports_favorites_hint), style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SportsCatalog.soccerLeagues.forEach { choice ->
                                        SportsChoiceButton(choice.name, choice.id in leagues,
                                            modifier = Modifier.testTag("sports_league_${choice.id}"), enabled = !saving) {
                                            leagues = if (choice.id in leagues) leagues - choice.id else leagues + choice.id
                                        }
                                    }
                                }
                            }
                        }
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(stringResource(R.string.sports_teams), style = MaterialTheme.typography.titleMedium)
                                if (teams.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SportsCatalog.soccerTeams.filter { it.id in teams }.forEach { choice ->
                                        SportsChoiceButton(choice.name, true, enabled = !saving) { teams = teams - choice.id }
                                    }
                                }
                                LabeledInput(stringResource(R.string.sports_team_search), search, { search = it })
                                if (search.trim().length >= 2 && matches.isEmpty()) Text(stringResource(R.string.sports_no_team),
                                    style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    matches.forEach { choice ->
                                        SportsChoiceButton(choice.name, choice.id in teams,
                                            modifier = Modifier.testTag("sports_team_${choice.id}"), enabled = !saving) {
                                            teams = if (choice.id in teams) teams - choice.id else teams + choice.id
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SportsChoiceButton(label: String, chosen: Boolean, modifier: Modifier = Modifier,
    enabled: Boolean = true, liquid: Boolean = false, onClick: () -> Unit) {
    val focus = remember { FocusRequester() }
    val click = { focus.requestFocus(); onClick() }
    if (liquid) {
        SportsEditorActionButton(label, click, modifier.focusRequester(focus), enabled, chosen = chosen)
        return
    }
    val shape = RoundedCornerShape(12.dp)
    Button(onClick = click, enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp).focusRequester(focus).background(NuvioTheme.colors.Surface.copy(alpha = 1f), shape)
            .semantics { selected = chosen }.tvPointerActivation(enabled = enabled, onClick = click),
        scale = ButtonDefaults.scale(focusedScale = 1f),
        shape = ButtonDefaults.shape(shape),
        colors = ButtonDefaults.colors(
            containerColor = if (chosen) NuvioTheme.colors.selection.mutedBackground else Color.Transparent,
            contentColor = NuvioTheme.colors.TextPrimary,
            focusedContainerColor = NuvioTheme.colors.FocusBackground,
            focusedContentColor = NuvioTheme.colors.FocusContent),
        border = ButtonDefaults.border(focusedBorder = Border(sportsActionFocusBorder(), shape = shape)),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)) {
        // Natural width keeps league/team FlowRows wrapping; do not fill their row.
        Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            SportsEditorActionLabel(label, chosen)
        }
    }
}

/** Opaque Material actions preserve bounded input geometry and selected state. */
@Composable
private fun SportsEditorActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    chosen: Boolean? = null,
    primary: Boolean = false,
) {
    val shape = SportsActionFocusShape(verticalInset = 5.dp)
    val targetHeight = with(LocalDensity.current) { maxOf(48.dp, 20.sp.toDp() + 24.dp) }
    val radius = (targetHeight - 10.dp) / 2
    Box {
        val surface = Modifier.matchParentSize().padding(vertical = 5.dp)
        if (useKinnoPetrol) {
            Box(surface.kinnoControlSurface(radius = radius, primary = primary, selected = chosen == true, enabled = enabled))
        } else {
            KinnoMaterialBackground(surface.alpha(if (enabled) 1f else 0.45f), cornerRadius = radius,
                tint = if (primary) Color(0xFFB94B08) else if (chosen == true) Color(0xFFB94B08).copy(alpha = 0.22f)
                    else Color(0xFF101923).copy(alpha = 0.20f))
        }
        Button(onClick = onClick, enabled = enabled,
            modifier = modifier.focusProperties { canFocus = enabled }
                .then(if (chosen != null) Modifier.semantics { selected = chosen } else Modifier)
                .tvPointerActivation(enabled = enabled, onClick = onClick),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
            shape = ButtonDefaults.shape(RoundedCornerShape(24.dp)), scale = ButtonDefaults.scale(focusedScale = 1f),
            colors = ButtonDefaults.colors(containerColor = Color.Transparent,
                contentColor = NuvioTheme.colors.TextPrimary, focusedContainerColor = Color.Transparent,
                focusedContentColor = NuvioTheme.colors.TextPrimary, disabledContainerColor = Color.Transparent),
            border = ButtonDefaults.border(focusedBorder = Border(sportsActionFocusBorder(), shape = shape))) {
            // Keep the 156 dp default target including 12 dp padding on both sides.
            Row(Modifier.widthIn(min = 132.dp).heightIn(min = targetHeight), horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically) {
                SportsEditorActionLabel(label, chosen)
            }
        }
    }
}

@Composable
private fun SportsEditorActionLabel(label: String, chosen: Boolean?) {
    Row(Modifier.testTag("sports_action_content"), verticalAlignment = Alignment.CenterVertically) {
        if (chosen != null) {
            Box(Modifier.size(16.dp)) {
                if (chosen) Icon(Icons.Default.Check, contentDescription = null, tint = NuvioTheme.colors.Secondary)
            }
            Spacer(Modifier.width(8.dp))
        }
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp, lineHeight = 20.sp,
                platformStyle = PlatformTextStyle(includeFontPadding = false)),
            fontWeight = if (chosen != null) FontWeight.SemiBold else FontWeight.Normal)
    }
}

@Composable
internal fun SportsMessage(message: String, action: String? = null, onClick: () -> Unit = {}, entry: FocusRequester = FocusRequester.Default) {
    Column(Modifier.fillMaxSize().background(NuvioTheme.colors.Background).padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
        Text(message, style = MaterialTheme.typography.bodyLarge)
        action?.let { LiveTvButton(onClick = onClick, modifier = Modifier.focusRequester(entry)) { Text(it) } }
    }
}

private fun SportsKind.displayName(): String = when (this) {
    SportsKind.Soccer -> "Soccer"
    SportsKind.F1 -> "Formula 1"
    SportsKind.UFC -> "UFC"
}
