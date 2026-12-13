package com.nuvio.tv.core.tmdb

import android.content.Context
import com.nuvio.tv.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Deliberately contains no credential or credential-derived identifier. */
data class TmdbApiKeyState(
    val isConfigured: Boolean = false,
    val hasUserKey: Boolean = false,
    val revision: Long = 0,
    val isReady: Boolean = false,
    val storageError: Boolean = false
)

internal interface TmdbApiKeyPersistence {
    fun read(): String?
    fun write(value: String?)
}

internal class TmdbApiKeySnapshot(internal val key: String, val revision: Long) {
    override fun toString(): String = "TmdbApiKeySnapshot(revision=$revision)"
}

/** Device-local application credential. Profiles never synchronize or export this value. */
@Singleton
class TmdbApiKeyStore internal constructor(
    private val persistence: TmdbApiKeyPersistence,
    configuredFallback: String = ""
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        AndroidTmdbApiKeyPersistence(context), BuildConfig.TMDB_API_KEY
    ) {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { ensureLoaded() }
    }

    private val lock = Any()
    private val fallback = configuredFallback.trim().takeIf(::validKey).orEmpty()
    private var loaded = false
    private var userKey: String? = null
    private var unreadable = false
    private var revision = 0L
    private val activeRequests = mutableSetOf<Job>()
    private val invalidationListeners = CopyOnWriteArrayList<() -> Unit>()
    private val requestRevision = ThreadLocal<Long?>()
    private val mutableState = MutableStateFlow(TmdbApiKeyState())
    val state: StateFlow<TmdbApiKeyState> = mutableState.asStateFlow()

    suspend fun ensureLoaded() = withContext(Dispatchers.IO) { loadIfNeeded() }

    private fun loadIfNeeded() = synchronized(lock) {
        if (loaded) return@synchronized
        try {
            userKey = persistence.read()?.also { if (!validKey(it)) throw IOException() }
        } catch (_: Exception) {
            // Preserve unreadable ciphertext for a deliberate replace/clear; never silently fall back.
            unreadable = true
        }
        loaded = true
        publishState()
    }

    suspend fun saveKey(raw: String) = withContext(Dispatchers.IO) {
        val normalized = raw.trim()
        require(validKey(normalized)) { "Enter a valid 32-character TMDB v3 API key" }
        changeKey(normalized)
    }

    suspend fun clearKey() = withContext(Dispatchers.IO) { changeKey(null) }

    private fun changeKey(value: String?) {
        loadIfNeeded()
        synchronized(lock) {
            if (!unreadable && userKey == value) return
            try {
                persistence.write(value)
            } catch (_: Exception) {
                throw IOException(if (value == null) "Unable to clear TMDB API key" else "Unable to save TMDB API key")
            }
            userKey = value
            unreadable = false
            revision++
            activeRequests.toList().forEach { it.cancel(CancellationException("TMDB configuration changed")) }
            activeRequests.clear()
            invalidationListeners.forEach { listener -> runCatching { listener() } }
            publishState()
        }
    }

    private fun effectiveKey(): String = if (unreadable) "" else userKey ?: fallback

    private fun publishState() {
        mutableState.value = TmdbApiKeyState(
            isConfigured = effectiveKey().isNotEmpty(),
            hasUserKey = userKey != null,
            revision = revision,
            isReady = loaded,
            storageError = unreadable
        )
    }

    internal fun snapshot(): TmdbApiKeySnapshot {
        loadIfNeeded()
        return synchronized(lock) { TmdbApiKeySnapshot(effectiveKey(), revision) }
    }

    internal fun isCurrent(snapshot: TmdbApiKeySnapshot): Boolean = synchronized(lock) {
        snapshot.revision == revision
    }

    internal fun addInvalidationListener(listener: () -> Unit) {
        invalidationListeners += listener
    }

    /** Old tasks can only populate their old cache namespace, even if they swallow cancellation. */
    internal fun cacheKey(value: String): String =
        "${requestRevision.get() ?: synchronized(lock) { revision }}:$value"

    suspend fun <T> withConfiguration(block: suspend () -> T): T = coroutineScope {
        ensureLoaded()
        val job = currentCoroutineContext().job
        val capturedRevision = synchronized(lock) {
            activeRequests += job
            revision
        }
        try {
            val result = withContext(requestRevision.asContextElement(capturedRevision)) { block() }
            currentCoroutineContext().ensureActive()
            synchronized(lock) {
                if (capturedRevision != revision) throw CancellationException("TMDB configuration changed")
            }
            result
        } finally {
            synchronized(lock) { activeRequests -= job }
        }
    }

    private companion object {
        fun validKey(value: String): Boolean = value.length == 32 && value.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    }
}

/** A nullable store exists only for existing service unit-test constructors without Android DI. */
internal suspend fun <T> withTmdbConfiguration(
    store: TmdbApiKeyStore?,
    dispatcher: CoroutineDispatcher,
    block: suspend CoroutineScope.() -> T
): T = if (store == null) withContext(dispatcher, block)
else store.withConfiguration { withContext(dispatcher, block) }

internal fun TmdbApiKeyStore?.tmdbCacheKey(value: String): String = this?.cacheKey(value) ?: value
