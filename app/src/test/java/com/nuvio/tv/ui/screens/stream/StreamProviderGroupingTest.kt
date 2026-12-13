package com.nuvio.tv.ui.screens.stream

import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBadge
import com.nuvio.tv.domain.model.StreamBehaviorHints
import com.nuvio.tv.domain.model.StreamClientResolve
import com.nuvio.tv.domain.model.Subtitle
import com.nuvio.tv.domain.model.ProxyHeaders
import com.nuvio.tv.ui.navigation.pickerReturnIndex
import com.nuvio.tv.ui.navigation.pickerReturnKey
import com.nuvio.tv.ui.navigation.previousPickerReturnKey
import com.nuvio.tv.ui.util.languageCodeToName
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamProviderGroupingTest {
    @Test fun backTracksSidecarChangesAndWaitsForMissingSources() {
        fun track(lang: String) = Subtitle("track-$lang", "https://example.invalid/$lang.vtt", lang, "Fixture", null, true)
        val en = directStream("same").copy(subtitles = listOf(track("en")))
        val fr = en.copy(subtitles = listOf(track("fr")))
        assertEquals(2, groupStreamPickerRows(listOf(en, fr)).size)
        assertEquals(0, listOf(fr, en).pickerReturnIndex(1, fr.pickerReturnKey()))
        assertNull(listOf(en).pickerReturnIndex(1, fr.pickerReturnKey(), allowPositionFallback = false))
        assertEquals(0, listOf(en).pickerReturnIndex(1, fr.pickerReturnKey()))

        val french = track("fr").copy(headers = linkedMapOf("X-Track" to "full", "Accept" to "text/vtt"))
        val both = en.copy(subtitles = listOf(track("en"), french))
        val reordered = both.copy(subtitles = listOf(
            french.copy(headers = mapOf("accept" to "text/vtt", "x-track" to "full")), track("en")
        ))
        assertEquals(both.pickerReturnKey(), reordered.pickerReturnKey())
        assertFalse(both.pickerReturnKey() == both.copy(subtitles = listOf(
            track("en"), french.copy(headers = mapOf("X-Track" to "forced"))
        )).pickerReturnKey())

        val oldSource = directStream("old")
        assertEquals(0, listOf(oldSource, en).pickerReturnIndex(1, oldSource.previousPickerReturnKey()))
    }

    @Test fun returnKeepsTheSelectedEditionWhenRowsWithTheSameAddressChangeOrder() {
        val a = directStream("same", filename = "film.mkv")
        val b = a.copy(behaviorHints = a.behaviorHints!!.copy(proxyHeaders = ProxyHeaders(mapOf("X-Version" to "second"), null)))
        val torrent = a.copy(url = null, infoHash = "a".repeat(40), fileIdx = 1)
        val secondFile = torrent.copy(fileIdx = 2)
        assertEquals(0, listOf(b, a).pickerReturnIndex(1, b.pickerReturnKey()))
        assertEquals(0, listOf(secondFile, torrent).pickerReturnIndex(1, secondFile.pickerReturnKey()))
        val external = a.copy(url = null, externalUrl = "https://example.invalid/external-player")
        assertEquals(1, listOf(a, external).pickerReturnIndex(0, external.pickerReturnKey()))
        assertEquals(0, listOf(a).pickerReturnIndex(3, b.pickerReturnKey()))
    }
    @Test fun guestSeesDeclaredFormatsAndOnlyConfirmedEditionsAreBackups() {
        val primary = directStream("primary", filename = "Example.mkv").copy(
            description = "Comet • ⚡ Local • 3.15 GB • 4K UHD • Dolby Vision • Dolby Atmos",
            badges = emptyList()
        )
        val mirror = primary.copy(url = "https://example.invalid/mirror")
        val withExtraAudio = mirror.copy(description = mirror.description + " • AAC")
        val titleOnly = primary.copy(name = "Dolby Vision", title = "Dolby Atmos", description = "Comet • ⚡ Local • 3.15 GB")
        assertEquals(listOf("4K", "Dolby Vision", "Dolby Atmos"),
            primary.pickerQualityBadges(primary.pickerProviderLine()).map { it.label })
        assertEquals(emptyList<StreamPickerBadge>(), titleOnly.pickerQualityBadges(titleOnly.pickerProviderLine()))
        assertEquals(listOf(1), groupStreamPickerRows(listOf(primary, mirror, withExtraAudio)).first().backupIndices)
        assertEquals(2, groupStreamPickerRows(listOf(primary.copy(behaviorHints = null), mirror.copy(behaviorHints = null))).size)
    }

    @Test fun identicalVideoCollectsDistinctSameLanguageSidecarsWithoutCrossingTransportsOrEditions() {
        fun track(id: String) = Subtitle(id, "https://example.invalid/$id.vtt", "en", "Demo", null, true)
        val full = track("full")
        val sdh = track("sdh")
        val forced = track("forced")
        val primary = directStream("a").copy(subtitles = listOf(full))
        val captions = primary.copy(subtitles = listOf(full, sdh))
        val mirror = primary.copy(url = "https://example.invalid/b", subtitles = listOf(forced))
        val anotherEdition = primary.copy(description = "Example • ⚡ Service • 3.15 GB • Extended", subtitles = listOf(forced))
        val otherProvider = primary.copy(addonName = "Elsewhere", subtitles = listOf(forced))
        val streams = listOf(primary, captions, captions, mirror, anotherEdition, otherProvider)
        assertEquals(listOf(full, sdh), primary.withPickerSidecarsFrom(streams).subtitles)
        assertEquals(listOf(forced), mirror.withPickerSidecarsFrom(streams).subtitles)
        assertEquals(listOf(3), groupStreamPickerRows(streams).first().backupIndices)
    }

    private fun stream(provider: String?, name: String, addon: String = "Repository") = Stream(
        name = name, title = null, description = null, url = name, ytId = null,
        infoHash = null, fileIdx = null, externalUrl = null, behaviorHints = null,
        addonName = addon, addonLogo = null, pluginSourceName = provider
    )

    @Test
    fun matchingRowsKeepDistinctPlaybackTargetsInProviderOrder() {
        val primary = stream(null, "FLUX").copy(
            description = "🧲 Torrentio • ⚡ TorBox • 3.15 GB • FLUX",
            url = "https://example.invalid/primary",
            badges = listOf(StreamBadge("1080p"), StreamBadge("Dolby Atmos"))
        )
        val backup = primary.copy(
            description = "🧲 Torrentio • ⚡ TorBox • 𝟯.𝟭𝟱 𝗚𝗕 • Kitsune",
            url = "https://example.invalid/backup"
        )
        val hdr = primary.copy(badges = primary.badges + StreamBadge("HDR10+"))
        val elsewhere = backup.copy(description = "MediaFusion • ⚡ TorBox • 3.15 GB • Kitsune")
        assertEquals(
            listOf(StreamPickerRow(listOf(0, 2, 4), listOf(2)), StreamPickerRow(listOf(1), emptyList()),
                StreamPickerRow(listOf(3), emptyList())),
            groupStreamPickerRows(listOf(primary, hdr, backup, elsewhere, backup))
        )
        assertEquals(listOf(0, 1), groupStreamPickerRows(listOf(primary, backup)) { it == backup }.map { it.primaryIndex })
    }

    private fun directStream(
        route: String, audio: String = "Dolby Digital 5.1", details: String = "Mirror",
        filename: String? = null, hash: String? = null, bytes: Long? = null
    ): Stream = stream(null, "Watch").copy(
        url = "https://example.invalid/$route",
        description = "Example • ⚡ Service • 3.15 GB • $details",
        badges = listOf(StreamBadge("1080p"), StreamBadge(audio)),
        behaviorHints = StreamBehaviorHints(null, null, null, null, videoHash = hash, videoSize = bytes, filename = filename)
    )

    @Test fun cheapCandidateFilterAgreesWithPlaybackMatchingAcrossFileIdentities() {
        fun checkPair(primary: Stream, alternative: Stream, sameRelease: Boolean) {
            assertEquals(sameRelease, primary.isMatchingPickerBackup(alternative))
            val rows = groupStreamPickerRows(listOf(primary, directStream("unrelated", filename = "unique.mkv"), alternative))
            val expected = if (sameRelease) StreamPickerRow(listOf(0, 2), listOf(2)) else StreamPickerRow(listOf(0), emptyList())
            assertEquals(expected, rows.first())
        }
        val first = directStream("a", filename = "nested/one.mkv")
        val other = directStream("b", filename = "another\\title.mkv")
        val hash = "ab".repeat(20)
        fun Stream.videoHash(value: String) = copy(behaviorHints = behaviorHints!!.copy(videoHash = value))
        checkPair(first.videoHash(" ${hash.uppercase()} "), other.videoHash(hash), true)
        checkPair(first.videoHash(hash), other.copy(infoHash = hash), false)
        val pack = first.copy(infoHash = hash, fileIdx = 2)
        val member = other.copy(infoHash = hash.uppercase(), fileIdx = 2)
        checkPair(pack, member, true)
        checkPair(pack, member.copy(fileIdx = 3), false)
        checkPair(first.copy(infoHash = hash), directStream("c", filename = "NESTED/ONE.MKV").copy(infoHash = hash), false)
        checkPair(first, directStream("c", filename = "different\\ONE.MKV"), true)
        checkPair(directStream("missing-a"), directStream("missing-b"), true)
        checkPair(directStream("blank", filename = "   "), directStream("missing"), false)
    }

    @Test fun conflictingAudioAndEditionsNeverBecomeStartupBackups() {
        val stereo = directStream("stereo", audio = "Dolby Digital 2.0")
        val surround = directStream("surround")
        val english = directStream("english", details = "English · Theatrical")
        val french = directStream("french", details = "French · Extended")
        for (other in listOf(stereo, english, french)) {
            assertEquals(2, groupStreamPickerRows(listOf(surround, other)).size)
            assertEquals(false, surround.isMatchingPickerBackup(other))
        }
        assertEquals(false, english.isMatchingPickerBackup(french))
        assertEquals(false, directStream("stereo-tag", details = "Stereo").isMatchingPickerBackup(
            directStream("surround-tag", details = "Surround")))
        assertEquals(false, directStream("flag-one", details = "🇫🇷").isMatchingPickerBackup(
            directStream("flag-two", details = "🇮🇹")))
        val atmos = surround.copy(badges = listOf(StreamBadge("1080p"), StreamBadge("Dolby Atmos")))
        assertEquals(false, atmos.copy(badges = atmos.badges + StreamBadge("AAC"))
            .isMatchingPickerBackup(atmos.copy(badges = atmos.badges + StreamBadge("DTS"))))
        assertEquals("1080p · Dolby Digital 2.0", stereo.pickerHeadline(stereo.pickerProviderLine()!!,
            streamPickerQualityBadges(stereo.badges)))
        assertEquals(true, french.pickerHeadline(french.pickerProviderLine()!!,
            streamPickerQualityBadges(french.badges)).contains("Extended"))
    }

    @Test fun exactFileEvidenceSurvivesRoundedSizeAndKeepsKnownMirrors() {
        val first = directStream("first", filename = "English-Cut.mkv", hash = "abc123", bytes = 3_150_007_700)
        val other = directStream("other", filename = "French-Cut.mkv", hash = "def123", bytes = 3_150_011_200)
        val mirror = first.copy(url = "https://example.invalid/mirror")
        assertEquals(listOf(StreamPickerRow(listOf(0, 2), listOf(2)), StreamPickerRow(listOf(1), emptyList())),
            groupStreamPickerRows(listOf(first, other, mirror)))
        assertEquals(false, first.isMatchingPickerBackup(other))
        assertEquals(true, first.isMatchingPickerBackup(mirror))
        val original = directStream("original", filename = "version-a.mkv", bytes = 100000)
        assertEquals(false, original.isMatchingPickerBackup(directStream("v2", filename = "version-b.mkv", bytes = 100000)))
        assertEquals(false, original.isMatchingPickerBackup(directStream("v3", filename = "version-a.mkv", bytes = 100001)))
        assertNull(first.pickerBackupDescription(first))
        assertEquals("English-Cut.mkv", first.pickerBackupDescription(other))
        assertNull(directStream("v4", filename = "https://example.invalid/private?key=hidden").pickerDisplayFilename())
    }

    @Test fun packHashAloneCannotHideAnotherEpisodeOrPromoteItToStartupBackup() {
        val first = directStream("ep1", filename = "S01E01.mkv", bytes = 100_000).copy(infoHash = "a".repeat(40))
        val second = directStream("ep2", filename = "S01E02.mkv", bytes = 100_000).copy(infoHash = first.infoHash)
        val mirror = first.copy(url = "https://example.invalid/mirror")
        assertEquals(listOf(StreamPickerRow(listOf(0, 2), listOf(2)), StreamPickerRow(listOf(1), emptyList())),
            groupStreamPickerRows(listOf(first, second, mirror)))
        assertEquals(false, first.isMatchingPickerBackup(second))
        assertEquals(true, first.copy(fileIdx = 2).isMatchingPickerBackup(second.copy(fileIdx = 2)))
        val nested = first.copy(behaviorHints = first.behaviorHints?.copy(filename = "Season1/episode.mkv"))
        val anotherSeason = mirror.copy(behaviorHints = first.behaviorHints?.copy(filename = "Season2/episode.mkv"))
        assertEquals(false, nested.isMatchingPickerBackup(anotherSeason))
        assertEquals(true, nested.isMatchingPickerBackup(mirror.copy(behaviorHints = nested.behaviorHints)))
        val unknownFile = first.copy(behaviorHints = first.behaviorHints?.copy(filename = null))
        assertEquals(false, unknownFile.isMatchingPickerBackup(unknownFile.copy(url = mirror.url)))
    }

    @Test fun `providers are alphabetical within each repository and streams retain their order`() {
        val z1 = stream("Zulu", "z1")
        val a1 = stream("alpha", "a1")
        val z2 = stream("Zulu", "z2")
        val other = stream("Beta", "other", "Other repository")
        assertEquals(listOf(a1, z1, z2, other), groupStreamsByProvider(listOf(z1, a1, z2, other)))
    }

    @Test fun `ordinary addon streams keep their order and duplicate results are retained`() {
        val one = stream(null, "one", "Addon")
        val two = stream(null, "two", "Addon")
        val blank = stream(" ", "blank", "Addon")
        assertEquals(listOf(one, two, one, blank), groupStreamsByProvider(listOf(one, two, one, blank)))
        assertEquals(emptyList<Stream>(), groupStreamsByProvider(emptyList()))
    }

    @Test fun `a provider header appears once per group and separately in another repository`() {
        val first = stream("Alpha", "first")
        val second = stream("Alpha", "second")
        val third = stream("Beta", "third")
        assertEquals("Alpha", streamProviderHeader(first))
        assertNull(streamProviderHeader(second, first))
        assertEquals("Beta", streamProviderHeader(third, second))
        assertEquals("Alpha", streamProviderHeader(first.copy(addonName = "Other repository"), second))
    }

    @Test fun `empty and addon-equivalent provider names have no header`() {
        assertNull(streamProviderHeader(stream(null, "null")))
        assertNull(streamProviderHeader(stream(" ", "blank")))
        assertNull(streamProviderHeader(stream("Repository", "same")))
    }

    @Test fun `multiple addons show their names at group boundaries only`() {
        val first = stream(null, "one", "Addon")
        val second = stream(null, "two", "Addon")
        val plugin = stream("Alpha", "three", "Repository")
        assertEquals("Addon", streamProviderHeader(first, groupByAddon = true))
        assertNull(streamProviderHeader(second, first, groupByAddon = true))
        assertEquals("Repository · Alpha", streamProviderHeader(plugin, second, groupByAddon = true))
    }

    @Test fun `provider headings follow adjacent decorated source and service pairs`() {
        val first = stream(null, "Blank Curtain", "Nuvio Sources")
            .copy(description = "🧲 Torrentio • ⚡ TorBox • 💾 7.86 GB • FLUX • +1 backup")
        val next = first.copy(description = "Torrentio\u00a0• ⚡️ TorBox • 𝟯.𝟭𝟱\u00a0𝗚𝗕 • Kitsune")
        val secondProvider = next.copy(description = "🔍 MediaFusion • ⚡ TorBox • 𝟴.𝟭 𝗚𝗕")
        val secondService = first.copy(description = "🧲 Torrentio • ⚡ Real-Debrid • 💾 7.86 GB • FLUX")

        assertEquals("Torrentio · TorBox", streamProviderHeader(first))
        assertNull(streamProviderHeader(next, first))
        assertEquals("MediaFusion · TorBox", streamProviderHeader(secondProvider, next))
        assertEquals("Torrentio · Real-Debrid", streamProviderHeader(secondService, first))
        assertEquals("Torrentio · TorBox", streamProviderHeader(first, secondProvider))
        assertEquals("7.86 GB", first.pickerProviderLine()?.size)
        assertEquals(1, first.pickerProviderLine()?.backupCount)
        assertEquals("3.15 GB", next.pickerProviderLine()?.size)
        assertNull(next.pickerProviderLine()?.backupCount)
        assertEquals(
            listOf(first, next, secondProvider, secondService),
            groupStreamsByProvider(listOf(first, secondProvider, next, secondService))
        )
    }

    @Test fun signedCometRowsShowFormatsAndOnlyMatchingDeliveryLinksBecomeBackups() {
        val movie = "You Can See Everything 2026"
        val source = stream(null, movie, "Nuvio Sources").copy(
            description = "☄️ Comet  •  ⚡ TorBox  •  𝟭𝟴.𝟵 𝗚𝗕  •  CHORTLE  •  +1 backup",
            url = "https://example.invalid/first",
            badges = listOf("4K", "Dolby Vision + HDR", "Dolby Atmos", "WEB-DL", "HEVC", "MKV").map { StreamBadge(it) }
        )
        val provider = requireNotNull(source.pickerProviderLine())
        assertEquals(StreamPickerProviderLine("Comet", "TorBox", "18.9 GB", 1, listOf("CHORTLE")), provider)
        assertEquals("Comet · TorBox", streamProviderHeader(source))
        val formats = streamPickerQualityBadges(source.badges).filter { it.kind in headlineFormats }
        assertEquals("4K · Dolby Vision + HDR · Dolby Atmos", source.pickerHeadline(provider, formats))
        assertEquals(listOf(StreamPickerRow(listOf(0), emptyList())), groupStreamPickerRows(listOf(source)))

        val otherSizes = listOf(
            "☄️ Comet  •  ⚡ TorBox  •  𝟭𝟴.𝟲 𝗚𝗕  •  CHORTLE",
            "☄️ Comet  •  ⚡ TorBox  •  𝟮𝟬.𝟬 𝗚𝗕",
            "☄️ Comet  •  ⚡ TorBox  •  𝟴.𝟮𝟱 𝗚𝗕",
            "☄️ Comet  •  ⚡ TorBox  •  𝟭𝟭.𝟵 𝗚𝗕  •  Kitsune"
        ).mapIndexed { index, line -> source.copy(description = line, url = "https://example.invalid/file/$index") }
        assertEquals(listOf("18.6 GB", "20.0 GB", "8.25 GB", "11.9 GB"), otherSizes.map { it.pickerProviderLine()?.size })
        val mirror = source.copy(url = "https://example.invalid/mirror")
        val differentAudio = mirror.copy(badges = source.badges.map { if (it.name == "Dolby Atmos") StreamBadge("Stereo") else it })
        assertEquals(listOf(5), groupStreamPickerRows(listOf(source) + otherSizes + mirror + differentAudio).first().backupIndices)
        assertEquals(false, source.isMatchingPickerBackup(differentAudio))
        assertEquals(true, source.isMatchingPickerBackup(mirror))
    }

    @Test fun diamondDebridMarkerKeepsTheProviderIdentityAndRejectsAnOrdinaryCaption() {
        assertEquals(
            StreamPickerProviderLine("Torrentio", "Real-Debrid", "20.5 GB", null),
            streamPickerProviderLine("🧲 Torrentio  •  💎 Real-Debrid  •  𝟮𝟬.𝟱 𝗚𝗕")
        )
        assertNull(streamPickerProviderLine("☄️ Comet • Real-Debrid • 20.5 GB"))
        assertNull(streamPickerProviderLine("☄️ Comet • 💎 Real-Debrid • feature presentation"))
    }

    @Test fun codecNamesReleaseGroupsAndMovieTitlesCannotClaimAudioLanguages() {
        val movie = directStream("one", details = "AV1tester", filename =
            "The.English.Patient.1996.2160p.WEB-DL.DV.HDR.AV1-AV1tester.mkv"
        ).copy(name = "The English Patient", badges = listOf(StreamBadge("4K"), StreamBadge("DV"), StreamBadge("AV1")))
        val provider = requireNotNull(movie.pickerProviderLine())
        assertEquals(emptyList<String>(), movie.pickerVariantLabels(provider))
        val formats = streamPickerQualityBadges(movie.badges).filter { it.kind in headlineFormats }
        assertEquals("4K · Dolby Vision", movie.pickerHeadline(provider, formats))

        val tagged = movie.copy(behaviorHints = movie.behaviorHints?.copy(
            filename = "The.English.Patient.1996.2160p.ENG.FRE.WEB-DL.mkv"))
        assertEquals(listOf("en", "fr").map(::languageCodeToName), tagged.pickerVariantLabels(provider))
        assertEquals(false, directStream("fr", details = "FR").isMatchingPickerBackup(directStream("de", details = "DE")))
    }

    @Test fun headlineKeepsTheNamedEditionWhenTheFilenameRepeatsOnlyExtended() {
        val stream = directStream("first", details = "Extended Edition",
            filename = "Feature.2026.Extended.Collectors.Edition.2160p.mkv").copy(badges = emptyList())
        assertEquals("Extended Edition", stream.pickerHeadline(requireNotNull(stream.pickerProviderLine()), emptyList()))
        val filenameOnly = directStream("next", filename = "Feature.2026.Extended.Cut.mkv").copy(badges = emptyList())
        assertEquals("Extended Cut", filenameOnly.pickerHeadline(requireNotNull(filenameOnly.pickerProviderLine()), emptyList()))
    }

    @Test fun plainProviderCaptionsProduceCompactBadgesWithoutChangingBackupEligibility() {
        val first = directStream("theatrical", details = "Theatrical",
            filename = "Observatory.Theatrical.2026.2160p.HEVC.SDR.mp4").copy(
            name = "Local 4K SDR",
            description = "Observatory Archive • Local Cache • 4 GB • SDR • AAC 2.0 • Theatrical",
            badges = emptyList()
        )
        val second = first.copy(description = first.description!!.replace("Theatrical", "Extended"))
        assertNull(first.pickerProviderLine())
        val display = requireNotNull(first.pickerDisplayProviderLine())
        assertEquals("4 GB", display.size)
        val badges = first.pickerDisplayQualityBadges(display)
        assertEquals(listOf("4K", "SDR", "AAC 2.0", "HEVC", "MP4"), badges.map { it.label })
        assertEquals("Theatrical", first.pickerHeadline(display, emptyList(), hiddenFormats = badges))
        assertEquals("Observatory Archive · Local Cache", streamProviderHeader(first))
        assertNull(streamProviderHeader(second, first))
        assertEquals(emptyList<Int>(), groupStreamPickerRows(listOf(first, second)).first().backupIndices)
    }

    @Test fun framingAndSpeakerLayoutAreBadgesWhileCutAndDeclaredLanguageRemainInTheHeading() {
        val filename = "Night.Watch.2026.IMAX.Enhanced.2160p.DDP7.1.mkv"
        val source = directStream("imax", details = "IMAX Enhanced • Extended Edition • Audio: en", filename = filename)
            .copy(name = "Watch", badges = emptyList())
        val provider = requireNotNull(source.pickerDisplayProviderLine())
        val chips = source.pickerDisplayQualityBadges(provider, setOf("Night Watch"))
        assertEquals(listOf("4K", "Dolby Digital Plus 7.1", "IMAX Enhanced", "MKV"), chips.map { it.label })
        assertEquals("Extended Edition · ${languageCodeToName("en")}",
            source.pickerHeadline(provider, emptyList(), hiddenFormats = chips))
        assertEquals(filename, source.pickerDisplayFilename())
    }

    @Test fun standaloneLayoutAndOpenMatteOnOrdinarySourcesAreNotRepeatedInTheirCaptions() {
        val source = directStream("plain").copy(name = "Archive 7.1 IMAX", description = "Open Matte • 7.1 • Director's Cut",
            badges = emptyList(), behaviorHints = null)
        val formats = mutableListOf<String>()
        val name = pickerCaption(source.name, emptySet(), formats)
        val description = pickerCaption(source.description, emptySet(), formats)
        val chips = source.pickerDisplayQualityBadges(null, captionFormats = formats)
        assertEquals("Archive", name)
        assertEquals("Director's Cut", description)
        assertEquals(setOf("7.1", "IMAX", "Open Matte"), chips.map { it.label }.toSet())
        assertEquals(3, chips.size)
        val plainProvider = source.copy(name = "Archive", description = "Archive • Cache • 2 GB • 7.1 • IMAX")
        val provider = requireNotNull(plainProvider.pickerDisplayProviderLine())
        val providerChips = plainProvider.pickerDisplayQualityBadges(provider)
        assertEquals(setOf("7.1", "IMAX"), providerChips.map { it.label }.toSet())
        assertEquals("", plainProvider.pickerHeadline(provider, emptyList(), hiddenFormats = providerChips))
    }

    @Test fun titleWordsAndFileSizesDoNotImplyFramingOrSpeakerCount() {
        val title = "IMAX Under the Sea"
        val source = directStream("ocean", filename = "IMAX.Under.the.Sea.2009.1080p.mkv").copy(
            name = title, description = "Archive", badges = emptyList())
        val formats = mutableListOf<String>()
        assertEquals(title, pickerCaption("$title 1080p", setOf(title), formats))
        assertEquals("7.1 GB", pickerCaption("7.1 GB", emptySet(), formats))
        assertEquals(listOf("1080p", "MKV"), source.pickerDisplayQualityBadges(null, setOf(title), formats).map { it.label })
        assertEquals("IMAX", pickerCaption("IMAX", setOf("IMAX"), formats))
    }

    @Test fun genericSourcesIncludeTheirExplicitCutAndLanguageAsBadges() {
        val base = stream(null, "Local 4K SDR")
        for (cut in listOf("Theatrical", "Extended", "Directors Cut", "Collectors Edition", "Final Cut")) {
            val candidate = base.copy(title = null, description = "Observatory Archive • Local Cache • 4 GB • SDR • $cut • English")
            assertNull(candidate.pickerProviderLine())
            assertEquals(listOf("4K", "SDR", cut, languageCodeToName("en")),
                candidate.pickerRowBadges(candidate.pickerDisplayProviderLine(), emptySet()).map { it.label })
        }
        assertEquals(listOf("4K", "SDR"),
            base.copy(title = "The Final Cut of Winter").pickerRowBadges(null, emptySet()).map { it.label })
        val finalCut = directStream("final", details = "Final Cut")
        val collectors = directStream("collectors", details = "Collectors Edition")
        assertEquals(2, groupStreamPickerRows(listOf(finalCut, collectors)).size)
        assertTrue(finalCut.pickerHeadline(finalCut.pickerProviderLine()!!, emptyList()).startsWith("Final Cut"))
    }

    @Test fun alternateFramingAndAccessibleAudioStaySelectableAndCannotBeAutomaticBackups() {
        val main = directStream("main", details = "Mirror").copy(badges = listOf(StreamBadge("1080p")))
        for (label in listOf("IMAX", "Open Matte", "Director Commentary", "Audio Description", "Sign Language")) {
            val alternate = main.copy(url = "https://example.invalid/other",
                description = "Example • ⚡ Service • 3.15 GB • $label")
            assertFalse(main.isMatchingPickerBackup(alternate))
            assertEquals(2, groupStreamPickerRows(listOf(main, alternate)).size)
            assertTrue(alternate.pickerHeadline(requireNotNull(alternate.pickerProviderLine()), emptyList())
                .contains(label, ignoreCase = true))
        }
        val unknown = main.copy(description = "Example • ⚡ Service • 3.15 GB • Alternative regional presentation")
        assertFalse(main.isMatchingPickerBackup(unknown))
        assertTrue(main.isMatchingPickerBackup(main.copy(url = "https://example.invalid/mirror")))

        val tagged = directStream("open", filename = "Film.2026.1080p.Open.Matte.mkv")
        assertTrue(tagged.pickerVariantLabels(requireNotNull(tagged.pickerProviderLine())).contains("Open Matte"))
    }

    @Test fun realDeclaredLanguagesSurviveCodecNameCollisionsAndOverrideFilenameGuesses() {
        val stream = directStream("explicit", audio = "Dolby Atmos", details = "Audio: dv / av")
        val languages = listOf("dv", "av").map(::languageCodeToName)
        assertEquals(languages, stream.pickerVariantLabels(requireNotNull(stream.pickerProviderLine())))
        val declared = mockk<StreamClientResolve> {
            every { this@mockk.stream?.raw?.parsed?.languages } returns listOf("dv", "av", "pt-BR")
            every { this@mockk.stream?.raw?.parsed?.edition } returns null
        }
        val structured = directStream("declared", audio = "Dolby Atmos",
            filename = "Film.2026.2160p.ENG.DV.AV1.mkv").copy(clientResolve = declared)
        assertEquals(languages + languageCodeToName("pt-BR"),
            structured.pickerVariantLabels(requireNotNull(structured.pickerProviderLine())))
    }

    @Test fun `grouped rows keep file size and backup counts without release codes`() {
        assertEquals(
            StreamPickerProviderLine("MediaFusion", "TorBox", "2.9 GB", 2, listOf("RAWR")),
            streamPickerProviderLine("🔍 MediaFusion • ⚡ TorBox • 2.9 GB • RAWR • +𝟮 backups")
        )
        assertNull(streamPickerProviderLine("MediaFusion • ⚡ TorBox • 8.1 GB • G66")?.backupCount)
        assertNull(streamPickerProviderLine("MediaFusion • ⚡ TorBox • 8.1 GB • Backup Group")?.backupCount)
    }

    @Test fun `ordinary captions without a marked pair and a size stay whole`() {
        assertNull(streamPickerProviderLine("Torrentio • TorBox • 7.86 GB • FLUX"))
        assertNull(streamPickerProviderLine("🧲 Torrentio • ⚡ TorBox • Dolby Atmos"))
        assertNull(streamPickerProviderLine("🧲 Torrentio • 7.86 GB"))
    }

    @Test fun `grouping precedes pagination so a provider stays together across page expansion`() {
        val input = (1..120).map { stream(if (it % 2 == 0) "Alpha" else "Zulu", "$it") }
        val grouped = groupStreamsByProvider(input)
        val page = grouped.take(50)
        assertEquals(List(50) { "Alpha" }, page.map { it.pluginSourceName })
        assertNull(streamProviderHeader(grouped[50], page.last()))
        assertEquals("Zulu", streamProviderHeader(grouped[60], grouped[59]))
        assertEquals(grouped, groupStreamsByProvider(grouped))
    }
}
