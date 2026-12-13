package com.nuvio.tv.data.floppy

import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.tracking.TrackingCapability
import com.nuvio.tv.core.tracking.TrackingHistoryItem
import com.nuvio.tv.core.tracking.TrackingHistoryWriter
import com.nuvio.tv.core.tracking.TrackingMediaKind
import com.nuvio.tv.core.tracking.TrackingMediaReference
import com.nuvio.tv.core.tracking.TrackingMutationResult
import com.nuvio.tv.core.tracking.TrackingProvider
import com.nuvio.tv.core.tracking.TrackingProviderDescriptor
import com.nuvio.tv.core.tracking.TrackingProviderId
import com.nuvio.tv.core.tracking.TrackingScrobbleAction
import com.nuvio.tv.core.tracking.TrackingScrobbleEvent
import com.nuvio.tv.core.tracking.TrackingScrobbler
import com.nuvio.tv.core.tracking.TrackingSeekScrobblePolicy
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

@Singleton
class FloppyTrackingProvider @Inject constructor(
    store: FloppyAuthStore,
    profiles: ProfileManager,
    override val scrobbler: FloppyTrackingScrobbler
) : TrackingProvider {
    override val descriptor = TrackingProviderDescriptor(
        TrackingProviderId.FLOPPY,
        "Floppy",
        setOf(TrackingCapability.AUTHENTICATION, TrackingCapability.SCROBBLE, TrackingCapability.WATCHED_WRITE)
    )

    override val isAuthenticated: StateFlow<Boolean> = combine(
        store.state, profiles.activeProfileId, profiles.activeProfileReady
    ) { state, profileId, ready -> floppyAccountIsActive(state, profileId, ready) }
        .stateIn(
            CoroutineScope(SupervisorJob() + Dispatchers.IO), SharingStarted.Eagerly,
            floppyAccountIsActive(store.state.value, profiles.activeProfileId.value, profiles.activeProfileReady.value)
        )
}

@Singleton
class FloppyTrackingScrobbler internal constructor(
    private val store: FloppyAuthStore,
    private val api: FloppyApiClient,
    private val ledger: FloppyPlayLedger,
    private val activeProfileId: StateFlow<Int>? = null,
    private val profileReady: StateFlow<Boolean>? = null
) : TrackingScrobbler {
    @Inject
    constructor(store: FloppyAuthStore, api: FloppyApiClient, ledger: FloppyPlayLedger, profiles: ProfileManager) :
        this(store, api, ledger, profiles.activeProfileId, profiles.activeProfileReady)

    override val providerId = TrackingProviderId.FLOPPY
    override val seekScrobblePolicy = TrackingSeekScrobblePolicy.STOP_AND_RESTART
    override val stopsWhenLeftPaused = true

    override suspend fun scrobble(action: TrackingScrobbleAction, event: TrackingScrobbleEvent) {
        val state = store.state.value
        if (event.profileId != null && event.profileId != state.scope.profileId) return
        if (!floppyAccountIsActive(state, activeProfileId?.value ?: state.scope.profileId, profileReady?.value ?: true)) return
        val body = floppyScrobbleBody(action, event) ?: return
        val scope = state.scope
        api.scrobble(scope, body)
        if (action == TrackingScrobbleAction.STOP && event.progressPercent >= FLOPPY_COMPLETED_PERCENT) {
            store.withCurrentScope(scope) {
                event.media.filmTmdbId()?.let { ledger.record(scope.profileId, it, System.currentTimeMillis()) }
            }
        }
    }
}

@Singleton
class FloppyTrackingHistoryWriter internal constructor(
    private val store: FloppyAuthStore,
    private val api: FloppyApiClient,
    private val ledger: FloppyPlayLedger,
    private val activeProfileId: StateFlow<Int>? = null,
    private val profileReady: StateFlow<Boolean>? = null
) : TrackingHistoryWriter {
    @Inject
    constructor(store: FloppyAuthStore, api: FloppyApiClient, ledger: FloppyPlayLedger, profiles: ProfileManager) :
        this(store, api, ledger, profiles.activeProfileId, profiles.activeProfileReady)

    override val providerId = TrackingProviderId.FLOPPY

    override val isConnected: Flow<Boolean> = combine(
        store.state,
        activeProfileId ?: store.state.map { it.scope.profileId },
        profileReady ?: flowOf(true)
    ) { state, profileId, ready -> floppyAccountIsActive(state, profileId, ready) }.distinctUntilChanged()

    private fun activeScope(profileId: Int): FloppyAuthScope? {
        val state = store.state.value
        return state.scope.takeIf {
            it.profileId == profileId && floppyAccountIsActive(
                state, activeProfileId?.value ?: profileId, profileReady?.value ?: true
            )
        }
    }

    override suspend fun addToHistory(profileId: Int, items: Collection<TrackingHistoryItem>): TrackingMutationResult {
        val scope = activeScope(profileId) ?: return TrackingMutationResult(0)
        val marks = items.filterNot(TrackingHistoryItem::isWholeSeriesMark).map { it to floppyManualMarkBody(it) }
        var notFound = 0
        sendEach(marks) { (item, body) ->
            if (body == null) {
                notFound++
                return@sendEach
            }
            try {
                retryingOnce { api.scrobble(scope, body) }
                store.withCurrentScope(scope) {
                    item.media.filmTmdbId()?.let {
                        ledger.record(scope.profileId, it, item.watchedAtEpochMs ?: System.currentTimeMillis())
                    }
                }
            } catch (error: FloppyApiException) {
                if (error.status != 404) throw error
                notFound++
            }
        }
        return TrackingMutationResult(attemptedCount = marks.size, notFoundCount = notFound)
    }

    /** Floppy retracts each title itself. A server too old for that gets the plays this box added to a film taken back; its episodes stay. */
    override suspend fun removeFromHistory(
        profileId: Int,
        items: Collection<TrackingMediaReference>
    ): TrackingMutationResult {
        val scope = activeScope(profileId) ?: return TrackingMutationResult(0)
        var attempted = 0
        var notFound = 0
        var oldServer = false
        sendEach(items.filterNot { TrackingHistoryItem(it).isWholeSeriesMark }.distinct()) { media ->
            when (if (oldServer) UnwatchAnswer.OLD_SERVER else sendUnwatch(scope, media)) {
                UnwatchAnswer.RETRACTED -> {
                    attempted++
                    store.withCurrentScope(scope) { media.filmTmdbId()?.let { ledger.forget(profileId, it) } }
                }
                UnwatchAnswer.NOT_FOUND -> {
                    attempted++
                    notFound++
                }
                UnwatchAnswer.OLD_SERVER -> {
                    oldServer = true
                    if (media.filmTmdbId()?.let { takeBackPlaysMadeHere(scope, it) } == true) attempted++
                }
            }
        }
        return TrackingMutationResult(attemptedCount = attempted, notFoundCount = notFound)
    }

    private suspend fun sendUnwatch(scope: FloppyAuthScope, media: TrackingMediaReference): UnwatchAnswer {
        val body = floppyUnwatchBody(media) ?: return UnwatchAnswer.NOT_FOUND
        return try {
            if (retryingOnce { api.unwatch(scope, body) }) UnwatchAnswer.RETRACTED else UnwatchAnswer.OLD_SERVER
        } catch (error: FloppyApiException) {
            if (error.status != 404) throw error
            UnwatchAnswer.NOT_FOUND
        }
    }

    private suspend fun takeBackPlaysMadeHere(scope: FloppyAuthScope, tmdb: Long): Boolean {
        val stamps = ledger.stamps(scope.profileId, tmdb)
        if (stamps.isEmpty()) return false
        floppyPlaysMadeHere(api.filmPlays(scope, tmdb), stamps).forEach { play ->
            api.deleteFilmPlay(scope, tmdb, play.id)
        }
        store.withCurrentScope(scope) { ledger.forget(scope.profileId, tmdb) }
        return true
    }

    /** One title failing doesn't cost the rest of a season; a server that keeps failing ends the batch. */
    private suspend fun <T> sendEach(items: List<T>, send: suspend (T) -> Unit) {
        var firstFailure: FloppyApiException? = null
        var failuresInARow = 0
        for (item in items) {
            try {
                send(item)
                failuresInARow = 0
            } catch (error: FloppyApiException) {
                firstFailure = firstFailure ?: error
                if (++failuresInARow == MAX_FAILURES_IN_A_ROW) break
            }
        }
        firstFailure?.let { throw it }
    }

    /** Safe to repeat: the body keeps its client_event_id, so Floppy answers a retry from the first result. */
    private suspend fun <T> retryingOnce(send: suspend () -> T): T = try {
        send()
    } catch (error: FloppyApiException) {
        if (error.status != 0 && error.status != 429 && error.status !in 500..599) throw error
        delay(RETRY_DELAY_MS)
        send()
    }

    private enum class UnwatchAnswer { RETRACTED, NOT_FOUND, OLD_SERVER }

    private companion object {
        const val MAX_FAILURES_IN_A_ROW = 3
        const val RETRY_DELAY_MS = 1_000L
    }
}

private fun TrackingMediaReference.filmTmdbId(): Long? =
    ids.tmdb?.takeIf { it > 0L && kind == TrackingMediaKind.MOVIE }

internal fun floppyAccountIsActive(state: FloppyAuthState, profileId: Int, profileReady: Boolean): Boolean =
    profileReady && state.isAuthenticated && state.scope.profileId == profileId
