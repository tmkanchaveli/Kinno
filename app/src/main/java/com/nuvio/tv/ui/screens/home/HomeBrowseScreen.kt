package com.nuvio.tv.ui.screens.home

import androidx.compose.runtime.Composable
import androidx.hilt.navigation.compose.hiltViewModel

@Composable
fun HomeScreen(
    viewModel: HomeViewModel = hiltViewModel(),
    onNavigateToDetail: (String, String, String) -> Unit,
    onContinueWatchingClick: (ContinueWatchingItem) -> Unit = { item ->
        onNavigateToDetail(
            when (item) {
                is ContinueWatchingItem.InProgress -> item.progress.contentId
                is ContinueWatchingItem.NextUp -> item.info.contentId
            },
            when (item) {
                is ContinueWatchingItem.InProgress -> item.progress.contentType
                is ContinueWatchingItem.NextUp -> item.info.contentType
            }, "")
    },
    onContinueWatchingStartFromBeginning: (ContinueWatchingItem) -> Unit = onContinueWatchingClick,
    onContinueWatchingPlayManually: (ContinueWatchingItem) -> Unit = onContinueWatchingClick,
    onNavigateToCatalogSeeAll: (String, String, String, String) -> Unit = { _, _, _, _ -> },
    onNavigateToFolderDetail: (String, String) -> Unit = { _, _ -> },
    onNavigateToNetwork: (HomeNetwork) -> Unit = {},
    onNavigateToGenre: (HomeGenre) -> Unit = {},
    onNavigateToTmdbSettings: () -> Unit = {},
    onNavigateToLibrary: (() -> Unit)? = null,
    onOpenAddons: () -> Unit,
    onOpenLayout: () -> Unit,
) {
    // Home is always the complete catalog. Do not restore the retired category selection.
    // Inherit the shell's measured viewport, artwork inset and direct content focus target.
    HomeScreenContent(viewModel, HomeCategory.ALL, onNavigateToDetail, onContinueWatchingClick,
        onContinueWatchingStartFromBeginning, onContinueWatchingPlayManually,
        onNavigateToCatalogSeeAll, onNavigateToFolderDetail,
        onNavigateToNetwork, onNavigateToGenre, onNavigateToTmdbSettings, onNavigateToLibrary,
        onOpenAddons, onOpenLayout)
}
