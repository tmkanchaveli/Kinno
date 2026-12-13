package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.core.tmdb.TmdbEntityRailPageResult
import com.nuvio.tv.core.tmdb.isReleasedNetworkDate
import com.nuvio.tv.domain.model.MetaPreview
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/** Keep weekly rank first, then fill a sparse shelf from the same network's popular shows. */
internal suspend fun fetchHomeNetworkShows(
    networkId: Int,
    language: String,
    onProgress: (List<MetaPreview>) -> Unit,
    fetchWeekly: suspend (Int, String, (List<MetaPreview>) -> Unit) -> TmdbEntityRailPageResult,
    fetchPopular: suspend (Int, String) -> TmdbEntityRailPageResult,
    today: String = LocalDate.now().toString(),
): TmdbEntityRailPageResult {
    val weekly = fetchWeekly(networkId, language) { items ->
        onProgress(items.filter { isReleasedNetworkDate(it.released, today) }.distinctBy { it.type to it.id }.take(20))
    }
    coroutineContext.ensureActive()
    val items = weekly.items.filter { isReleasedNetworkDate(it.released, today) }.distinctBy { it.type to it.id }.take(20)
    val verified = weekly.copy(items = items)
    if (weekly.failed || items.size >= 20) return verified
    // Retain usable weekly posters while this one selected-network request is pending.
    onProgress(items)
    return try {
        val popular = fetchPopular(networkId, language)
        coroutineContext.ensureActive()
        if (popular.failed) verified.copy(failed = true)
        else popular.copy(items = (items + popular.items.filter { isReleasedNetworkDate(it.released, today) })
            .distinctBy { it.type to it.id }.take(20))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        verified.copy(failed = true)
    }
}
