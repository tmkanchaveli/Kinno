@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.sports

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import com.nuvio.tv.R
import com.nuvio.tv.core.sports.*
import com.nuvio.tv.ui.screens.account.InputField
import com.nuvio.tv.ui.theme.KinnoMaterialBackground
import com.nuvio.tv.ui.theme.NuvioTheme

@Composable
internal fun SportsHubSearch(
    search: SportsSearchState,
    focus: SportsHubFocusState,
    scroll: LazyListState,
    entry: FocusRequester,
    onQuery: (String) -> Unit,
    onEntity: (SportsEntity) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    country: SportsEntity? = null,
    onClearCountry: () -> Unit = {},
    queryDraft: String? = null,
) {
    var highlighted by remember { mutableStateOf<SportsEntity?>(null) }
    val visibleEntities = search.countries + search.competitions + search.teams
    val preview = highlighted?.takeIf { old -> visibleEntities.any { it.key == old.key } }
    Column(modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            SportsHubAction(stringResource(R.string.sports_hub_back), onBack, icon = Icons.AutoMirrored.Outlined.ArrowBack,
                modifier = Modifier.testTag("sports_search_back").sportsHubFocus(focus, "search:back"))
            InputField(queryDraft ?: search.query, onQuery, stringResource(R.string.sports_hub_search_hint),
                modifier = Modifier.weight(1f).focusRequester(entry).testTag("sports_search_input")
                    .sportsHubFocus(focus, "search:input"))
        }
        country?.let {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(it.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                SportsHubAction(stringResource(R.string.sports_hub_all_countries), onClearCountry)
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val split = maxWidth >= 720.dp
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                LazyColumn(Modifier.weight(if (split) 0.62f else 1f).fillMaxHeight().testTag("sports_search_results"),
                    state = scroll, contentPadding = PaddingValues(2.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item(key = "coverage") {
                        Text(stringResource(R.string.sports_hub_search_scope), style = MaterialTheme.typography.bodySmall,
                            color = NuvioTheme.colors.TextSecondary, modifier = Modifier.padding(bottom = 12.dp))
                    }
                    val groups = listOf(
                        R.string.sports_hub_countries to search.countries,
                        R.string.sports_hub_competitions to search.competitions,
                        R.string.sports_hub_teams to search.teams,
                    )
                    groups.forEach { (title, entities) ->
                        if (entities.isNotEmpty()) {
                            item(key = "group:$title") {
                                Text(stringResource(title), style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                            }
                            items(entities, key = { it.key.storageKey }, contentType = { "entity" }) { entity ->
                                SportsHubCard(entity.name, { onEntity(entity) },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 76.dp)
                                        .testTag("sports_search_${entity.key.storageKey}")
                                        .sportsHubFocus(focus, "search:${entity.key.storageKey}"),
                                    onFocused = { highlighted = entity }) {
                                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                        SportsHubEmblem(entity.logoUrl, entity.name, entity.sport, 42.dp)
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(entity.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            val context = listOfNotNull(entity.countryName, entity.sport.hubDisplayName()).distinct().joinToString(" · ")
                                            Text(context, style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary,
                                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        Icon(Icons.Outlined.ChevronRight, contentDescription = null, modifier = Modifier.size(20.dp))
                                    }
                                }
                            }
                        }
                    }
                    if (search.loading) item(key = "loading") {
                        SportsHubNotice(stringResource(R.string.sports_hub_results_loading))
                    }
                    if (search.error != null) item(key = "error") {
                        SportsHubNotice(stringResource(R.string.sports_hub_unavailable)) {
                            SportsHubAction(stringResource(R.string.sports_hub_retry), {
                                country?.let(onEntity) ?: onQuery(queryDraft ?: search.query)
                            })
                        }
                    }
                    if (!search.loading && search.error == null &&
                        search.countries.isEmpty() && search.competitions.isEmpty() && search.teams.isEmpty()) item(key = "empty") {
                        SportsHubNotice(stringResource(if (search.query.isBlank()) R.string.sports_hub_search_start else R.string.sports_hub_search_empty),
                            stringResource(R.string.sports_hub_search_scope))
                    }
                }
                if (split) Box(Modifier.weight(0.38f).fillMaxHeight()) {
                    KinnoMaterialBackground(Modifier.matchParentSize(), cornerRadius = 20.dp)
                    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        preview?.let { entity ->
                            SportsHubEmblem(entity.logoUrl, entity.name, entity.sport, 96.dp)
                            Text(entity.name, style = MaterialTheme.typography.headlineSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            entity.countryName?.let { Text(it, color = NuvioTheme.colors.TextSecondary, style = MaterialTheme.typography.bodyMedium) }
                        }
                        Text(stringResource(R.string.sports_hub_search_preview), style = MaterialTheme.typography.bodyMedium,
                            color = NuvioTheme.colors.TextSecondary)
                    }
                }
            }
        }
    }
}
