@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.domain.model.DiscoverLocation
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Power
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.tv.material3.ExperimentalTvMaterial3Api
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioTheme

@Composable
internal fun ContentDiscoverySettingsContent(
    onNavigateToAddons: () -> Unit,
    onNavigateToPlugins: () -> Unit,
    showPlugins: Boolean,
    initialFocusRequester: FocusRequester?
) {
    var serverPage by rememberSaveable { mutableStateOf<String?>(null) }
    var focusPluginsOnReturn by rememberSaveable { mutableStateOf(false) }
    val hubServersRequester = remember { FocusRequester() }
    val serversRequester = remember { FocusRequester() }
    val serverRequester = remember { FocusRequester() }
    var returningToHub by remember { mutableStateOf(false) }

    BackHandler(enabled = serverPage != null) {
        serverPage = if (serverPage == SERVERS_PAGE) null else SERVERS_PAGE
        if (serverPage == null) returningToHub = true
    }

    LaunchedEffect(serverPage) {
        val requester = when (serverPage) {
            null -> hubServersRequester.takeIf { returningToHub }
            SERVERS_PAGE -> serversRequester
            else -> serverRequester
        } ?: return@LaunchedEffect
        returningToHub = false
        runCatching { requester.requestFocus() }
    }

    when (val page = serverPage) {
        null -> ContentDiscoveryHub(
            onNavigateToAddons = {
                focusPluginsOnReturn = false
                onNavigateToAddons()
            },
            onNavigateToPlugins = {
                focusPluginsOnReturn = true
                onNavigateToPlugins()
            },
            onNavigateToServers = { serverPage = SERVERS_PAGE },
            showPlugins = showPlugins,
            initialFocusRequester = initialFocusRequester,
            focusPluginsOnReturn = focusPluginsOnReturn && showPlugins,
            serversFocusRequester = hubServersRequester
        )
        SERVERS_PAGE -> MediaServersSettingsContent(
            initialFocusRequester = serversRequester,
            onOpenServer = { serverPage = it }
        )
        else -> MediaServerSettingsContent(
            connectionId = page,
            initialFocusRequester = serverRequester,
            onOpenServer = { serverPage = it },
            onBack = { serverPage = SERVERS_PAGE }
        )
    }
}

@Composable
private fun ContentDiscoveryHub(
    onNavigateToAddons: () -> Unit,
    onNavigateToPlugins: () -> Unit,
    onNavigateToServers: () -> Unit,
    showPlugins: Boolean,
    initialFocusRequester: FocusRequester?,
    focusPluginsOnReturn: Boolean,
    serversFocusRequester: FocusRequester,
    viewModel: DiscoverPreferenceViewModel = hiltViewModel()
) {
    val location by viewModel.location.collectAsStateWithLifecycle(initialValue = null)
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
    ) {
        SettingsDetailHeader(
            title = stringResource(R.string.settings_content_discovery),
            subtitle = stringResource(R.string.settings_content_discovery_subtitle)
        )
        SettingsGroupCard(modifier = Modifier.fillMaxWidth()) {
            SettingsActionRow(
                title = stringResource(R.string.addon_title),
                subtitle = stringResource(R.string.settings_content_discovery_addons_subtitle),
                onClick = onNavigateToAddons,
                leadingIcon = Icons.Default.Extension,
                modifier = if (initialFocusRequester != null && !focusPluginsOnReturn) {
                    Modifier.focusRequester(initialFocusRequester)
                } else {
                    Modifier
                }
            )
            SettingsActionRow(
                title = stringResource(R.string.settings_media_servers),
                subtitle = stringResource(R.string.settings_media_servers_subtitle),
                onClick = onNavigateToServers,
                leadingIcon = Icons.Default.Dns,
                modifier = Modifier.focusRequester(serversFocusRequester)
            )
            SettingsToggleRow(
                title = stringResource(R.string.kinno_discover_in_search),
                subtitle = stringResource(R.string.kinno_discover_in_search_hint),
                checked = location != null && location != DiscoverLocation.OFF,
                enabled = location != null,
                onToggle = { viewModel.setEnabled(location == DiscoverLocation.OFF) }
            )
            if (showPlugins) {
                SettingsActionRow(
                    title = stringResource(R.string.plugin_title),
                    subtitle = stringResource(R.string.settings_content_discovery_plugins_subtitle),
                    onClick = onNavigateToPlugins,
                    leadingIcon = Icons.Default.Power,
                    modifier = if (initialFocusRequester != null && focusPluginsOnReturn) {
                        Modifier.focusRequester(initialFocusRequester)
                    } else {
                        Modifier
                    }
                )
            }
        }
    }
}

private const val SERVERS_PAGE = "servers"

@HiltViewModel
internal class DiscoverPreferenceViewModel @Inject constructor(
    private val preferences: LayoutPreferenceDataStore
) : ViewModel() {
    val location = preferences.discoverLocation

    fun setEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setDiscoverLocation(if (enabled) DiscoverLocation.IN_SEARCH else DiscoverLocation.OFF)
        }
    }
}
