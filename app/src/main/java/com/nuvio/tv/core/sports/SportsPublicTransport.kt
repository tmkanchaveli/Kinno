package com.nuvio.tv.core.sports

import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.ArrayDeque
import java.util.LinkedHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class SportsPublicResponse(
    val body: String,
    val fetchedAtMillis: Long,
    val stale: Boolean = false,
)

/** Deliberately contains no request URL, provider body, or underlying exception message. */
class SportsDataUnavailableException internal constructor(internal val mayUseStale: Boolean = true) :
    IOException("Sports data is temporarily unavailable")

internal data class SportsTransportLimits(
    val bodyBytes: Long = 2L * 1024 * 1024,
    val cacheBytes: Long = 8L * 1024 * 1024,
    val cacheEntries: Int = 48,
    val simultaneousRequests: Int = 2,
    val requestsPerWindow: Int = 30,
    val interactiveReservedRequests: Int = 4,
    val windowMillis: Long = 60_000L,
    val staleMillis: Long = 24 * 60 * 60_000L,
)

/**
 * Bounded public sports data only. Private follows and IPTV state never enter this cache.
 * A caller owns its request lifetime; no background scope survives an inactive Sports page.
 */
@Singleton
class SportsPublicTransport internal constructor(
    private val calls: Call.Factory,
    private val wallTimeMillis: () -> Long,
    private val elapsedTimeMillis: () -> Long,
    private val limits: SportsTransportLimits = SportsTransportLimits(),
) {
    init {
        require(limits.requestsPerWindow > 0 && limits.windowMillis > 0)
        require(limits.interactiveReservedRequests in 0 until limits.requestsPerWindow)
    }

    @Inject constructor(client: OkHttpClient) : this(
        client.newBuilder()
            .followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build(),
        System::currentTimeMillis,
        { System.nanoTime() / 1_000_000L },
    )

    private data class Stored(val response: SportsPublicResponse, val bytes: Long)
    private data class Reply(val code: Int, val body: String?, val bytes: Long, val retryAfter: String?)
    private data class Claim(val flight: CompletableDeferred<SportsPublicResponse>, val owns: Boolean)

    private val mutex = Mutex()
    private val permits = Semaphore(limits.simultaneousRequests)
    private val cache = LinkedHashMap<String, Stored>(16, .75f, true)
    private val flights = mutableMapOf<String, CompletableDeferred<SportsPublicResponse>>()
    private val requestTimes = ArrayDeque<Long>()
    private val backgroundRequestTimes = ArrayDeque<Long>()
    private var retainedBytes = 0L
    private var retryAfterElapsed = Long.MIN_VALUE

    suspend fun get(url: String, maxAgeMillis: Long, force: Boolean = false): SportsPublicResponse =
        get(url, maxAgeMillis, force, interactive = false)

    /** Explicit detail actions may use four slots reserved from Kinno's own background budget. */
    suspend fun getInteractive(url: String, maxAgeMillis: Long, force: Boolean = false): SportsPublicResponse =
        get(url, maxAgeMillis, force, interactive = true)

    private suspend fun get(url: String, maxAgeMillis: Long, force: Boolean, interactive: Boolean): SportsPublicResponse {
        require(maxAgeMillis >= 0)
        val parsed = publicUrl(url)
        val key = parsed.toString()
        currentCoroutineContext().ensureActive()
        val claim = mutex.withLock {
            val cached = cache[key]?.response
            if (!force && cached != null && fresh(cached, maxAgeMillis)) return cached
            val existing = flights[key]
            if (existing != null) Claim(existing, false)
            else {
                // Bound queued distinct keys as well as actual network concurrency.
                if (flights.size >= 64) throw SportsDataUnavailableException()
                val pending = CompletableDeferred<SportsPublicResponse>()
                flights[key] = pending
                Claim(pending, true)
            }
        }
        if (!claim.owns) return claim.flight.await()
        try {
            val value = try {
                val reply = dispatch(parsed, interactive)
                currentCoroutineContext().ensureActive()
                if (reply.code == 429) {
                    val cooldown = retryAfterMillis(reply.retryAfter, wallTimeMillis())
                    mutex.withLock {
                        retryAfterElapsed = maxOf(retryAfterElapsed, elapsedTimeMillis() + cooldown)
                    }
                }
                if (reply.code !in 200..299 || reply.body == null) {
                    throw SportsDataUnavailableException(reply.code == 408 || reply.code == 429 || reply.code >= 500)
                }
                val response = SportsPublicResponse(reply.body, wallTimeMillis())
                mutex.withLock { remember(key, Stored(response, reply.bytes)) }
                response
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: SportsDataUnavailableException) {
                currentCoroutineContext().ensureActive()
                mutex.withLock {
                    cache[key]?.response?.takeIf { failure.mayUseStale && fresh(it, limits.staleMillis) }
                        ?.copy(stale = true) ?: throw failure
                }
            }
            claim.flight.complete(value)
            return value
        } catch (failure: Throwable) {
            claim.flight.completeExceptionally(failure)
            throw failure
        } finally {
            // Cancellation-safe cleanup owns no IO and must remove the local claim too.
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                mutex.withLock { if (flights[key] === claim.flight) flights.remove(key) }
            }
        }
    }

    private fun fresh(value: SportsPublicResponse, maximumAge: Long): Boolean {
        val now = wallTimeMillis()
        if (now < value.fetchedAtMillis) return false
        val age = now - value.fetchedAtMillis
        return age >= 0 && age < maximumAge
    }

    private fun remember(key: String, stored: Stored) {
        cache.remove(key)?.let { retainedBytes -= it.bytes }
        if (stored.bytes > limits.cacheBytes) return
        cache[key] = stored
        retainedBytes += stored.bytes
        while (cache.size > limits.cacheEntries || retainedBytes > limits.cacheBytes) {
            val iterator = cache.entries.iterator()
            if (!iterator.hasNext()) break
            retainedBytes -= iterator.next().value.bytes
            iterator.remove()
        }
    }

    private suspend fun dispatch(url: HttpUrl, interactive: Boolean): Reply {
        while (true) {
            permits.acquire()
            val wait = try {
                val budgetWait = mutex.withLock {
                    val now = elapsedTimeMillis()
                    if (now < retryAfterElapsed) throw SportsDataUnavailableException()
                    for (times in listOf(requestTimes, backgroundRequestTimes)) {
                        while (times.isNotEmpty() && now - times.first >= limits.windowMillis) times.removeFirst()
                    }
                    val totalWait = if (requestTimes.size >= limits.requestsPerWindow)
                        limits.windowMillis - (now - requestTimes.first) else 0L
                    val backgroundWait = if (!interactive &&
                        backgroundRequestTimes.size >= limits.requestsPerWindow - limits.interactiveReservedRequests)
                        limits.windowMillis - (now - backgroundRequestTimes.first) else 0L
                    val remaining = maxOf(totalWait, backgroundWait)
                    if (remaining <= 0L) {
                        // Count at dispatch, after obtaining an HTTP permit. Queued callers
                        // cannot pre-reserve a timestamp and burst later when a permit opens.
                        requestTimes.addLast(now)
                        if (!interactive) backgroundRequestTimes.addLast(now)
                        0L
                    } else remaining.coerceAtLeast(1L)
                }
                if (budgetWait == 0L) return fetch(url)
                budgetWait
            } finally {
                permits.release()
            }
            // Budget waiting must never occupy the two real HTTP slots: explicit detail
            // requests can still use their reserved allowance while background work waits.
            delay(wait)
        }
    }

    private suspend fun fetch(url: HttpUrl): Reply = suspendCancellableCoroutine { continuation ->
        val request = Request.Builder().url(url).header("Accept", "application/json").get().build()
        val call = calls.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(SportsDataUnavailableException())
            }

            override fun onResponse(call: Call, response: Response) {
                if (!continuation.isActive) {
                    response.close()
                    return
                }
                try {
                    val reply = response.use {
                        if (!it.isSuccessful) Reply(it.code, null, 0L, it.header("Retry-After"))
                        else {
                            val body = it.body ?: throw SportsDataUnavailableException(false)
                            if (body.contentLength() > limits.bodyBytes) throw SportsDataUnavailableException(false)
                            val source = body.source()
                            if (source.request(limits.bodyBytes + 1L)) throw SportsDataUnavailableException(false)
                            val bytes = source.buffer.size
                            Reply(it.code, source.readUtf8(), bytes, null)
                        }
                    }
                    if (continuation.isActive) continuation.resume(reply)
                } catch (failure: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(
                        failure as? SportsDataUnavailableException ?: SportsDataUnavailableException(),
                    )
                }
            }
        })
    }

    private fun publicUrl(value: String): HttpUrl {
        val url = value.takeIf { it.length <= 2_048 }?.toHttpUrlOrNull()
        if (url == null || url.scheme != "https" || url.host != "site.api.espn.com" || url.port != 443 ||
            url.username.isNotEmpty() || url.password.isNotEmpty() || url.fragment != null ||
            !(url.encodedPath.startsWith("/apis/site/v2/sports/") || url.encodedPath.startsWith("/apis/v2/sports/"))) {
            throw SportsDataUnavailableException(false)
        }
        return url
    }
}

internal fun retryAfterMillis(value: String?, nowMillis: Long): Long {
    val seconds = value?.trim()?.toLongOrNull()
    if (seconds != null && seconds >= 0) return seconds.coerceAtMost(86_400L) * 1_000L
    val date = value?.let { runCatching { ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull() }
    return if (date != null && date > nowMillis) (date - nowMillis).coerceAtMost(86_400_000L) else 60_000L
}
