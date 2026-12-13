@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.livetv

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.*
import com.nuvio.tv.R
import com.nuvio.tv.core.livetv.*
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.account.InputField
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.tvPointerActivation
import java.util.UUID
import kotlinx.coroutines.launch

private const val AddSourceKey = "add-source"
private const val AddGuideKey = "add-guide"

@Composable
fun LiveTvSourcesScreen(onBack: () -> Unit, viewModel: LiveTvViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    // Never save credentials into Compose's saved-instance Bundle.
    key(state.profileId, state.storageVersion) {
        var editingSource by remember { mutableStateOf<LiveTvSource?>(null) }
        var editingGuide by remember { mutableStateOf<LiveTvEpgSource?>(null) }
        var editor by remember { mutableStateOf<String?>(null) }
        var removeSource by remember { mutableStateOf<LiveTvSource?>(null) }
        var removeGuide by remember { mutableStateOf<LiveTvEpgSource?>(null) }
        val listState = rememberLazyListState()
        val returnFocus = remember { FocusRequester() }
        var pendingFocus by remember { mutableStateOf<String?>(AddSourceKey) }
        val orderedSources = remember(state.settings.sources, state.settings.sourceOrder) { state.settings.orderedSources() }
        val orderedGuides = remember(state.settings.epgSources, state.settings.epgOrder) { state.settings.orderedEpgSources() }
        val rowKeys = remember(orderedSources, orderedGuides) {
            buildList {
                add(AddSourceKey)
                orderedSources.mapTo(this) { "source:${it.id}" }
                add(AddGuideKey)
                orderedGuides.mapTo(this) { "guide:${it.id}" }
            }
        }
        val target = pendingFocus?.let { if (it in rowKeys) it else AddSourceKey }
        fun returnModifier(key: String) = if (key == target) Modifier.focusRequester(returnFocus) else Modifier
        fun closeEditor() {
            pendingFocus = when {
                editingSource != null || editingGuide != null -> editor
                editor == "source:new" -> AddSourceKey
                editor == "guide:new" -> AddGuideKey
                else -> null
            }
            editor = null
            editingSource = null
            editingGuide = null
            viewModel.clearError()
        }
        BackHandler { if (editor != null) closeEditor() else onBack() }
        LaunchedEffect(state.ready, busy, editor, target, rowKeys) {
            if (!state.ready || busy || editor != null || target == null) return@LaunchedEffect
            val index = rowKeys.indexOf(target)
            if (listState.layoutInfo.visibleItemsInfo.none { it.index == index }) listState.scrollToItem(index)
            withFrameNanos { }
            returnFocus.requestFocus()
            pendingFocus = null
        }

        Column(Modifier.fillMaxSize().background(NuvioTheme.colors.Background).padding(32.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                LiveTvButton(onClick = { if (editor != null) closeEditor() else onBack() }) { Text(stringResource(R.string.livetv_back)) }
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.livetv_sources_title), style = MaterialTheme.typography.headlineMedium)
                    Text(stringResource(R.string.livetv_sources_subtitle), style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextSecondary)
                }
                LiveTvButton(enabled = state.ready && !busy, onClick = { if (!state.refreshing) viewModel.refresh() }) {
                    Text(stringResource(if (state.refreshing) R.string.livetv_refresh_active else R.string.livetv_refresh))
                }
            }
            error?.let { Text(stringResource(it), color = NuvioTheme.colors.Error, style = MaterialTheme.typography.bodyMedium) }
            if (state.storageFailed) Text(stringResource(R.string.livetv_storage_failed), color = NuvioTheme.colors.Error)
            if (state.refreshNeeded && !state.refreshing) Text(stringResource(R.string.livetv_sources_refresh_needed), color = NuvioTheme.colors.TextSecondary)
            if (state.guideFailed) Text(stringResource(R.string.livetv_guide_failed), color = NuvioTheme.colors.Error)
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                LazyColumn(Modifier.weight(0.42f).testTag("source_manager_list"), state = listState,
                    verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(6.dp)) {
                    item(key = AddSourceKey) {
                        LiveTvButton(enabled = state.ready && !busy, onClick = {
                            editingSource = null; editingGuide = null; editor = "source:new"; viewModel.clearError()
                        }, modifier = Modifier.fillMaxWidth().then(returnModifier(AddSourceKey))) { Text(stringResource(R.string.livetv_add_source)) }
                    }
                    itemsIndexed(orderedSources, key = { _, source -> "source:${source.id}" }) { index, source ->
                        LiveTvSourceManagerRow(key = "source:${source.id}", title = source.name,
                            subtitle = state.skippedPlaylistEntries[source.id]?.let { count ->
                                stringResource(R.string.livetv_skipped_entries, count)
                            } ?: stringResource(if (source.id in state.failedSourceIds) R.string.livetv_source_unavailable else source.type.labelResource()),
                            active = source.enabled, index = index, count = orderedSources.size, ready = state.ready,
                            onEdit = {
                                if (!busy) { editingSource = source; editingGuide = null; editor = "source:${source.id}"; viewModel.clearError() }
                            }, onToggle = { viewModel.setSourceEnabled(source.id, !source.enabled) },
                            onMove = { direction, restored -> viewModel.moveSource(source.id, direction, restored) },
                            entryModifier = returnModifier("source:${source.id}"),
                            onRemove = { if (!busy) removeSource = source })
                    }
                    item(key = AddGuideKey) {
                        Spacer(Modifier.height(12.dp))
                        LiveTvButton(enabled = state.ready && !busy, onClick = {
                            editingGuide = null; editingSource = null; editor = "guide:new"; viewModel.clearError()
                        }, modifier = Modifier.fillMaxWidth().then(returnModifier(AddGuideKey))) { Text(stringResource(R.string.livetv_add_epg)) }
                    }
                    itemsIndexed(orderedGuides, key = { _, source -> "guide:${source.id}" }) { index, source ->
                        LiveTvSourceManagerRow(key = "guide:${source.id}", title = source.name,
                            subtitle = stringResource(R.string.livetv_guide), active = source.enabled,
                            index = index, count = orderedGuides.size, ready = state.ready,
                            onEdit = {
                                if (!busy) { editingGuide = source; editingSource = null; editor = "guide:${source.id}"; viewModel.clearError() }
                            }, onToggle = { viewModel.setEpgEnabled(source.id, !source.enabled) },
                            onMove = { direction, restored -> viewModel.moveEpg(source.id, direction, restored) },
                            entryModifier = returnModifier("guide:${source.id}"),
                            onRemove = { if (!busy) removeGuide = source })
                    }
                }
                Column(Modifier.weight(0.58f).padding(6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    key(editor) {
                        val source = editingSource?.let { selected -> state.settings.sources.firstOrNull { it.id == selected.id } }
                        val guide = editingGuide?.let { selected -> state.settings.epgSources.firstOrNull { it.id == selected.id } }
                        val editingPlaylist = editor?.startsWith("source:") == true
                        val editingEpg = editor?.startsWith("guide:") == true
                        val title = when {
                            editingPlaylist -> if (source == null) R.string.livetv_add_source else R.string.livetv_edit_source
                            editingEpg -> if (guide == null) R.string.livetv_add_epg else R.string.livetv_edit_epg
                            else -> R.string.livetv_source_details
                        }
                        Text(stringResource(title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(if (editor == null) 14.dp else 10.dp)) {
                            when {
                                editingPlaylist -> SourceEditor(source, busy, viewModel, ::closeEditor)
                                editingEpg -> GuideEditor(guide, busy, viewModel, ::closeEditor)
                                else -> {
                                    Text(stringResource(R.string.livetv_private), color = NuvioTheme.colors.TextSecondary)
                                    Text(stringResource(R.string.livetv_epg_help), color = NuvioTheme.colors.TextSecondary)
                                    Text(stringResource(R.string.livetv_sources_order_help), color = NuvioTheme.colors.TextSecondary)
                                }
                            }
                        }
                    }
                }
            }
        }
        removeSource?.let { source ->
            NuvioDialog(onDismiss = { removeSource = null }, title = stringResource(R.string.livetv_remove_title), subtitle = stringResource(R.string.livetv_remove_body)) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    LiveTvButton(onClick = { removeSource = null }) { Text(stringResource(R.string.livetv_cancel)) }
                    LiveTvButton(onClick = { viewModel.removeSource(source.id); removeSource = null; closeEditor() }) { Text(stringResource(R.string.livetv_remove)) }
                }
            }
        }
        removeGuide?.let { source ->
            NuvioDialog(onDismiss = { removeGuide = null }, title = stringResource(R.string.livetv_remove_epg_title)) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    LiveTvButton(onClick = { removeGuide = null }) { Text(stringResource(R.string.livetv_cancel)) }
                    LiveTvButton(onClick = { viewModel.removeEpg(source.id); removeGuide = null; closeEditor() }) { Text(stringResource(R.string.livetv_remove)) }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.SourceEditor(source: LiveTvSource?, busy: Boolean, viewModel: LiveTvViewModel, close: () -> Unit) {
    var type by remember { mutableStateOf(source?.type ?: LiveTvSourceType.M3U_URL) }
    var name by remember { mutableStateOf(source?.name.orEmpty()) }
    var url by remember { mutableStateOf(source?.url.orEmpty()) }
    var username by remember { mutableStateOf(source?.username.orEmpty()) }
    var password by remember { mutableStateOf(source?.password.orEmpty()) }
    var mac by remember { mutableStateOf(source?.macAddress.orEmpty()) }
    val save = remember { FocusRequester() }
    val canSave = !busy && name.isNotBlank() && url.isNotBlank()
    val lastField = Modifier.focusProperties { if (canSave) down = save }
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                url = uri.toString()
            } catch (_: Exception) { viewModel.showFileError() }
        }
    }
    // Two short rows stay usable on a 720p TV without squeezing the labels.
    LiveTvSourceType.entries.chunked(2).forEach { types ->
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            types.forEach { option ->
                LiveTvButton(enabled = !busy && source == null, onClick = { if (type != option) { type = option; url = "" } },
                    modifier = Modifier.semantics { selected = type == option },
                    colors = ButtonDefaults.colors(
                        containerColor = if (type == option) NuvioTheme.colors.FocusBackground else NuvioTheme.colors.Surface,
                        contentColor = NuvioTheme.colors.TextPrimary,
                        focusedContainerColor = NuvioTheme.colors.FocusBackground,
                        focusedContentColor = NuvioTheme.colors.FocusContent)) {
                    Text(stringResource(option.labelResource()))
                }
            }
        }
    }
    Text(
        text = stringResource(type.hintResource()),
        style = MaterialTheme.typography.bodyMedium,
        color = NuvioTheme.colors.TextSecondary,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    )
    LabeledInput(stringResource(R.string.livetv_name), name, { name = it })
    if (type == LiveTvSourceType.M3U_FILE) {
        LiveTvButton(modifier = lastField, onClick = { try { picker.launch(arrayOf("*/*")) } catch (_: Exception) { viewModel.showFileError() } }) {
            Text(stringResource(R.string.livetv_choose_file))
        }
        if (url.isNotBlank()) Text(stringResource(R.string.livetv_file_selected), color = NuvioTheme.colors.TextSecondary)
    } else LabeledInput(stringResource(R.string.livetv_url), url, { url = it }, keyboardType = KeyboardType.Uri,
        modifier = if (type == LiveTvSourceType.M3U_URL) lastField else Modifier)
    if (type == LiveTvSourceType.XTREAM || type == LiveTvSourceType.STALKER) {
        LabeledInput(stringResource(R.string.livetv_username), username, { username = it })
        LabeledInput(stringResource(R.string.livetv_password), password, { password = it }, password = true,
            modifier = if (type == LiveTvSourceType.XTREAM) lastField else Modifier)
    }
    if (type == LiveTvSourceType.STALKER) LabeledInput(stringResource(R.string.livetv_mac), mac, { mac = it }, modifier = lastField)
    Text(stringResource(if (type == LiveTvSourceType.STALKER) R.string.livetv_portal_help else R.string.livetv_private),
        style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        LiveTvButton(modifier = Modifier.focusRequester(save), enabled = canSave, onClick = {
            viewModel.saveSource(LiveTvSource(id = source?.id ?: UUID.randomUUID().toString(), name = name.trim(), type = type,
                url = url.trim(), username = username, password = password, macAddress = mac.trim(), enabled = source?.enabled ?: true), close)
        }) { Text(stringResource(R.string.livetv_save)) }
        LiveTvButton(enabled = !busy, onClick = close) { Text(stringResource(R.string.livetv_cancel)) }
    }
}

@Composable
private fun ColumnScope.GuideEditor(source: LiveTvEpgSource?, busy: Boolean, viewModel: LiveTvViewModel, close: () -> Unit) {
    var name by remember { mutableStateOf(source?.name.orEmpty()) }
    var url by remember { mutableStateOf(source?.url.orEmpty()) }
    val save = remember { FocusRequester() }
    val canSave = !busy && name.isNotBlank() && url.isNotBlank()
    LabeledInput(stringResource(R.string.livetv_name), name, { name = it })
    LabeledInput(stringResource(R.string.livetv_url), url, { url = it }, keyboardType = KeyboardType.Uri,
        modifier = Modifier.focusProperties { if (canSave) down = save })
    Text(stringResource(R.string.livetv_epg_help), color = NuvioTheme.colors.TextSecondary)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        LiveTvButton(modifier = Modifier.focusRequester(save), enabled = canSave, onClick = {
            viewModel.saveEpg(LiveTvEpgSource(source?.id ?: UUID.randomUUID().toString(), name.trim(), url.trim(), enabled = source?.enabled ?: true), close)
        }) { Text(stringResource(R.string.livetv_save)) }
        LiveTvButton(enabled = !busy, onClick = close) { Text(stringResource(R.string.livetv_cancel)) }
    }
}

/** Explicit actions only: focus/hover never changes the source configuration. */
@Composable
internal fun LiveTvSourceManagerRow(
    key: String, title: String, subtitle: String, active: Boolean, index: Int, count: Int, ready: Boolean,
    onEdit: () -> Unit, onToggle: () -> Unit, onMove: (Int, () -> Unit) -> Unit, onRemove: () -> Unit,
    entryModifier: Modifier = Modifier,
) {
    val entryFocus = remember { FocusRequester() }
    val upFocus = remember { FocusRequester() }
    val downFocus = remember { FocusRequester() }
    val currentIndex by rememberUpdatedState(index)
    val currentCount by rememberUpdatedState(count)
    val scope = rememberCoroutineScope()
    val enabledLabel = stringResource(if (active) R.string.livetv_source_enabled else R.string.livetv_source_disabled)
    fun move(direction: Int) {
        onMove(direction) {
            scope.launch {
                withFrameNanos { }
                val target = when {
                    direction < 0 && currentIndex > 0 -> upFocus
                    direction > 0 && currentIndex < currentCount - 1 -> downFocus
                    else -> entryFocus
                }
                runCatching { target.requestFocus() }
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        LiveTvEntry(title, "$enabledLabel · $subtitle", onEdit,
            entryModifier.testTag("source_entry_$key").focusRequester(entryFocus).semantics { stateDescription = enabledLabel })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            // Keeping the target mounted/enabled during short saves preserves remote focus.
            // LiveTvViewModel serializes actions and ignores duplicate activation while busy.
            LiveTvButton(enabled = ready, onClick = onToggle, modifier = Modifier.weight(1f).testTag("source_toggle_$key")) {
                Text(stringResource(if (active) R.string.livetv_disable else R.string.livetv_enable), maxLines = 1)
            }
            LiveTvButton(enabled = ready && index > 0, onClick = { move(-1) },
                modifier = Modifier.width(52.dp).focusRequester(upFocus).testTag("source_up_$key")) {
                Icon(Icons.Default.ArrowUpward, stringResource(R.string.livetv_move_up), Modifier.size(20.dp))
            }
            LiveTvButton(enabled = ready && index < count - 1, onClick = { move(1) },
                modifier = Modifier.width(52.dp).focusRequester(downFocus).testTag("source_down_$key")) {
                Icon(Icons.Default.ArrowDownward, stringResource(R.string.livetv_move_down), Modifier.size(20.dp))
            }
            LiveTvButton(enabled = ready, onClick = onRemove, modifier = Modifier.width(52.dp).testTag("source_remove_$key")) {
                Icon(Icons.Default.DeleteOutline, stringResource(R.string.livetv_remove), Modifier.size(20.dp))
            }
        }
    }
}

@Composable
internal fun LabeledInput(label: String, value: String, onChange: (String) -> Unit, password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text, modifier: Modifier = Modifier) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = NuvioTheme.colors.TextSecondary)
        InputField(value, onChange, label, keyboardType = if (password) KeyboardType.Password else keyboardType, isPassword = password,
            modifier = modifier.fillMaxWidth())
    }
}

@Composable
internal fun LiveTvEntry(title: String, subtitle: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(onClick = onClick, modifier = modifier.fillMaxWidth().tvPointerActivation(onClick = onClick),
        colors = ClickableSurfaceDefaults.colors(containerColor = NuvioTheme.colors.Surface, focusedContainerColor = NuvioTheme.colors.FocusBackground),
        shape = ClickableSurfaceDefaults.shape(NuvioTheme.shapes.backdropCard),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs), shape = NuvioTheme.shapes.backdropCard)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
        }
    }
}

private fun LiveTvSourceType.labelResource(): Int = when (this) {
    LiveTvSourceType.M3U_URL -> R.string.livetv_m3u_url
    LiveTvSourceType.M3U_FILE -> R.string.livetv_m3u_file
    LiveTvSourceType.XTREAM -> R.string.livetv_xtream
    LiveTvSourceType.STALKER -> R.string.livetv_stalker
}

private fun LiveTvSourceType.hintResource(): Int = when (this) {
    LiveTvSourceType.M3U_URL -> R.string.livetv_hint_m3u_url
    LiveTvSourceType.M3U_FILE -> R.string.livetv_hint_m3u_file
    LiveTvSourceType.XTREAM -> R.string.livetv_hint_xtream
    LiveTvSourceType.STALKER -> R.string.livetv_hint_stalker
}
