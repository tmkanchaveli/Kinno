package com.nuvio.tv.ui.screens.detail

import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.nuvio.tv.domain.model.MetaCastMember
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Optional credits may arrive after the base title. Never leave remote entry blocked forever. */
@Composable
internal fun ObserveCastReturnAvailability(
    personId: Int?, restoreToken: Int, credits: List<MetaCastMember>, active: Boolean,
    timeoutMillis: Long = 1_500L, onMissingTarget: () -> Unit,
) {
    val latestCredits by rememberUpdatedState(credits)
    val latestMissing by rememberUpdatedState(onMissingTarget)
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val targetPresent = credits.any { it.tmdbId == personId && personId != null }
    LaunchedEffect(personId, restoreToken, active, lifecycleState, targetPresent, timeoutMillis) {
        if (personId == null || restoreToken <= 0 || !active || lifecycleState != Lifecycle.State.RESUMED) return@LaunchedEffect
        val found = withTimeoutOrNull(timeoutMillis) {
            snapshotFlow { latestCredits.any { it.tmdbId == personId } }.first { it }
        }
        if (found == null) latestMissing()
    }
}
