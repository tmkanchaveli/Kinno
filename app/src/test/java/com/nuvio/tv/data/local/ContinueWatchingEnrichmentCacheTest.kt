package com.nuvio.tv.data.local

import android.content.Context
import com.google.gson.JsonParser
import com.nuvio.tv.core.profile.ProfileManager
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Disk fixtures use the original unobfuscated field names, never generated model JSON. */
class ContinueWatchingEnrichmentCacheTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    private val legacyNextUp = """{
        "contentId":"tt1234567","contentType":"series","name":"Fixture series",
        "videoId":"tt1234567:1:2","season":1,"episode":2,
        "episodeTitle":"Second episode","lastWatched":1700000000000,"sortTimestamp":1700100000000
    }""".trimIndent()
    private val legacyInProgress = """{
        "contentId":"tt7654321","contentType":"movie","name":"Fixture film","videoId":"tt7654321",
        "position":120000,"duration":7200000,"lastWatched":1700000000000,"progressPercent":1.6667
    }""".trimIndent()

    @Test fun legacySnapshotsRestoreRequiredFieldsAndAdditiveDefaultsWithoutChangingFiles() = runBlocking {
        val (cache, directory) = fixture()
        val nextUp = File(directory, "nextup_1.json").apply { writeText("[$legacyNextUp]") }
        val progress = File(directory, "inprogress_1.json").apply { writeText("[$legacyInProgress]") }
        val nextUpBytes = nextUp.readBytes()
        val progressBytes = progress.readBytes()
        val restoredNext = cache.getNextUpSnapshot().single()
        val restoredProgress = cache.getInProgressSnapshot().single()
        assertEquals("tt1234567", restoredNext.contentId)
        assertEquals("tt1234567:1:2", restoredNext.videoId)
        assertEquals(2, restoredNext.episode)
        assertTrue(restoredNext.hasAired)
        assertTrue(restoredNext.ratingVisible)
        assertEquals(emptyList<String>(), restoredNext.genres)
        assertEquals("tt7654321", restoredProgress.contentId)
        assertEquals(120000L, restoredProgress.position)
        assertTrue(restoredProgress.ratingVisible)
        assertEquals(emptyList<String>(), restoredProgress.genres)
        assertTrue(nextUpBytes.contentEquals(nextUp.readBytes()))
        assertTrue(progressBytes.contentEquals(progress.readBytes()))
    }

    @Test fun missingNullOrBlankRequiredFieldsAreFilteredWithoutDiscardingValidNeighbors() = runBlocking {
        val (cache, directory) = fixture()
        val missingId = JsonParser.parseString(legacyNextUp).asJsonObject.apply { remove("contentId") }
        val nullVideo = JsonParser.parseString(legacyNextUp).asJsonObject.apply { add("videoId", null) }
        val blankType = JsonParser.parseString(legacyNextUp).asJsonObject.apply { addProperty("contentType", " ") }
        val file = File(directory, "nextup_1.json").apply {
            writeText("[$missingId,$legacyNextUp,null,$nullVideo,$blankType,7]")
        }
        val before = file.readBytes()
        assertEquals(listOf("tt1234567"), cache.getNextUpSnapshot().map { it.contentId })
        assertTrue(before.contentEquals(file.readBytes()))
    }

    @Test fun malformedProgressEntryDoesNotDiscardValidProgressOrAlterStoredData() = runBlocking {
        val (cache, directory) = fixture()
        val missingName = JsonParser.parseString(legacyInProgress).asJsonObject.apply { remove("name") }
        val invalidNumber = JsonParser.parseString(legacyInProgress).asJsonObject.apply { addProperty("duration", "bad") }
        val missingPosition = JsonParser.parseString(legacyInProgress).asJsonObject.apply { remove("position") }
        val invalidOptional = JsonParser.parseString(legacyInProgress).asJsonObject.apply { add("episodeImdbRating", com.google.gson.JsonObject()) }
        val file = File(directory, "inprogress_1.json").apply {
            writeText("[$missingName,$invalidNumber,$legacyInProgress,$missingPosition,$invalidOptional]")
        }
        val before = file.readBytes()
        assertEquals(listOf("tt7654321"), cache.getInProgressSnapshot().map { it.contentId })
        assertTrue(before.contentEquals(file.readBytes()))
    }

    @Test fun explicitMetadataFlagsAndGenresSurviveSaveAndReloadWithLegacyFieldNames() = runBlocking {
        val (cache, directory) = fixture()
        val next = ContinueWatchingSnapshotCodec.nextUp("[$legacyNextUp]").single()
            .copy(hasAired = false, ratingVisible = false, genres = listOf("Drama"))
        val progress = ContinueWatchingSnapshotCodec.inProgress("[$legacyInProgress]").single()
            .copy(ratingVisible = false, genres = listOf("Comedy"))
        cache.saveNextUpSnapshot(listOf(next), force = true)
        cache.saveInProgressSnapshot(listOf(progress), force = true)
        assertEquals(next, cache.getNextUpSnapshot().single())
        assertEquals(progress, cache.getInProgressSnapshot().single())
        val saved = JsonParser.parseString(File(directory, "inprogress_1.json").readText()).asJsonArray[0].asJsonObject
        assertEquals("tt7654321", saved.get("contentId").asString)
        assertFalse(saved.get("ratingVisible").asBoolean)
    }

    @Test fun structurallyCorruptSnapshotIsACacheMissWithoutDeletingItsFile() = runBlocking {
        val (cache, directory) = fixture()
        val file = File(directory, "inprogress_1.json").apply { writeText("{broken") }
        assertTrue(cache.getInProgressSnapshot().isEmpty())
        assertTrue(file.exists())
        assertEquals("{broken", file.readText())
    }

    @Test fun pendingWorkAndWriteThrottlesStayWithTheirOriginatingProfile() = runBlocking {
        val active = MutableStateFlow(1)
        val (cache, _) = fixture(active)
        val next = ContinueWatchingSnapshotCodec.nextUp("[$legacyNextUp]")
        val progress = ContinueWatchingSnapshotCodec.inProgress("[$legacyInProgress]")
        val owner = cache.ownerFor()
        cache.saveNextUpSnapshot(next, owner = owner)
        cache.saveInProgressSnapshot(progress, owner = owner)

        val resume = CompletableDeferred<Unit>()
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            resume.await()
            cache.saveNextUpSnapshot(emptyList(), force = true, owner = owner)
            assertTrue(cache.getNextUpSnapshot(owner).isEmpty())
            cache.clearAll(owner)
        }
        active.value = 2
        cache.saveNextUpSnapshot(next)
        cache.saveInProgressSnapshot(progress)
        assertEquals(next, cache.getNextUpSnapshot())
        assertEquals(progress, cache.getInProgressSnapshot())
        assertEquals(4, cache.snapshotVersion.value)

        resume.complete(Unit)
        pending.await()
        assertTrue(cache.getInProgressSnapshot(owner).isEmpty())
        assertEquals(mapOf(owner to 1), cache.cacheCleared.value)
        assertEquals(next, cache.getNextUpSnapshot())
        assertEquals(progress, cache.getInProgressSnapshot())

        // A cleared owner may write immediately; B retains its independent duplicate check.
        cache.saveInProgressSnapshot(progress, owner = owner)
        cache.saveInProgressSnapshot(progress)
        assertEquals(progress, cache.getInProgressSnapshot(owner))
        assertEquals(6, cache.snapshotVersion.value)
    }

    @Test fun lateWorkCannotReadWriteOrClearARecreatedProfileSlot() =
        verifyLateWorkIsRejected(profileId = 2) { fixture, id ->
            fixture.factory.clearProfile(id)
            fixture.removeSnapshots(id)
            fixture.factory.markProfileCreated(id)
        }

    @Test fun lateWorkCannotReadWriteOrClearTheNextAccountsPrimarySlot() =
        verifyLateWorkIsRejected(profileId = 1) { fixture, id ->
            fixture.factory.clearProfileScopedData()
            fixture.removeSnapshots(id)
        }

    @Test fun deletionDuringAnAlreadyRunningWriteRejectsItsFinalRename() = runBlocking {
        val diskEntered = CompletableDeferred<Unit>()
        val resumeWriter = CountDownLatch(1)
        val fixture = fixture(MutableStateFlow(2)) {
            if (diskEntered.complete(Unit)) assertTrue(resumeWriter.await(10, TimeUnit.SECONDS))
        }
        val cache = fixture.cache
        val owner = cache.ownerFor()
        val next = ContinueWatchingSnapshotCodec.nextUp("[$legacyNextUp]")
        val writer = async(start = CoroutineStart.UNDISPATCHED) {
            cache.saveNextUpSnapshot(next, force = true, owner = owner)
        }
        // The writer passed its first generation check and has reached disk preparation.
        try {
            withTimeout(10_000) { diskEntered.await() }
            fixture.factory.clearProfile(owner.profileId)
            fixture.removeSnapshots(owner.profileId)
            fixture.factory.markProfileCreated(owner.profileId)
        } finally {
            resumeWriter.countDown()
        }
        writer.await()
        assertEquals(0, cache.snapshotVersion.value)
        assertFalse(File(fixture.directory, "nextup_2.json").exists())
        assertFalse(File(fixture.directory, "nextup_2.json.tmp").exists())
        cache.saveNextUpSnapshot(next)
        assertEquals(next, cache.getNextUpSnapshot())
    }

    private fun verifyLateWorkIsRejected(profileId: Int, reset: suspend (Fixture, Int) -> Unit) = runBlocking {
        val fixture = fixture(MutableStateFlow(profileId))
        val cache = fixture.cache
        val oldOwner = cache.ownerFor()
        val next = ContinueWatchingSnapshotCodec.nextUp("[$legacyNextUp]")
        val progress = ContinueWatchingSnapshotCodec.inProgress("[$legacyInProgress]")
        cache.saveNextUpSnapshot(next, owner = oldOwner)
        cache.saveInProgressSnapshot(progress, owner = oldOwner)

        val resume = CompletableDeferred<Unit>()
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            resume.await()
            assertTrue(cache.getNextUpSnapshot(oldOwner).isEmpty())
            assertTrue(cache.getInProgressSnapshot(oldOwner).isEmpty())
            cache.saveNextUpSnapshot(emptyList(), force = true, owner = oldOwner)
            cache.saveInProgressSnapshot(emptyList(), force = true, owner = oldOwner)
            cache.clearAll(oldOwner)
        }

        reset(fixture, profileId)
        val newOwner = cache.ownerFor()
        assertEquals(profileId, newOwner.profileId)
        assertFalse(newOwner == oldOwner)
        // With the old files gone, identical data must still be written for the new owner.
        cache.saveNextUpSnapshot(next, owner = newOwner)
        cache.saveInProgressSnapshot(progress, owner = newOwner)
        assertEquals(next, cache.getNextUpSnapshot(newOwner))
        assertEquals(progress, cache.getInProgressSnapshot(newOwner))
        val writesBeforeResume = cache.snapshotVersion.value
        val clearsBeforeResume = cache.cacheCleared.value
        resume.complete(Unit)
        pending.await()

        assertEquals(writesBeforeResume, cache.snapshotVersion.value)
        assertEquals(clearsBeforeResume, cache.cacheCleared.value)
        assertEquals(next, cache.getNextUpSnapshot(newOwner))
        assertEquals(progress, cache.getInProgressSnapshot(newOwner))
    }

    private data class Fixture(
        val cache: ContinueWatchingEnrichmentCache,
        val directory: File,
        val factory: ProfileDataStoreFactory,
    ) {
        fun removeSnapshots(profileId: Int) {
            // ProfileManager / AccountLocalDataResetService remove these files at reset.
            for (prefix in listOf("nextup", "inprogress")) {
                val file = File(directory, "${prefix}_${profileId}.json")
                if (file.exists()) assertTrue(file.delete())
            }
        }
    }

    private fun fixture(active: MutableStateFlow<Int> = MutableStateFlow(1), beforeFilesDir: () -> Unit = {}): Fixture {
        val filesDirectory = temporaryFolder.newFolder()
        val cacheDirectory = File(filesDirectory, "cw_enrichment").apply { mkdirs() }
        val context = mockk<Context> { every { filesDir } answers { beforeFilesDir(); filesDirectory } }
        val profileManager = mockk<ProfileManager> { every { activeProfileId } returns active }
        val factory = ProfileDataStoreFactory(context)
        return Fixture(ContinueWatchingEnrichmentCache(context, profileManager, factory), cacheDirectory, factory)
    }
}
