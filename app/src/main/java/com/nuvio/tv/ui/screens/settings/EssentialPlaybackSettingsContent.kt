package com.nuvio.tv.ui.screens.settings

import com.nuvio.tv.ui.theme.NuvioTheme

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.R
import com.nuvio.tv.data.local.AudioLanguageOption
import com.nuvio.tv.data.local.PlayerPreference
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.data.local.SubtitleLanguageOption
import com.nuvio.tv.ui.components.P2pConsentDialog
import kotlinx.coroutines.launch

@Composable
fun EssentialPlaybackSettingsContent(
    initialFocusRequester: FocusRequester? = null,
    viewModel: PlaybackSettingsViewModel = hiltViewModel()
) {
    val playerSettings by viewModel.playerSettings.collectAsStateWithLifecycle(initialValue = null)
    val torrentSettings by viewModel.torrentSettingsFlow.collectAsStateWithLifecycle(initialValue = null)
    val coroutineScope = rememberCoroutineScope()
    var showSubtitleLanguageDialog by remember { mutableStateOf(false) }
    var showAudioLanguageDialog by remember { mutableStateOf(false) }
    var showStreamSelectionDialog by remember { mutableStateOf(false) }
    var showP2pConsentDialog by remember { mutableStateOf(false) }
    val settings = playerSettings

    val listState = rememberLazyListState()

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
        ) {
            item(key = "header") {
                SettingsDetailHeader(
                    title = stringResource(R.string.essential_playback_header_title),
                    subtitle = stringResource(R.string.essential_playback_header_subtitle)
                )
            }
            item(key = "playback_basics") {
                SettingsGroupCard(modifier = Modifier.fillMaxWidth(), title = stringResource(R.string.essential_playback_basics)) {
                    SettingsActionRow(
                        title = stringResource(R.string.essential_stream_selection),
                        subtitle = null,
                        value = when (settings?.streamAutoPlayMode) {
                            StreamAutoPlayMode.FIRST_STREAM -> stringResource(R.string.stream_auto_play_first_stream)
                            StreamAutoPlayMode.MANUAL -> stringResource(R.string.stream_auto_play_manual_short)
                            StreamAutoPlayMode.REGEX_MATCH -> stringResource(R.string.stream_auto_play_smart_match)
                            null -> ""
                        },
                        onClick = { showStreamSelectionDialog = true },
                        enabled = settings != null,
                        modifier = if (initialFocusRequester != null) {
                            Modifier.focusRequester(initialFocusRequester)
                        } else {
                            Modifier
                        }
                    )
                    SettingsActionRow(
                        title = stringResource(R.string.essential_audio_language),
                        subtitle = null,
                        value = settings?.let { audioLanguageLabel(it.preferredAudioLanguage) },
                        onClick = { showAudioLanguageDialog = true },
                        enabled = settings != null
                    )
                    SettingsActionRow(
                        title = stringResource(R.string.essential_subtitle_language),
                        subtitle = null,
                        value = settings?.let { subtitleLanguageLabel(it.subtitleStyle) },
                        onClick = { showSubtitleLanguageDialog = true },
                        enabled = settings != null
                    )
                }
            }
            item(key = "subtitles") {
                SettingsGroupCard(title = stringResource(R.string.playback_section_subtitles)) {
                    SettingsToggleRow(
                        title = stringResource(R.string.sub_use_forced_subtitles),
                        subtitle = stringResource(R.string.sub_use_forced_subtitles_desc),
                        checked = settings?.subtitleStyle?.useForcedSubtitles == true,
                        onToggle = {
                            val current = settings ?: return@SettingsToggleRow
                            coroutineScope.launch { viewModel.setUseForcedSubtitles(!current.subtitleStyle.useForcedSubtitles) }
                        },
                        enabled = settings != null
                    )
                    SettingsActionRow(
                        title = stringResource(R.string.subtitle_style_title),
                        subtitle = null,
                        value = settings?.subtitleStyle?.let {
                            stringResource(if (it.followSystemAppearance) R.string.caption_appearance_tv else R.string.layout_custom)
                        },
                        onClick = {
                            val current = settings ?: return@SettingsActionRow
                            coroutineScope.launch { viewModel.setFollowSystemCaptionAppearance(!current.subtitleStyle.followSystemAppearance) }
                        },
                        enabled = settings != null && settings.playerPreference != PlayerPreference.EXTERNAL
                    )
                }
            }
            item(key = "up_next") {
                SettingsGroupCard(title = stringResource(R.string.playback_section_up_next)) {
                    SettingsToggleRow(
                        title = stringResource(R.string.essential_autoplay_next_episode),
                        subtitle = stringResource(R.string.essential_autoplay_next_episode_subtitle),
                        checked = settings?.streamAutoPlayNextEpisodeEnabled == true,
                        onToggle = {
                            val current = settings ?: return@SettingsToggleRow
                            coroutineScope.launch {
                                viewModel.setStreamAutoPlayNextEpisodeEnabled(!current.streamAutoPlayNextEpisodeEnabled)
                            }
                        },
                        enabled = settings != null
                    )
                    SettingsToggleRow(
                        title = stringResource(R.string.autoplay_post_play_recommendations),
                        subtitle = stringResource(R.string.autoplay_post_play_recommendations_sub),
                        checked = settings?.postPlayRecommendationsEnabled == true,
                        onToggle = {
                            val current = settings ?: return@SettingsToggleRow
                            coroutineScope.launch {
                                viewModel.setPostPlayRecommendationsEnabled(!current.postPlayRecommendationsEnabled)
                            }
                        },
                        enabled = settings != null
                    )
                }
            }
            item(key = "sources") {
                SettingsGroupCard(title = stringResource(R.string.sources_title)) {
                    SettingsToggleRow(
                        title = stringResource(R.string.essential_p2p_streams),
                        subtitle = stringResource(R.string.essential_p2p_streams_subtitle),
                        checked = torrentSettings?.p2pEnabled == true,
                        onToggle = {
                            val current = torrentSettings ?: return@SettingsToggleRow
                            if (current.p2pEnabled) {
                                viewModel.setP2pEnabled(false)
                            } else {
                                showP2pConsentDialog = true
                            }
                        },
                        enabled = torrentSettings != null
                    )
                }
            }
        }
        SettingsVerticalScrollIndicators(state = listState)
    }

    if (showSubtitleLanguageDialog && settings != null) {
        LanguageSelectionDialog(
            title = stringResource(R.string.essential_subtitle_language),
            selectedLanguage = when {
                settings.subtitleStyle.preferredLanguage == "none" -> null
                settings.subtitleStyle.isPreferredLanguageSystemDefault -> SubtitleLanguageOption.DEVICE
                else -> settings.subtitleStyle.preferredLanguage
            },
            showNoneOption = true,
            extraOptions = listOf(SubtitleLanguageOption.DEVICE to stringResource(R.string.appearance_language_system)),
            onLanguageSelected = { language ->
                coroutineScope.launch { viewModel.setSubtitlePreferredLanguage(language ?: "none") }
                showSubtitleLanguageDialog = false
            },
            onDismiss = { showSubtitleLanguageDialog = false }
        )
    }
    if (showAudioLanguageDialog && settings != null) {
        LanguageSelectionDialog(
            title = stringResource(R.string.essential_audio_language),
            selectedLanguage = settings.preferredAudioLanguage,
            showNoneOption = false,
            extraOptions = listOf(
                AudioLanguageOption.DEFAULT to stringResource(R.string.audio_lang_media_default),
                AudioLanguageOption.DEVICE to stringResource(R.string.audio_lang_device),
                AudioLanguageOption.ORIGINAL to stringResource(R.string.audio_lang_original)
            ),
            onLanguageSelected = { language ->
                if (language != null) {
                    coroutineScope.launch { viewModel.setPreferredAudioLanguage(language) }
                }
                showAudioLanguageDialog = false
            },
            onDismiss = { showAudioLanguageDialog = false }
        )
    }
    if (showStreamSelectionDialog && settings != null) {
        StreamAutoPlayModeDialog(
            selectedMode = settings.streamAutoPlayMode,
            onModeSelected = { mode ->
                coroutineScope.launch { viewModel.setStreamAutoPlayMode(mode) }
                showStreamSelectionDialog = false
            },
            onDismiss = { showStreamSelectionDialog = false }
        )
    }

    if (showP2pConsentDialog) {
        P2pConsentDialog(
            onEnableP2p = {
                viewModel.setP2pEnabled(true)
                showP2pConsentDialog = false
            },
            onDismiss = { showP2pConsentDialog = false }
        )
    }
}
