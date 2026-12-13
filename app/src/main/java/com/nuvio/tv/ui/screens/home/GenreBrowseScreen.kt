package com.nuvio.tv.ui.screens.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.request.ImageRequest
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.ui.components.CatalogBackdropArtwork
import com.nuvio.tv.ui.components.MutedCatalogBackdrop
import com.nuvio.tv.ui.screens.CatalogSeeAllScreen
import com.nuvio.tv.ui.screens.ExternalCatalogBinding
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.KinnoTvButton
import com.nuvio.tv.ui.util.tvPointerActivation

internal fun genreBackdropUrl(items: List<MetaPreview>): String? =
    items.firstNotNullOfOrNull { item ->
        item.background?.takeIf { it.isNotBlank() } ?: item.landscapePoster?.takeIf { it.isNotBlank() }
    }

/** Same catalog grid, poster options and typed focus restoration as existing View all routes. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun GenreBrowseScreen(
    onBackPress: () -> Unit,
    onNavigateToDetail: (String, String, String) -> Unit,
    onOpenTmdbSettings: () -> Unit,
    viewModel: GenreBrowseViewModel = hiltViewModel(),
    homeViewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    BackHandler(onBack = onBackPress)
    key(state.profileId, state.genre.id) {
        val colors = NuvioTheme.colors
        val ground = colors.Background
        val url = remember(state.row.items, colors.amoledMode) {
            if (colors.amoledMode) null else genreBackdropUrl(state.row.items)
        }
        var painter by remember(url) { mutableStateOf<Painter?>(null) }
        val backdrop = remember(url, painter) { url?.let { CatalogBackdropArtwork(it, painter) } }
        Box(Modifier.fillMaxSize().background(ground)) {
            if (url != null) {
                val context = LocalContext.current
                val request = remember(context, url) { ImageRequest.Builder(context).data(url).build() }
                MutedCatalogBackdrop(request, Modifier.matchParentSize().drawWithCache {
                    val height = minOf(size.height, 100.dp.toPx())
                    val shade = Brush.verticalGradient(
                        listOf(ground.copy(alpha = 0.48f), ground.copy(alpha = 0f)),
                        endY = height.coerceAtLeast(1f),
                    )
                    val header = Size(size.width, height)
                    onDrawWithContent {
                        drawContent()
                        drawRect(shade, size = header)
                    }
                }, onSuccess = { painter = it.painter })
            }
            Column(Modifier.fillMaxSize()) {
                val needsSetup = !state.configured && !state.row.isLoading
                val sparse = state.row.items.isEmpty() && !state.row.isLoading && state.row.hasMore
                if (needsSetup || state.failed || sparse) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 48.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(if (needsSetup) R.string.home_networks_setup else if (state.failed)
                            R.string.home_genres_error else R.string.home_genres_empty),
                            style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextSecondary,
                            modifier = Modifier.weight(1f))
                        val action = if (needsSetup) onOpenTmdbSettings else viewModel::retry
                        KinnoTvButton(onClick = action, modifier = Modifier.heightIn(min = 48.dp).tvPointerActivation(onClick = action)) {
                            Text(stringResource(if (needsSetup) R.string.home_networks_settings else R.string.home_networks_retry))
                        }
                    }
                }
                CatalogSeeAllScreen(catalogId = state.row.catalogId, addonId = state.row.addonId,
                    type = state.row.apiType, externalCatalog = ExternalCatalogBinding(state.row, viewModel::loadMore, backdrop),
                    viewModel = homeViewModel, onNavigateToDetail = onNavigateToDetail, onBackPress = onBackPress)
            }
        }
    }
}
