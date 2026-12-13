package com.nuvio.tv.ui.screens.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.R
import com.nuvio.tv.core.torrent.TorrentCacheClearResult
import com.nuvio.tv.core.torrent.TorrentState
import com.nuvio.tv.data.local.PlayerSettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun PlaybackSettingsScreen(
    viewModel: PlaybackSettingsViewModel = hiltViewModel(),
    onBackPress: () -> Unit = {}
) {
    BackHandler { onBackPress() }

    SettingsStandaloneScaffold(
        title = stringResource(R.string.playback_title),
        subtitle = stringResource(R.string.playback_subtitle)
    ) {
        PlaybackSettingsContent(viewModel = viewModel)
    }
}

@Composable
fun PlaybackSettingsContent(
    viewModel: PlaybackSettingsViewModel = hiltViewModel(),
    initialFocusRequester: FocusRequester? = null
) {
    val profileId by viewModel.activeProfileId.collectAsStateWithLifecycle()
    val playerSettings by key(profileId) {
        viewModel.playerSettings.collectAsStateWithLifecycle(initialValue = remember { PlayerSettings() })
    }
    val transparentLetterbox by viewModel.transparentLetterbox.collectAsStateWithLifecycle(initialValue = false)
    val releaseDecoderOnBackground by viewModel.releaseDecoderOnBackground.collectAsStateWithLifecycle(initialValue = false)
    var expandedSections by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var openDialog by remember(profileId) { mutableStateOf<PlaybackDialog?>(null) }
    var torrentCacheClearResult by remember { mutableStateOf<TorrentCacheClearResult?>(null) }
    var torrentCacheClearFailed by remember { mutableStateOf(false) }
    val p2p = if (PlaybackSection.P2P.name in expandedSections) {
        val settings by viewModel.torrentSettingsFlow.collectAsStateWithLifecycle(initialValue = null)
        val cache by viewModel.torrentCacheState.collectAsStateWithLifecycle()
        val state by viewModel.torrentState.collectAsStateWithLifecycle()
        val canClear = state !is TorrentState.Connecting && state !is TorrentState.Streaming && !cache.isClearing
        settings?.let {
            P2pSettingsUi(
                enabled = it.p2pEnabled,
                hideStats = it.hideTorrentStats,
                profile = it.torrentProfile,
                cacheSize = it.cacheSize,
                cacheSummary = torrentCacheSummary(cache, canClear, torrentCacheClearResult, torrentCacheClearFailed),
                cacheClearEnabled = canClear
            )
        }
    } else null
    val coroutineScope = rememberCoroutineScope()
    var memoryUsageTrigger by remember { mutableIntStateOf(0) }
    var showMemoryUsage by remember { mutableStateOf(false) }
    val onUpdate: PlaybackSettingsUpdate = remember(viewModel, coroutineScope) {
        { block -> coroutineScope.launch { viewModel.block() } }
    }

    LaunchedEffect(memoryUsageTrigger) {
        if (memoryUsageTrigger == 0) return@LaunchedEffect
        showMemoryUsage = true
        delay(2200)
        showMemoryUsage = false
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SettingsDetailHeader(
            title = stringResource(R.string.playback_title),
            subtitle = stringResource(R.string.playback_subtitle)
        )

        SettingsGroupCard(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            PlaybackSettingsSections(
                playerSettings = playerSettings,
                p2p = p2p,
                expandedSections = expandedSections,
                onExpandedSectionsChange = { expandedSections = it },
                transparentLetterbox = transparentLetterbox,
                releaseDecoderOnBackground = releaseDecoderOnBackground,
                onUpdate = onUpdate,
                onOpenDialog = { openDialog = it },
                onMemorySettingChanged = { memoryUsageTrigger++ },
                onClearTorrentCache = {
                    torrentCacheClearResult = null
                    torrentCacheClearFailed = false
                    coroutineScope.launch {
                        runCatching { viewModel.clearTorrentCache() }
                            .onSuccess { torrentCacheClearResult = it }
                            .onFailure { torrentCacheClearFailed = true }
                    }
                },
                initialFocusRequester = initialFocusRequester
            )
        }

        AnimatedVisibility(
            visible = showMemoryUsage && (
                playerSettings.bufferEngineEnabled ||
                    playerSettings.parallelNetworkEnabled ||
                    playerSettings.nuvioPerformanceModeEnabled
                ),
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            PlaybackMemoryUsageCard(settings = playerSettings)
        }
    }

    val providerNames = when (openDialog) {
        PlaybackDialog.STREAM_AUTO_PLAY_ADDONS -> viewModel.installedAddonNames
        PlaybackDialog.STREAM_AUTO_PLAY_PLUGINS -> viewModel.enabledPluginNames
        else -> null
    }
    val names = providerNames?.let { flow ->
        key(flow) { flow.collectAsStateWithLifecycle(initialValue = null).value }
    }
    // Back can close a picker while its first list is still loading.
    BackHandler(enabled = providerNames != null && names == null) { openDialog = null }
    if (providerNames == null || names != null) PlaybackSettingsDialogs(
        dialog = openDialog,
        settings = playerSettings,
        profileId = profileId,
        p2p = p2p,
        providerNames = names.orEmpty(),
        onUpdate = onUpdate,
        onDismiss = { openDialog = null }
    )
}
