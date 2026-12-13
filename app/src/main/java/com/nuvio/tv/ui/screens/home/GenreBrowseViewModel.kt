package com.nuvio.tv.ui.screens.home

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.tmdb.TmdbApiKeyStore
import com.nuvio.tv.core.tmdb.TmdbEntityRailPageResult
import com.nuvio.tv.core.tmdb.TmdbGenreDiscovery
import com.nuvio.tv.data.local.TmdbSettingsDataStore
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import javax.inject.Inject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

data class GenreBrowseState(
    val genre: HomeGenre, val profileId: Int = 1, val configured: Boolean = false,
    val failed: Boolean = false,
    val row: CatalogRow = CatalogRow("kinno_genres", "TMDB", "", "genre_${genre.id}",
        genre.label, ContentType.MOVIE, items = emptyList(), isLoading = true),
)

internal class GenreBrowseController(
    private val scope: CoroutineScope, private val genre: HomeGenre,
    private val fetchPage: suspend (HomeGenre, String, Int) -> TmdbEntityRailPageResult,
) {
    private val mutableState = MutableStateFlow(GenreBrowseState(genre))
    val state = mutableState.asStateFlow()
    private var context: HomeGenreContext? = null
    private var generation = 0L
    private var nextPage = 1
    private var job: Job? = null

    fun configure(next: HomeGenreContext) {
        if (context == next) return
        generation++; job?.cancel(); context = next; nextPage = 1
        mutableState.value = GenreBrowseState(genre, next.profileId, configured = next.configured,
            row = mutableState.value.row.copy(items = emptyList(), hasMore = true, isLoading = false))
        if (!next.ready) mutableState.value = mutableState.value.copy(row = mutableState.value.row.copy(isLoading = true))
        else if (next.configured) request()
    }

    fun loadMore() { if (!mutableState.value.failed) request() }
    fun retry() { if (!mutableState.value.row.isLoading) request() }

    private fun request() {
        val captured = context ?: return
        val current = mutableState.value
        if (!captured.ready || !captured.configured || current.row.isLoading || !current.row.hasMore) return
        val token = generation
        mutableState.value = current.copy(failed = false, row = current.row.copy(isLoading = true))
        job = scope.launch {
            try {
                var page = nextPage
                var attempts = 0
                var items = mutableState.value.row.items
                val initialCount = items.size
                var more = true
                var failed = false
                do {
                    val result = fetchPage(genre, captured.language, page)
                    coroutineContext.ensureActive()
                    if (context != captured || token != generation) return@launch
                    items = (items + result.items).distinctBy { it.apiType to it.id }
                    failed = result.failed
                    more = result.hasMore || failed
                    if (!failed) page++
                    attempts++
                } while (!failed && more && items.size == initialCount && attempts < 3)
                nextPage = page
                mutableState.value = mutableState.value.copy(failed = failed,
                    row = mutableState.value.row.copy(items = items, hasMore = more, isLoading = false))
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                if (context == captured && token == generation) mutableState.value = mutableState.value.copy(
                    failed = true, row = mutableState.value.row.copy(isLoading = false))
            }
        }
    }
}

@HiltViewModel
class GenreBrowseViewModel @Inject constructor(
    discovery: TmdbGenreDiscovery, keys: TmdbApiKeyStore, settings: TmdbSettingsDataStore,
    profiles: ProfileManager, savedState: SavedStateHandle,
) : ViewModel() {
    private val genre = HOME_GENRES.firstOrNull { it.id == savedState.get<Int>("genreId") } ?: HOME_GENRES.first()
    private val controller = GenreBrowseController(viewModelScope, genre) { selected, language, page ->
        discovery.fetchPage(selected.movieGenreId, selected.tvGenreId, language, page)
    }
    val state = controller.state
    init {
        viewModelScope.launch {
            combine(profiles.activeProfileId, profiles.activeProfileReady, settings.settings, keys.state) { profile, ready, tmdb, key ->
                HomeGenreContext(profile, tmdb.language, key.revision, ready && key.isReady, key.isConfigured)
            }.collect(controller::configure)
        }
    }
    fun loadMore() = controller.loadMore()
    fun retry() = controller.retry()
}
