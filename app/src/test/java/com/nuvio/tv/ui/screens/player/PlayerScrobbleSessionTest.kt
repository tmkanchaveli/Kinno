package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.tracking.TrackingMediaKind
import com.nuvio.tv.core.tracking.TrackingMediaReference
import org.junit.Assert.*
import org.junit.Test

class PlayerScrobbleSessionTest {
    private val first = TrackingMediaReference(TrackingMediaKind.MOVIE, title = "First")
    private val second = first.copy(title = "Second")

    @Test fun lateStartCannotReplaceNewItemOrUndoPause() {
        val session = PlayerScrobbleSession()
        session.reset(first)
        val retired = requireNotNull(session.begin())
        session.reset(second)
        val current = requireNotNull(session.begin())
        assertFalse(session.resolveStart(retired, first))
        assertEquals(second, session.item)
        assertTrue(session.resolveStart(current, second))
        session.pause()
        assertFalse(session.markStarted(current))
        assertTrue(session.paused)
        assertFalse(session.active)
    }

    @Test fun missingIdentityAllowsRetryAndCompletionIsCreditedOncePerItem() {
        val session = PlayerScrobbleSession()
        val missing = requireNotNull(session.begin())
        assertFalse(session.resolveStart(missing, null))
        assertFalse(session.claimCompletion())
        val current = requireNotNull(session.begin())
        assertNull(session.begin())
        assertTrue(session.resolveStart(current, first))
        assertTrue(session.markStarted(current))
        assertTrue(session.started)
        assertTrue(session.claimCompletion())
        session.stop()
        assertFalse(session.claimCompletion())
        session.reset(second)
        assertTrue(session.claimCompletion())
    }
}
