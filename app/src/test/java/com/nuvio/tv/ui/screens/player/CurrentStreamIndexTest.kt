package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import com.nuvio.tv.domain.model.StreamBadge
import org.junit.Assert.assertEquals
import org.junit.Test

class CurrentStreamIndexTest {
    private fun stream(
        name: String? = "1080P WEB-DL ★★★★★",
        description: String? = "Release A",
        url: String? = "https://addon.example/new-token",
        infoHash: String? = null,
        addonName: String = "AIOStreams",
        filename: String? = null
    ) = Stream(
        name = name,
        title = null,
        description = description,
        url = url,
        ytId = null,
        infoHash = infoHash,
        fileIdx = null,
        externalUrl = null,
        behaviorHints = filename?.let { hints(it) },
        addonName = addonName,
        addonLogo = null
    )

    @Test
    fun `recovery focuses a playable alternate past duplicates empty and external rows`() {
        val primary = stream(url = "https://fixture.invalid/current")
        val external = stream(url = null).copy(externalUrl = "https://fixture.invalid/website")
        val alternate = stream(url = "https://fixture.invalid/alternate")
        val rows = listOf(primary, primary.copy(name = "another label"), stream(url = null), external, alternate)
        assertEquals(4, alternateSourceFocusIndex(rows, 0, primary.url))
        assertEquals(0, alternateSourceFocusIndex(listOf(primary), 0, primary.url))
        assertEquals(0, alternateSourceFocusIndex(emptyList(), -1, primary.url))
        assertEquals(0, alternateSourceFocusIndex(listOf(alternate, primary), 1, primary.url))
    }

    @Test
    fun recoveryPrefersTheBackupForTheSelectedFormat() {
        val current = stream(
            description = "Torrentio • ⚡ TorBox • 3.15 GB • FLUX",
            url = "https://fixture.invalid/current"
        ).copy(badges = listOf(StreamBadge("1080p")))
        val otherFormat = current.copy(
            url = "https://fixture.invalid/other",
            badges = listOf(StreamBadge("4K"))
        )
        val backup = current.copy(
            description = "Torrentio • ⚡ TorBox • 3.15 GB • Kitsune",
            url = "https://fixture.invalid/backup"
        )
        assertEquals(2, alternateSourceFocusIndex(listOf(current, otherFormat, backup), 0, current.url))
    }

    private fun find(
        streams: List<Stream>,
        infoHash: String? = null,
        addonName: String? = "AIOStreams",
        url: String? = "https://addon.example/old-token",
        name: String? = "1080P WEB-DL ★★★★★",
        description: String? = "Release A",
        filename: String? = null
    ) = findCurrentStreamIndex(
        streams = streams,
        currentStreamInfoHash = infoHash,
        currentStreamFileIdx = null,
        currentStreamAddonName = addonName,
        currentStreamUrl = url,
        currentStreamName = name,
        currentStreamDescription = description,
        currentFilename = filename
    )

    @Test fun packMarkersUseTheCurrentDeliveryFileOrFullPath() {
        val hash = "a".repeat(40)
        val first = stream(url = "https://fixture.invalid/first", infoHash = hash, filename = "S01/episode.mkv")
        val next = stream(url = "https://fixture.invalid/next", infoHash = hash, filename = "S02/episode.mkv")
        val rows = listOf(first, next)
        assertEquals(1, find(rows, infoHash = hash, url = next.url))
        assertEquals(1, find(rows, infoHash = hash, filename = "S02/episode.mkv"))
        assertEquals(-1, find(rows, infoHash = hash))
        assertEquals(-1, find(rows, infoHash = hash, filename = "S03/episode.mkv"))
        val numbered = listOf(first.copy(fileIdx = 3), next.copy(fileIdx = 4))
        assertEquals(1, findCurrentStreamIndex(numbered, hash, 4, "AIOStreams", null, null, null, null))
    }

    private fun hints(filename: String) = StreamBehaviorHints(
        notWebReady = null,
        bingeGroup = null,
        countryWhitelist = null,
        proxyHeaders = null,
        videoHash = null,
        videoSize = null,
        filename = filename
    )

    @Test
    fun `url match wins over name match`() {
        val streams = listOf(
            stream(),
            stream(description = "Release B", url = "https://addon.example/old-token")
        )

        assertEquals(1, find(streams))
    }

    @Test
    fun `falls back to name when addon issued a new url`() {
        assertEquals(1, find(listOf(stream(name = "720P"), stream())))
    }

    @Test
    fun `description separates streams sharing a template name`() {
        val streams = listOf(stream(description = "Release B"), stream())

        assertEquals(1, find(streams))
    }

    @Test
    fun `ambiguous name without description marks nothing`() {
        val streams = listOf(stream(description = "Release B"), stream())

        assertEquals(-1, find(streams, description = null))
    }

    @Test
    fun `identical streams mark nothing`() {
        assertEquals(-1, find(listOf(stream(), stream())))
    }

    @Test
    fun `old cache entry without addon and description matches a unique name`() {
        val streams = listOf(stream(name = "720P"), stream())

        assertEquals(1, find(streams, addonName = null, description = null))
    }

    @Test
    fun `same name from another addon does not match`() {
        assertEquals(-1, find(listOf(stream(addonName = "Torrentio"))))
    }

    @Test
    fun `filename separates streams with identical name and description`() {
        val streams = listOf(stream(filename = "a.mkv"), stream(filename = "b.mkv"))

        assertEquals(1, find(streams, filename = "b.mkv"))
    }

    @Test
    fun `filename wins over a different template and description`() {
        val streams = listOf(
            stream(),
            stream(name = "Changed", description = "Changed", filename = "a.mkv")
        )

        assertEquals(1, find(streams, filename = "a.mkv"))
    }

    @Test
    fun `filename from another addon does not match`() {
        val streams = listOf(stream(name = "720P", addonName = "Torrentio", filename = "a.mkv"))

        assertEquals(-1, find(streams, filename = "a.mkv"))
    }

    @Test
    fun `duplicate filename falls through to name and description`() {
        val streams = listOf(
            stream(description = "Release B", filename = "a.mkv"),
            stream(filename = "a.mkv")
        )

        assertEquals(1, find(streams, filename = "a.mkv"))
    }

    @Test
    fun `unnamed stream is matched by addon name`() {
        val streams = listOf(stream(name = null, addonName = "Comet"))

        assertEquals(0, find(streams, addonName = "Comet", name = "Comet"))
    }
}
