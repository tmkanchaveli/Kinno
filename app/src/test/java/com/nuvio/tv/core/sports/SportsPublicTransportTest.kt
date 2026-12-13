package com.nuvio.tv.core.sports

import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import java.util.ArrayDeque
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SportsPublicTransportTest {
    @Test fun freshResponsesReuseCacheButExpiryForceAndClockRollbackRefresh() = runBlocking {
        val calls = ScriptedCalls(Script("one"), Script("two"), Script("three"), Script("four"))
        val clock = Clock()
        val transport = transport(calls, clock)
        assertEquals("one", transport.get(URL, 1_000).body)
        clock.advance(999)
        assertEquals("one", transport.get(URL, 1_000).body)
        assertEquals(1, calls.count)
        clock.advance(1)
        assertEquals("two", transport.get(URL, 1_000).body)
        assertEquals("three", transport.get(URL, 1_000, force = true).body)
        clock.wall--
        assertEquals("four", transport.get(URL, 1_000).body)
        assertEquals(4, calls.count)
    }

    @Test fun concurrentSameKeySharesOneRequestAndCancellingWaiterDoesNotCancelOwner() = runBlocking {
        val calls = ScriptedCalls(Script("shared", pending = true))
        val transport = transport(calls)
        val owner = async(start = CoroutineStart.UNDISPATCHED) { transport.get(URL, 1_000) }
        val waiter = async(start = CoroutineStart.UNDISPATCHED) { transport.get(URL, 1_000) }
        assertEquals(1, calls.count)
        waiter.cancelAndJoin()
        assertEquals(0, calls.cancellations)
        calls.deliver(0)
        assertEquals("shared", owner.await().body)
        assertEquals("shared", transport.get(URL, 1_000).body)
        assertEquals(1, calls.count)
    }

    @Test fun cancellingOwnerCancelsHttpAndLateResponseCannotPopulateCache() = runBlocking {
        val calls = ScriptedCalls(Script("obsolete", pending = true), Script("fresh"))
        val transport = transport(calls)
        val owner = async(start = CoroutineStart.UNDISPATCHED) { transport.get(URL, 1_000) }
        owner.cancelAndJoin()
        assertEquals(1, calls.cancellations)
        calls.deliver(0)
        assertEquals("fresh", transport.get(URL, 1_000).body)
        assertEquals(2, calls.count)
    }

    @Test fun ioFailureReturnsBoundedStaleDataWithoutRenewingItsTimestamp() = runBlocking<Unit> {
        val calls = ScriptedCalls(Script("saved"), Script(ioFailure = true), Script(ioFailure = true))
        val clock = Clock()
        val transport = transport(calls, clock)
        val first = transport.get(URL, 1_000)
        clock.advance(2_000)
        val fallback = transport.get(URL, 1_000)
        assertEquals(first.body, fallback.body)
        assertEquals(first.fetchedAtMillis, fallback.fetchedAtMillis)
        assertTrue(fallback.stale)
        clock.advance(24 * 60 * 60_000L)
        unavailable { transport.get(URL, 1_000) }
    }

    @Test fun rateLimitSharesCooldownAcrossEndpointsAndCanServeStaleData() = runBlocking {
        val calls = ScriptedCalls(Script("saved"), Script(code = 429, retryAfter = "90"), Script("recovered"))
        val clock = Clock()
        val transport = transport(calls, clock)
        transport.get(URL, 1)
        clock.advance(2)
        assertTrue(transport.get(URL, 1).stale)
        unavailable { transport.get("$URL?different=1", 1) }
        assertEquals("A cooldown must avoid even creating another HTTP call", 2, calls.count)
        clock.advance(90_000)
        assertEquals("recovered", transport.get(URL, 1).body)
        assertEquals(3, calls.count)
    }

    @Test fun declaredAndChunkedOversizedResponsesAreRejectedRatherThanCached() = runBlocking {
        val calls = ScriptedCalls(Script("x".repeat(33)), Script("y".repeat(33), unknownLength = true), Script("ok"))
        val transport = transport(calls, limits = SportsTransportLimits(bodyBytes = 32))
        unavailable { transport.get(URL, 1_000) }
        unavailable { transport.get(URL, 1_000) }
        assertEquals("ok", transport.get(URL, 1_000).body)
        assertEquals(3, calls.count)
    }

    @Test fun permanentHttpFailureDoesNotMasqueradeAsWorkingStaleData() = runBlocking {
        val calls = ScriptedCalls(Script("saved"), Script("private provider failure", code = 404))
        val clock = Clock()
        val transport = transport(calls, clock)
        transport.get(URL, 1)
        clock.advance(2)
        val failure = unavailable { transport.get(URL, 1) }
        assertEquals("Sports data is temporarily unavailable", failure.message)
        assertNull(failure.cause)
    }

    @Test fun leastRecentlyUsedEntriesAndByteBudgetBoundRetainedPayloads() = runBlocking {
        val calls = ScriptedCalls(Script("aaa"), Script("bbb"), Script("ccc"), Script("bbb-new"))
        val transport = transport(calls, limits = SportsTransportLimits(cacheEntries = 2, cacheBytes = 6))
        transport.get("$URL?a=1", 1_000)
        transport.get("$URL?a=2", 1_000)
        transport.get("$URL?a=1", 1_000) // A is most recently used; B must be evicted.
        transport.get("$URL?a=3", 1_000)
        assertEquals("aaa", transport.get("$URL?a=1", 1_000).body)
        assertEquals("bbb-new", transport.get("$URL?a=2", 1_000).body)
        assertEquals(4, calls.count)
    }

    @Test fun requestWindowDefersExcessCallsAndWaitIsCancellable() = runTest {
        val calls = ScriptedCalls(Script("first"), Script("second"), Script("third"))
        val transport = SportsPublicTransport(calls, { testScheduler.currentTime }, { testScheduler.currentTime },
            SportsTransportLimits(requestsPerWindow = 2, interactiveReservedRequests = 0, windowMillis = 1_000))
        transport.get("$URL?a=1", 100)
        transport.get("$URL?a=2", 100)
        val cancelled = async { transport.get("$URL?a=3", 100) }
        runCurrent()
        assertEquals(2, calls.count)
        cancelled.cancelAndJoin()
        val third = async { transport.get("$URL?a=3", 100) }
        runCurrent()
        advanceTimeBy(999)
        assertFalse(third.isCompleted)
        assertEquals(2, calls.count)
        advanceTimeBy(1)
        runCurrent()
        assertEquals("third", third.await().body)
    }

    @Test fun twoRequestLimitHoldsQueuedRequestUntilARealCallFinishes() = runBlocking {
        val calls = ScriptedCalls(Script("one", pending = true), Script("two", pending = true), Script("three", pending = true))
        val transport = transport(calls)
        val one = async(start = CoroutineStart.UNDISPATCHED) { transport.get("$URL?a=1", 1_000) }
        val two = async(start = CoroutineStart.UNDISPATCHED) { transport.get("$URL?a=2", 1_000) }
        val three = async(start = CoroutineStart.UNDISPATCHED) { transport.get("$URL?a=3", 1_000) }
        assertEquals(2, calls.count)
        calls.deliver(0)
        one.await()
        kotlinx.coroutines.yield()
        assertEquals(3, calls.count)
        calls.deliver(1)
        calls.deliver(2)
        assertEquals("two", two.await().body)
        assertEquals("three", three.await().body)
    }

    @Test fun backgroundBudgetWaitersReleaseBothHttpPermitsForFourInteractiveRequests() = runTest {
        val scripts = List(26) { Script("background-$it") } + List(4) { Script("detail-$it", pending = true) }
        val calls = ScriptedCalls(*scripts.toTypedArray())
        val transport = SportsPublicTransport(calls, { testScheduler.currentTime }, { testScheduler.currentTime })
        repeat(26) { transport.get("$URL?background=$it", 100) }
        val waitingOne = async { transport.get("$URL?waiting=1", 100) }
        val waitingTwo = async { transport.get("$URL?waiting=2", 100) }
        runCurrent()
        assertEquals(26, calls.count)

        val details = (0..3).map { async { transport.getInteractive("$URL?detail=$it", 100) } }
        runCurrent()
        assertEquals("Both HTTP permits remain available while background budget waits", 28, calls.count)
        calls.deliver(26)
        calls.deliver(27)
        runCurrent()
        assertEquals(30, calls.count)
        calls.deliver(28)
        calls.deliver(29)
        runCurrent()
        assertEquals((0..3).map { "detail-$it" }, details.map { it.await().body })
        assertFalse(waitingOne.isCompleted)
        assertFalse(waitingTwo.isCompleted)
        waitingOne.cancelAndJoin()
        waitingTwo.cancelAndJoin()
    }

    @Test fun interactiveRequestsRespectTotalWindowAndCancelledBudgetWaiterDoesNotDispatchLater() = runTest {
        val calls = ScriptedCalls(*(List(32) { Script("reply-$it") }.toTypedArray()))
        val transport = SportsPublicTransport(calls, { testScheduler.currentTime }, { testScheduler.currentTime })
        repeat(30) { transport.getInteractive("$URL?detail=$it", 100) }
        val cancelled = async { transport.getInteractive("$URL?cancelled=1", 100) }
        val next = async { transport.getInteractive("$URL?next=1", 100) }
        runCurrent()
        assertEquals(30, calls.count)
        cancelled.cancelAndJoin()
        advanceTimeBy(59_999)
        runCurrent()
        assertEquals(30, calls.count)
        assertFalse(next.isCompleted)
        advanceTimeBy(1)
        runCurrent()
        assertEquals("reply-30", next.await().body)
        assertEquals(31, calls.count)
        assertEquals("reply-31", transport.getInteractive("$URL?cancelled=1", 100).body)
        assertEquals("Cancelled flight was removed and never dispatched by its old waiter", 32, calls.count)
    }

    @Test fun budgetTimestampIsRecordedAfterHttpPermitWaitRatherThanBeforeIt() = runTest {
        val calls = ScriptedCalls(Script("first", pending = true), Script("second", pending = true), Script("third"), Script("fourth"))
        val transport = SportsPublicTransport(calls, { testScheduler.currentTime }, { testScheduler.currentTime },
            SportsTransportLimits(simultaneousRequests = 1, requestsPerWindow = 2, interactiveReservedRequests = 0, windowMillis = 1_000))
        val first = async { transport.get(URL, 100) }
        val second = async { transport.get("$URL?second=1", 100) }
        runCurrent()
        assertEquals(1, calls.count)
        advanceTimeBy(900)
        calls.deliver(0)
        runCurrent()
        assertEquals("first", first.await().body)
        assertEquals(2, calls.count)
        val third = async { transport.get("$URL?third=1", 100) }
        advanceTimeBy(600)
        runCurrent()
        calls.deliver(1)
        runCurrent()
        assertEquals("second", second.await().body)
        assertEquals("third", third.await().body)
        val fourth = async { transport.get("$URL?fourth=1", 100) }
        runCurrent()
        assertEquals(3, calls.count)
        advanceTimeBy(399)
        runCurrent()
        assertFalse(fourth.isCompleted)
        advanceTimeBy(1)
        runCurrent()
        assertEquals("fourth", fourth.await().body)
        assertEquals(4, calls.count)
    }

    @Test fun rejectsNonPublicOriginsBeforeCreatingAnyRequest() = runBlocking {
        val calls = ScriptedCalls()
        val transport = transport(calls)
        for (url in listOf("http://site.api.espn.com/apis/site/v2/sports/soccer/eng.1/teams",
            "https://other.example/apis/site/v2/sports/soccer/eng.1/teams",
            "https://site.api.espn.com:444/apis/site/v2/sports/soccer/eng.1/teams",
            "https://secret@site.api.espn.com/apis/site/v2/sports/soccer/eng.1/teams", "$URL#fragment",
            "https://site.api.espn.com/private")) unavailable { transport.get(url, 1_000) }
        assertEquals(0, calls.count)
    }

    @Test fun retryAfterSupportsSecondsAndHttpDateWithoutExposingHeaderFailures() {
        assertEquals(90_000L, retryAfterMillis("90", 0))
        assertEquals(0L, retryAfterMillis("0", 0))
        assertEquals(60_000L, retryAfterMillis("invalid", 0))
        assertEquals(90_000L, retryAfterMillis("Thu, 1 Jan 1970 00:01:30 GMT", 0))
    }

    private fun transport(calls: Call.Factory, clock: Clock = Clock(), limits: SportsTransportLimits = SportsTransportLimits()) =
        SportsPublicTransport(calls, { clock.wall }, { clock.elapsed }, limits)

    private suspend fun unavailable(block: suspend () -> Unit): SportsDataUnavailableException {
        try { block(); fail("Expected sanitized unavailable error") } catch (expected: SportsDataUnavailableException) { return expected }
        error("Unreachable")
    }

    private class Clock(var wall: Long = 100_000L, var elapsed: Long = 0L) {
        fun advance(millis: Long) { wall += millis; elapsed += millis }
    }

    private data class Script(val body: String = "", val code: Int = 200, val retryAfter: String? = null,
        val pending: Boolean = false, val ioFailure: Boolean = false, val unknownLength: Boolean = false)

    private class ScriptedCalls(vararg initial: Script) : Call.Factory {
        private val scripts = ArrayDeque(initial.toList())
        private val deliveries = mutableListOf<() -> Unit>()
        var count = 0
        var cancellations = 0
        override fun newCall(request: Request): Call {
            count++
            val script = scripts.removeFirst()
            val call = mockk<Call>(relaxed = true)
            every { call.cancel() } answers { cancellations++; Unit }
            every { call.enqueue(any()) } answers {
                val callback = firstArg<Callback>()
                val deliver = {
                    if (script.ioFailure) callback.onFailure(call, IOException("secret upstream URL must not escape"))
                    else {
                        val body = if (!script.unknownLength) script.body.toResponseBody() else object : ResponseBody() {
                            private val bytes = Buffer().writeUtf8(script.body)
                            override fun contentType(): MediaType? = null
                            override fun contentLength(): Long = -1L
                            override fun source(): BufferedSource = bytes
                        }
                        val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                            .code(script.code).message("test").body(body)
                            .apply { script.retryAfter?.let { header("Retry-After", it) } }.build()
                        callback.onResponse(call, response)
                    }
                }
                deliveries += deliver
                if (!script.pending) deliver()
            }
            return call
        }
        fun deliver(index: Int) { deliveries[index]() }
    }

    private companion object {
        const val URL = "https://site.api.espn.com/apis/site/v2/sports/soccer/eng.1/teams"
    }
}
