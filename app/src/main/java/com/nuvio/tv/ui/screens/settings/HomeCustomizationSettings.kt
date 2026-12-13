@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
package com.nuvio.tv.ui.screens.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.*
import com.nuvio.tv.R
import com.nuvio.tv.core.homecatalogs.HOME_CATALOGS
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.domain.model.HomeCustomizationPreferences
import com.nuvio.tv.domain.model.orderedKnownIds
import com.nuvio.tv.ui.screens.home.*
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.tvPointerActivation
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal enum class HomeCustomizationGroup { ROWS, NETWORKS, GENRES }
internal data class HomeCustomizationOption(val id: String, val title: String, val visible: Boolean)

internal fun homeCustomizationOptions(group: HomeCustomizationGroup, prefs: HomeCustomizationPreferences): List<HomeCustomizationOption> {
    return when (group) {
        HomeCustomizationGroup.ROWS -> {
            val labels = HOME_CATALOGS.associate { HOME_CURATED_PREFIX + it.id to it.title } +
                mapOf(HOME_NETWORK_ROW_KEY to "Networks", HOME_GENRE_ROW_KEY to "Genres")
            orderedKnownIds(prefs.sectionOrder, HOME_ADDED_SECTION_KEYS).map {
                HomeCustomizationOption(it, labels.getValue(it), it !in prefs.hiddenSections)
            }
        }
        HomeCustomizationGroup.NETWORKS -> orderedKnownIds(prefs.networkOrder, HOME_NETWORKS.map { it.id }).map { id ->
            HomeCustomizationOption(id.toString(), HOME_NETWORKS.first { it.id == id }.label, id !in prefs.hiddenNetworks)
        }
        HomeCustomizationGroup.GENRES -> orderedKnownIds(prefs.genreOrder, HOME_GENRES.map { it.id }).map { id ->
            HomeCustomizationOption(id.toString(), HOME_GENRES.first { it.id == id }.label, id !in prefs.hiddenGenres)
        }
    }
}

/** Null movement toggles visibility; movement changes only the requested group's order. */
internal fun changeHomeCustomization(prefs: HomeCustomizationPreferences, group: HomeCustomizationGroup,
    id: String, movement: Int?): HomeCustomizationPreferences {
    val items = homeCustomizationOptions(group, prefs)
    val index = items.indexOfFirst { it.id == id }
    if (index < 0) return prefs
    if (movement == null) {
        fun <T> Set<T>.toggled(value: T) = if (value in this) this - value else this + value
        return when (group) {
            HomeCustomizationGroup.ROWS -> prefs.copy(hiddenSections = prefs.hiddenSections.toggled(id))
            HomeCustomizationGroup.NETWORKS -> prefs.copy(hiddenNetworks = prefs.hiddenNetworks.toggled(id.toInt()))
            HomeCustomizationGroup.GENRES -> prefs.copy(hiddenGenres = prefs.hiddenGenres.toggled(id.toInt()))
        }
    }
    val destination = index + movement
    if (movement !in listOf(-1, 1) || destination !in items.indices) return prefs
    val order = items.map { it.id }.toMutableList().apply { add(destination, removeAt(index)) }
    return when (group) {
        HomeCustomizationGroup.ROWS -> prefs.copy(sectionOrder = order + prefs.sectionOrder.filterNot { it in HOME_ADDED_SECTION_KEYS })
        HomeCustomizationGroup.NETWORKS -> prefs.copy(networkOrder = order.map(String::toInt) + prefs.networkOrder.filterNot { id -> HOME_NETWORKS.any { it.id == id } })
        HomeCustomizationGroup.GENRES -> prefs.copy(genreOrder = order.map(String::toInt) + prefs.genreOrder.filterNot { id -> HOME_GENRES.any { it.id == id } })
    }
}

@HiltViewModel
class HomeCustomizationViewModel @Inject constructor(private val layout: LayoutPreferenceDataStore) : ViewModel() {
    val state = layout.homeCustomization.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    private val mutableError = MutableStateFlow(false)
    val error = mutableError.asStateFlow()
    internal fun change(profileId: Int, group: HomeCustomizationGroup, id: String, movement: Int?) =
        update(profileId) { changeHomeCustomization(it, group, id, movement) }
    fun reset(profileId: Int) = update(profileId) { HomeCustomizationPreferences() }
    private fun update(profileId: Int, transform: (HomeCustomizationPreferences) -> HomeCustomizationPreferences) {
        viewModelScope.launch {
            mutableError.value = false
            try { mutableError.value = !layout.updateHomeCustomization(profileId, transform) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { mutableError.value = true }
        }
    }
}

@Composable
internal fun HomeCustomizationSettingsContent(onBack: () -> Unit, viewModel: HomeCustomizationViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    BackHandler(onBack = onBack)
    state?.let { current ->
        key(current.profileId) {
            HomeCustomizationEditor(current.preferences, onBack,
                onChange = { group, id, movement -> viewModel.change(current.profileId, group, id, movement) },
                onReset = { viewModel.reset(current.profileId) }, error = error)
        }
    }
}

private data class CustomizationFocusTarget(val id: String, val control: String)

@Composable
internal fun HomeCustomizationEditor(preferences: HomeCustomizationPreferences, onBack: () -> Unit,
    onChange: (HomeCustomizationGroup, String, Int?) -> Unit, onReset: () -> Unit, error: Boolean = false) {
    var groupName by rememberSaveable { mutableStateOf(HomeCustomizationGroup.ROWS.name) }
    val group = HomeCustomizationGroup.valueOf(groupName)
    val options = remember(group, preferences) { homeCustomizationOptions(group, preferences) }
    val listState = rememberLazyListState()
    val backFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos { }; backFocus.requestFocus() }
    val requesters = remember(group) { mutableMapOf<String, FocusRequester>() }
    var pending by remember(group) { mutableStateOf<CustomizationFocusTarget?>(null) }
    // Wait for persisted ordering to change; never refocus while merely browsing controls.
    LaunchedEffect(group, options.map { it.id }) {
        pending?.let { target ->
            val index = options.indexOfFirst { it.id == target.id }
            if (index >= 0) {
                listState.scrollToItem(index)
                withFrameNanos { }
                val control = if ((target.control == "up" && index == 0) ||
                    (target.control == "down" && index == options.lastIndex)) "visibility" else target.control
                requesters["${target.id}:$control"]?.requestFocus()
            }
            pending = null
        }
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsDetailHeader(stringResource(R.string.home_customize_title), stringResource(R.string.home_customize_subtitle))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsChoiceChip(stringResource(R.string.livetv_back), false, onBack, Modifier.focusRequester(backFocus))
            HomeCustomizationGroup.entries.forEach { choice ->
                val label = stringResource(when (choice) {
                    HomeCustomizationGroup.ROWS -> R.string.home_customize_rows
                    HomeCustomizationGroup.NETWORKS -> R.string.home_customize_networks
                    HomeCustomizationGroup.GENRES -> R.string.home_customize_genres
                })
                SettingsChoiceChip(label, group == choice, { groupName = choice.name }, Modifier.testTag("home_customize_group_${choice.name}"))
            }
            SettingsChoiceChip(stringResource(R.string.home_customize_reset), false, onReset)
        }
        if (error) Text(stringResource(R.string.home_customize_save_failed), color = NuvioTheme.colors.Error)
        SettingsGroupCard(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize().testTag("home_customize_list"),
                verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
                itemsIndexed(options, key = { _, item -> item.id }) { index, item ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(item.title, Modifier.weight(1f), color = if (item.visible) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary,
                            style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, lineHeight = 22.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val controlContent: @Composable (String) -> Unit = { control ->
                            val requester = requesters.getOrPut("${item.id}:$control") { FocusRequester() }
                            val label = stringResource(when (control) {
                                "up" -> R.string.cd_move_up
                                "down" -> R.string.cd_move_down
                                else -> if (item.visible) R.string.home_customize_hide else R.string.home_customize_show
                            })
                            val enabled = when (control) { "up" -> index > 0; "down" -> index < options.lastIndex; else -> true }
                            val click = {
                                val movement = when (control) { "up" -> -1; "down" -> 1; else -> null }
                                if (movement != null) pending = CustomizationFocusTarget(item.id, control)
                                onChange(group, item.id, movement)
                            }
                            Button(onClick = click, enabled = enabled,
                                modifier = Modifier.width(if (control == "visibility") 84.dp else 48.dp).height(48.dp)
                                    .focusRequester(requester).testTag("home_customize_${item.id}_$control")
                                    .semantics { contentDescription = "$label: ${item.title}" }
                                    .tvPointerActivation(enabled = enabled, onClick = click),
                                contentPadding = PaddingValues(0.dp),
                                colors = ButtonDefaults.colors(containerColor = Color.Transparent,
                                    focusedContainerColor = NuvioTheme.colors.TextPrimary.copy(alpha = .09f),
                                    disabledContainerColor = Color.Transparent,
                                    contentColor = NuvioTheme.colors.TextPrimary,
                                    focusedContentColor = NuvioTheme.colors.TextPrimary,
                                    disabledContentColor = NuvioTheme.colors.TextSecondary.copy(alpha = .35f)),
                                scale = ButtonDefaults.scale(focusedScale = 1f, pressedScale = 1f),
                                shape = ButtonDefaults.shape(RoundedCornerShape(24.dp)),
                                border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(1.25.dp,
                                    NuvioTheme.colors.FocusRing), shape = RoundedCornerShape(24.dp)))) {
                                // TV Material's internal Row wraps its child; own the full fixed cell.
                                Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) {
                                    if (control == "visibility") Text(label,
                                        modifier = Modifier.testTag("home_customize_${item.id}_visibility_label"),
                                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp, lineHeight = 20.sp,
                                            fontWeight = FontWeight.Medium, platformStyle = PlatformTextStyle(includeFontPadding = false)))
                                    else Icon(if (control == "up") Icons.Default.ArrowUpward else Icons.Default.ArrowDownward,
                                        contentDescription = null, modifier = Modifier.size(20.dp).testTag("home_customize_${item.id}_${control}_glyph"))
                                }
                            }
                        }
                        Box(Modifier.width(96.dp).height(48.dp)) {
                            Box(Modifier.fillMaxSize().padding(vertical = 4.dp).settingsControlSurface(20.dp))
                            Box(Modifier.width(.75.dp).height(18.dp).align(Alignment.Center)
                                .background(NuvioTheme.colors.TextSecondary.copy(alpha = .2f)))
                            Row { controlContent("up"); controlContent("down") }
                        }
                        Box(Modifier.width(84.dp).height(48.dp)) {
                            Box(Modifier.fillMaxSize().padding(vertical = 4.dp).settingsControlSurface(20.dp))
                            controlContent("visibility")
                        }
                    }
                }
            }
        }
    }
}
