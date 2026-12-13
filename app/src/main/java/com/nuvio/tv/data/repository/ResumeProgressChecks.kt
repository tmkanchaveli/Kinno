package com.nuvio.tv.data.repository

import com.nuvio.tv.data.local.ProfileStorageOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

/** One read for an active details visit and its player. Reopening details can see a newer remote edit. */
internal class ResumeProgressChecks(private val scope: CoroutineScope, private val now: () -> Long) {
    private var owner: ProfileStorageOwner? = null
    private var pending: Deferred<Boolean>? = null
    private var successAt: Long? = null

    suspend fun check(requested: ProfileStorageOwner, detailsVisit: Boolean, refresh: suspend () -> Boolean): Boolean {
        val read = synchronized(this) {
            if (owner != requested) {
                owner = requested
                pending = null
                successAt = null
            }
            pending?.takeUnless { it.isCompleted }?.let { return@synchronized it }
            if (!detailsVisit && successAt?.let { now() - it in 0L..5_000L } == true) return true
            successAt = null
            lateinit var next: Deferred<Boolean>
            next = scope.async(start = CoroutineStart.LAZY) {
                val ok = try {
                    withTimeoutOrNull(2_500L) { refresh() } == true
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    false
                }
                synchronized(this@ResumeProgressChecks) {
                    if (pending === next && ok) successAt = now()
                }
                ok
            }
            pending = next
            next
        }
        return read.await()
    }
}
