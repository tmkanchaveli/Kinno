package com.nuvio.tv.core.cloud

import android.content.Context
import android.content.ContextWrapper
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CloudPlaybackOwnershipTest {
    private val base = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "cloud-test-${UUID.randomUUID()}-"
    private val context = object : ContextWrapper(base) {
        override fun getSharedPreferences(name: String, mode: Int) = base.getSharedPreferences(prefix + name, mode)
    }
    private val progress = CloudLibraryPlaybackProgressStore(context)
    private val sessions = CloudLibraryPlaybackSessionStore(context, progress)
    private val file = CloudLibraryFile("one", "first.mp4")
    private val nextFile = CloudLibraryFile("two", "second.mp4")
    private val item = CloudLibraryItem("provider", "Provider", "123", CloudLibraryItemType.Torrent,
        "Collection", files = listOf(file, nextFile))
    private fun viewer(id: Int) = requireNotNull(CloudLibraryPlaybackContext.create(item, file, sessions.ownerFor(id)))

    @After fun cleanUp() {
        base.deleteSharedPreferences(prefix + "cloud_library_playback_progress")
        base.deleteSharedPreferences(prefix + "cloud_library_playback_sessions")
    }

    @Test fun duplicateFileIdsAcrossViewersAndRestoredPlayersRemainIndependent() {
        val a = viewer(1)
        val b = viewer(2)
        val token = requireNotNull(sessions.create(a))
        progress.save(a, file, 5_000L, 20_000L, false)
        assertNull(progress.load(b, file))
        progress.save(b, file, 8_000L, 20_000L, false)
        val reloadedProgress = CloudLibraryPlaybackProgressStore(context)
        val reloadedSessions = CloudLibraryPlaybackSessionStore(context, reloadedProgress)
        assertNull(reloadedSessions.load(token, 2))
        assertFalse(reloadedSessions.update(token, b.advanceTo(nextFile)))
        val restored = requireNotNull(reloadedSessions.load(token, 1))
        assertEquals(5_000L, reloadedProgress.load(restored, file)?.resumePositionMs)
        assertEquals(8_000L, reloadedProgress.load(b, file)?.resumePositionMs)
        assertTrue(reloadedSessions.update(token, restored.advanceTo(nextFile)))
        assertEquals(nextFile, reloadedSessions.load(token, 1)?.currentFile)
        assertNull(restored.fileForVideoId("another-item"))
    }

    @Test fun removedAndReusedIdRejectsLateCallbacksAndLogoutRevokesAll() {
        val removed = viewer(2)
        val other = viewer(1)
        val token = requireNotNull(sessions.create(removed))
        progress.save(other, file, 4_000L, 20_000L, false)
        sessions.removeProfile(2)
        val replacement = viewer(2)
        assertNotEquals(removed.owner, replacement.owner)
        progress.save(removed, file, 15_000L, 20_000L, true)
        assertNull(progress.load(replacement, file))
        assertNull(sessions.create(removed))
        assertNull(sessions.load(token, 2))
        assertEquals(4_000L, progress.load(other, file)?.resumePositionMs)
        sessions.clearAllProfiles()
        progress.save(other, file, 12_000L, 20_000L, false)
        assertNull(progress.load(viewer(1), file))
    }

    @Test fun legacyAnonymousProgressAndSessionsCannotBeClaimedByEitherViewer() {
        val legacyKey = Base64.encodeToString((item.stableKey + '\u0000' + file.stableKey).toByteArray(),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val oldProgress = context.getSharedPreferences("cloud_library_playback_progress", Context.MODE_PRIVATE)
        oldProgress.edit().putString(legacyKey, """{"positionMs":9000,"durationMs":20000}""")
            .putString("untouched", "{}").commit()
        val oldSessions = context.getSharedPreferences("cloud_library_playback_sessions", Context.MODE_PRIVATE)
        val a = viewer(1)
        val b = viewer(2)
        val token = requireNotNull(sessions.create(a))
        val json = org.json.JSONObject(oldSessions.getString("session:$token", null)!!)
        json.remove("profileId")
        json.remove("generation")
        oldSessions.edit().putString("session:anonymous", json.toString()).commit()
        assertNull(sessions.load("anonymous", 1))
        assertNull(sessions.load("anonymous", 2))
        assertNull(progress.load(a, file))
        assertNull(progress.load(b, file))
        progress.save(b, file, 4_000L, 20_000L, false)
        assertFalse(oldProgress.contains(legacyKey))
        assertTrue(oldProgress.contains("untouched"))
        assertNull(progress.load(a, file))
        assertEquals(4_000L, progress.load(b, file)?.resumePositionMs)
    }
}
