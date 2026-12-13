package com.nuvio.tv.core.player

import org.junit.Assert.assertEquals
import org.junit.Test

class ExternalLiveChannelHistoryTest {
    private val channel = ExternalPlaybackMetadata("livetv:a", "channel", "Channel", null, null,
        null, "livetv:a", null, null, null, null, 1)

    @Test fun confirmedPositionMustAdvancePastTheLaunchSeek() {
        val history = ExternalLiveChannelHistory()
        var count = 0
        for (position in listOf(null, 0L, 1_500L, 1_501L)) {
            history.launched(channel, 1_500, true) { count++ }
            history.activityReturned(channel, position)
        }
        assertEquals(1, count)
    }

    @Test fun ambiguousAndroidResultsAndRetiredProfilesCannotCreditAnotherChannel() {
        val history = ExternalLiveChannelHistory()
        val other = channel.copy(profileId = 2)
        var count = 0
        history.launched(channel, 0, true) { count++ }
        history.forgetChannel()
        history.launched(other, 0, true) { count++ }
        history.activityReturned(other, 5_000)
        history.activityReturned(other, 5_000)
        history.monitorReported(channel, 5_000)
        assertEquals(0, count)
        // A Zidoo reading tied to the known session independently confirms this launch once.
        history.monitorReported(other, 5_000)
        history.monitorReported(other, 5_500)
        assertEquals(1, count)
    }
}
