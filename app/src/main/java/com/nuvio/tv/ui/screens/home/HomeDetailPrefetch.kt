package com.nuvio.tv.ui.screens.home

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

/** Two outstanding shared-request waiters and one replaceable latest browsing intent. */
internal class HomeDetailPrefetch(
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private data class Work(val key: String, val fetch: suspend () -> Boolean)
    private val lock = Any()
    private val jobs = LinkedHashMap<String, Job>()
    private val completed = LinkedHashSet<String>()
    private var pending: Work? = null
    private var active = true
    private var generation = 0L

    fun setActive(value: Boolean) = synchronized(lock) {
        active = value
        if (!value) pending = null
        // Already-started repository work is shared with foreground detail consumers.
        // Keep accounting for its waiter until completion; never replace it with another
        // request just because Home hid or focus moved.
    }

    fun clear() = synchronized(lock) {
        generation++
        pending = null
        completed.clear()
        val previous = jobs.values.toList()
        jobs.clear()
        previous.forEach { it.cancel() }
    }

    fun request(key: String, fetch: suspend () -> Boolean) = synchronized(lock) {
        if (!active || key in completed || key in jobs) return@synchronized
        val work = Work(key, fetch)
        if (jobs.size < 2) start(work) else pending = work
    }

    /** Caller holds lock; lazy registration also handles immediately completed requests. */
    private fun start(work: Work) {
        val owner = generation
        val job = scope.launch(dispatcher, start = CoroutineStart.LAZY) {
            val success = try { work.fetch() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { false }
            coroutineContext.ensureActive()
            synchronized(lock) {
                if (success && generation == owner && jobs[work.key] === coroutineContext[Job]) {
                    completed.add(work.key)
                    if (completed.size > 64) completed.remove(completed.first())
                }
            }
        }
        jobs[work.key] = job
        job.invokeOnCompletion {
            synchronized(lock) {
                if (jobs[work.key] === job) {
                    jobs.remove(work.key)
                    val next = pending
                    pending = null
                    if (active && next != null && next.key !in completed && next.key !in jobs) start(next)
                }
            }
        }
        job.start()
    }
}
