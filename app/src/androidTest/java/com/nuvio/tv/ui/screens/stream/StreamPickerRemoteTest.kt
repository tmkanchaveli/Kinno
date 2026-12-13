package com.nuvio.tv.ui.screens.stream

import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.ViewConfiguration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBadge
import com.nuvio.tv.domain.model.StreamBehaviorHints
import com.nuvio.tv.domain.model.Subtitle
import com.nuvio.tv.ui.components.RefreshFilterChip
import com.nuvio.tv.ui.navigation.pickerReturnKey
import com.nuvio.tv.ui.theme.NuvioTheme
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
class StreamPickerRemoteTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val choices = mutableListOf<Stream>()
    private val primary = Stream(
        name = "Fixture release", title = "Fixture release",
        description = "☄️ Comet • ⚡ TorBox • 𝟭𝟴.𝟵 𝗚𝗕 • CHORTLE • +1 backup",
        url = "https://primary.invalid/movie", ytId = null, infoHash = null, fileIdx = null,
        externalUrl = null, behaviorHints = null, addonName = "Fixture", addonLogo = null,
        badges = listOf(StreamBadge("4K")),
    )

    @Test fun delayedFirstReleaseHasRealFocusOnItsFirstDraw() {
        val publish = mutableStateOf(false)
        val focused = AtomicBoolean()
        val firstDrawFocused = AtomicReference<Boolean?>()
        compose.setContent {
            val input = LocalInputModeManager.current
            LaunchedEffect(input) { input.requestInputMode(InputMode.Keyboard) }
            TestPickerHost {
                if (publish.value) {
                    Box(Modifier.drawWithContent {
                        drawContent()
                        firstDrawFocused.compareAndSet(null, focused.get())
                    }) {
                        StreamsList(
                            streams = listOf(primary), mediaTitles = emptySet(), sharedStream = null, partySource = null,
                            onSharedStreamSelected = { _, _ -> }, onStreamSelected = { _, _, _, _ -> },
                            initialFocusPending = { !focused.get() },
                            onFocusedStreamKeyChanged = { focused.set(it != null) }
                        )
                    }
                }
            }
        }
        compose.runOnIdle { publish.value = true }
        compose.waitUntil(5_000) { firstDrawFocused.get() != null }
        assertEquals(true, firstDrawFocused.get())
        compose.onNode(hasClickAction() and hasText("4K", substring = true)).assertIsFocused()
    }

    @Test fun preferredProviderCanTakeInitialFocusFromAnOffscreenLazyListAnchor() {
        checkProviderPrepend(userNavigates = false)
    }

    @Test fun providerPrependPreservesTheReleaseChosenWithTheRemote() {
        checkProviderPrepend(userNavigates = true)
    }

    private fun checkProviderPrepend(userNavigates: Boolean) {
        fun editions(provider: String, count: Int) = List(count) { index ->
            val title = "$provider edition $index"
            primary.copy(name = provider, title = title, description = title, addonName = provider,
                url = "https://fixture.invalid/$provider/$index",
                behaviorHints = StreamBehaviorHints(null, null, null, null, filename = "$title.mkv"))
        }
        val early = editions("Festival", 12)
        val preferred = editions("Harbor", 120)
        val results = mutableStateOf(early)
        val allowInitial = mutableStateOf(userNavigates)
        val userMoved = mutableStateOf(false)
        val focusedKey = AtomicReference<String?>()
        compose.setContent {
            val input = LocalInputModeManager.current
            LaunchedEffect(input) { input.requestInputMode(InputMode.Keyboard) }
            TestPickerHost {
                StreamsList(
                    streams = results.value, mediaTitles = emptySet(), sharedStream = null, partySource = null,
                    onSharedStreamSelected = { _, _ -> }, onStreamSelected = { stream, _, _, _ -> choices += stream },
                    initialFocusPending = if (allowInitial.value && !userMoved.value) ({ !userMoved.value }) else null,
                    onFocusedStreamKeyChanged = focusedKey::set,
                    onUserNavigatedFromFirstResult = { userMoved.value = true },
                )
            }
        }
        if (userNavigates) {
            compose.waitUntil(5_000) { focusedKey.get() == early.first().pickerReturnKey() }
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN)
            compose.waitUntil(5_000) { focusedKey.get() == early[1].pickerReturnKey() }
        }
        compose.runOnIdle { results.value = preferred + early }
        if (!userNavigates) {
            // The old provider's stable key can anchor the viewport outside the new first page
            // while the opening window cannot yet accept a focus request.
            compose.onNode(hasScrollAction()).performScrollToKey(early.first().pickerReturnKey())
            compose.runOnIdle { allowInitial.value = true }
        }
        val expected = if (userNavigates) early[1] else preferred.first()
        compose.waitUntil(5_000) { focusedKey.get() == expected.pickerReturnKey() }
        compose.waitForIdle()
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.runOnIdle { assertEquals(listOf(expected.url), choices.map { it.url }) }
    }

    @Test fun refreshHasOneButtonActionAndNoToggleState() {
        val clicks = AtomicInteger()
        compose.setContent {
            NuvioTheme {
                RefreshFilterChip(onClick = { clicks.incrementAndGet() }, modifier = Modifier.testTag("refresh_action"))
            }
        }
        compose.onNodeWithTag("refresh_action")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(context.getString(R.string.cd_refresh))))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle { assertEquals(1, clicks.get()) }
    }

    @OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
    @Test fun backWaitsForTheSelectedSubtitleVariantAndFocusesItAfterReordering() {
        fun variant(lang: String) = primary.copy(subtitles = listOf(
            Subtitle(lang, "https://example.invalid/$lang.vtt", lang, "Fixture", null, true)
        ))
        val english = variant("en")
        val french = variant("fr")
        val results = mutableStateOf(listOf(english))
        val restore = mutableStateOf(true)
        val handled = AtomicInteger()
        val selectedIndex = AtomicInteger(-1)
        compose.setContent {
            val input = LocalInputModeManager.current
            LaunchedEffect(input) { input.requestInputMode(InputMode.Keyboard) }
            TestPickerHost {
                StreamsList(
                    streams = results.value, mediaTitles = emptySet(), sharedStream = null, partySource = null,
                    onSharedStreamSelected = { _, _ -> }, onStreamSelected = { stream, _, _, index ->
                        choices += stream
                        selectedIndex.set(index)
                    },
                    focusedStreamIndex = 1, focusedStreamReturnKey = french.pickerReturnKey(),
                    shouldRestoreFocusedStream = restore.value, awaitingProviderResults = true,
                    onRestoreFocusedStreamHandled = { handled.incrementAndGet(); restore.value = false }
                )
            }
        }
        compose.runOnIdle {
            assertEquals(0, handled.get())
            results.value = listOf(french, english)
        }
        compose.waitUntil(5_000) { handled.get() == 1 }
        select(held = false)
        compose.runOnIdle {
            assertEquals(0, selectedIndex.get())
            assertEquals(listOf(french), choices)
        }
    }

    @Test
    fun framingChannelsAndEditionAreIndividualChips() {
        val filename = "Fixture.2026.IMAX.2160p.7.1.mkv"
        val source = primary.copy(
            description = "Comet • ⚡ TorBox • 8 GB • IMAX • 7.1 • Extended Edition",
            behaviorHints = StreamBehaviorHints(null, null, null, null, filename = filename)
        )
        open(listOf(source))
        for (text in listOf("IMAX", "7.1", "Extended Edition", filename)) {
            compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
        }
        compose.onNodeWithText("IMAX ·", substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun noisyProviderCaptionsAreReplacedByBadgesEvenAtLargeText() {
        val title = "Once Upon a Time in Hollywood"
        val rawName = "$title 2019 2160p HDR10 DDP7.1 ENG HEVC-ReleaseGroup"
        val source = primary.copy(
            name = rawName,
            title = title,
            description = "👤 34 • 💾 12.5 GB • Audio: eng, fra • Subtitles: Spanish • Extra provider text",
            badges = emptyList(),
        )
        open(listOf(source), largeText = true, mediaTitles = setOf(title))

        val focus = compose.onNode(hasClickAction() and hasText("4K"))
        focus.assertIsFocused()
        for (badge in listOf("4K", "HDR10", "Dolby Digital Plus 7.1", "English", "French")) {
            compose.onNodeWithText(badge, useUnmergedTree = true).assertIsDisplayed()
        }
        for (raw in listOf(rawName, "Extra provider text", "Subtitles: Spanish", "Spanish")) {
            compose.onNodeWithText(raw, substring = true, useUnmergedTree = true).assertDoesNotExist()
        }
        select(held = false)
        compose.runOnIdle { assertEquals(listOf(source), choices) }
    }

    @Test
    fun selectedReleaseReadoutChangesWithoutRepeatingFilenamesOrMovingRows() {
        val firstName = "Film.HDR.HEVC.mkv"
        val nextName = "Film.HD.AVC.mp4"
        val hints = StreamBehaviorHints(null, null, null, null, filename = firstName)
        val first = primary.copy(behaviorHints = hints, badges = listOf(StreamBadge("4K"), StreamBadge("HEVC"), StreamBadge("MKV")))
        val second = primary.copy(url = "https://other.invalid/movie", behaviorHints = hints.copy(filename = nextName),
            badges = listOf(StreamBadge("1080p"), StreamBadge("AVC"), StreamBadge("MP4")))
        val mirror = first.copy(url = "https://mirror.invalid/movie")
        open(listOf(first, mirror, second))
        val footer = compose.onNodeWithTag("stream_selected_details", useUnmergedTree = true)
        val inFooter = hasAnyAncestor(hasTestTag("stream_selected_details"))
        compose.onNode(hasText(firstName) and inFooter, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(nextName).assertDoesNotExist()
        compose.onNode(hasText(context.getString(R.string.cd_stream_info)) and inFooter,
            useUnmergedTree = true).assertIsDisplayed()
        compose.onNode(hasText("HEVC") and !inFooter, useUnmergedTree = true).assertIsDisplayed()
        compose.onNode(hasText("H.264") and !inFooter, useUnmergedTree = true).assertIsDisplayed()
        compose.onNode(hasText("HEVC", substring = true) and inFooter and !hasText(firstName),
            useUnmergedTree = true).assertDoesNotExist()
        val bounds = footer.getUnclippedBoundsInRoot()
        val primaryCard = compose.onNode(hasClickAction() and hasText("4K", substring = true))
        val nextCard = compose.onNode(hasClickAction() and hasText("1080p", substring = true))
        val firstBounds = primaryCard.getUnclippedBoundsInRoot()
        val nextBounds = nextCard.getUnclippedBoundsInRoot()
        compose.onNodeWithText(context.getString(R.string.stream_hold_ok_for_backups)).assertIsDisplayed()
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.waitForIdle()
        compose.onNode(hasText(nextName) and inFooter, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(firstName).assertDoesNotExist()
        assertEquals(bounds, footer.getUnclippedBoundsInRoot())
        assertEquals(firstBounds, primaryCard.getUnclippedBoundsInRoot())
        assertEquals(nextBounds, nextCard.getUnclippedBoundsInRoot())
        compose.runOnIdle { assertTrue(choices.isEmpty()) }
    }

    @Test
    fun selectingBeforeTheNextFrameUsesTheNewRowAndSkipsStaleReadouts() {
        val hints = StreamBehaviorHints(null, null, null, null, filename = "First.mkv")
        val first = primary.copy(behaviorHints = hints)
        val second = primary.copy(url = "https://other.invalid/movie", behaviorHints = hints.copy(filename = "Second.mkv"))
        val delivered = mutableListOf<Pair<Int, Long>>()
        open(listOf(first, second), observeKey = {
            if (it.keyCode == KeyEvent.KEYCODE_DPAD_CENTER) delivered += it.action to it.downTime
        })
        val inFooter = hasAnyAncestor(hasTestTag("stream_selected_details"))
        compose.onNode(hasText("First.mkv") and inFooter, useUnmergedTree = true).assertIsDisplayed()

        compose.mainClock.autoAdvance = false
        try {
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN)
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP)
            compose.mainClock.advanceTimeBy(100)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.runOnIdle {
            android.util.Log.i("StreamPickerRemoteTest", "Center action and downTime: $delivered")
            assertEquals("Delivered Center events $delivered", listOf(second), choices)
        }
        compose.onNode(hasText("First.mkv") and inFooter, useUnmergedTree = true).assertIsDisplayed()
        compose.onNode(hasText("Second.mkv") and inFooter, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun independentlyTimestampedReleaseRequiresItsOwnActiveKey() {
        open(listOf(primary))
        val pressedAt = SystemClock.uptimeMillis() - 5
        fun send(code: Int, action: Int, timestamp: Long) {
            val eventTime = if (action == KeyEvent.ACTION_DOWN) pressedAt else pressedAt + 5
            instrumentation.sendKeySync(KeyEvent(timestamp, eventTime, action, code,
                0, 0, -1, 0, 0, InputDevice.SOURCE_DPAD))
        }
        send(KeyEvent.KEYCODE_ENTER, KeyEvent.ACTION_DOWN, pressedAt)
        send(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.ACTION_UP, pressedAt)
        compose.runOnIdle { assertTrue(choices.isEmpty()) }
        send(KeyEvent.KEYCODE_ENTER, KeyEvent.ACTION_UP, pressedAt - 1)
        send(KeyEvent.KEYCODE_ENTER, KeyEvent.ACTION_UP, pressedAt - 1)
        compose.runOnIdle { assertEquals(listOf(primary), choices) }
    }

    @Test
    fun largeTextWrapsFilenameAndHeldOkReadsLongReleaseBeforePlayback() {
        val shortName = "Inception.2010.2160p.DV.HDR.Atmos.English.French.mkv"
        val longName = "Inception." + "Restored.Extended.Edition.".repeat(7) + "1080p.Commentary.Final.mkv"
        val first = primary.copy(behaviorHints = StreamBehaviorHints(null, null, null, null, filename = shortName))
        val second = primary.copy(url = "https://other.invalid/video",
            behaviorHints = first.behaviorHints?.copy(filename = longName), badges = listOf(StreamBadge("1080p")))
        open(listOf(first, second), largeText = true)
        val shortLayout = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(shortName, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(shortLayout) }
        assertEquals(2, shortLayout.single().lineCount)
        assertTrue(!shortLayout.single().hasVisualOverflow)

        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText(longName, useUnmergedTree = true).assertIsDisplayed()
        select(held = true)
        val fullLayout = mutableListOf<TextLayoutResult>()
        compose.onNode(hasAnyAncestor(isDialog()) and hasText(longName), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(fullLayout) }
        assertTrue(fullLayout.single().lineCount > 2)
        assertEquals(longName.length, fullLayout.single().getLineEnd(fullLayout.single().lineCount - 1))
        assertTrue(!fullLayout.single().hasVisualOverflow)
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.onNode(isDialog()).assertDoesNotExist()
        compose.onNode(hasClickAction() and hasText("1080p", substring = true)).assertIsFocused()
        compose.runOnIdle { assertTrue(choices.isEmpty()) }
        select(held = false)
        compose.runOnIdle { assertEquals(listOf(second), choices) }
    }

    @Test fun immediateOkAfterClosingFilenamePlaysTheSameEdition() {
        checkFilenameReturn(ProviderChange.NONE)
    }

    @Test fun immediateOkAfterClosingFilenamePlaysTheSameEditionAfterReordering() {
        checkFilenameReturn(ProviderChange.REORDER)
    }

    @Test fun withdrawnEditionClearsTheSheetAndReturnsToRefreshEvenIfItReappears() {
        checkFilenameReturn(ProviderChange.WITHDRAW_AND_RETURN)
    }

    private enum class ProviderChange { NONE, REORDER, WITHDRAW_AND_RETURN }

    @OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
    private fun checkFilenameReturn(change: ProviderChange) {
        fun edition(name: String, address: String) = primary.copy(
            name = "Observatory", title = "Observatory", description = name, url = address,
            behaviorHints = StreamBehaviorHints(null, null, null, null,
                filename = "Observatory." + "$name.".repeat(12) + "2160p.mkv")
        )
        val theatrical = edition("Theatrical", "https://fixture.invalid/theatrical")
        val extended = edition("Extended", "https://fixture.invalid/extended")
        val results = mutableStateOf(listOf(theatrical, extended))
        val selected = mutableListOf<Pair<Stream, Int>>()
        val focusedKey = java.util.concurrent.atomic.AtomicReference<String?>()
        val refresh = FocusRequester()
        val refreshClicks = AtomicInteger()
        compose.setContent {
            val input = LocalInputModeManager.current
            LaunchedEffect(input) { input.requestInputMode(InputMode.Keyboard) }
            val display = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(display.density, 2f)) {
                TestPickerHost {
                    Box(Modifier.width(600.dp)) {
                        StreamsList(
                            streams = results.value, mediaTitles = setOf("Observatory"),
                            sharedStream = null, partySource = null, onSharedStreamSelected = { _, _ -> },
                            onStreamSelected = { stream, _, _, index -> selected += stream to index },
                            initialFocusPending = { focusedKey.get() == null }, onFocusedStreamKeyChanged = focusedKey::set,
                            onReleaseUnavailable = { refresh.requestFocus() }
                        )
                        if (change == ProviderChange.WITHDRAW_AND_RETURN) {
                            Box(Modifier.size(48.dp).focusRequester(refresh).clickable { refreshClicks.incrementAndGet() })
                        }
                    }
                }
            }
        }
        compose.waitUntil(5_000) { focusedKey.get() == theatrical.pickerReturnKey() }
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.waitUntil(5_000) { focusedKey.get() == extended.pickerReturnKey() }
        select(held = true)
        val filename = requireNotNull(extended.behaviorHints?.filename)
        compose.onNode(hasAnyAncestor(isDialog()) and hasText(filename), useUnmergedTree = true).assertIsDisplayed()
        if (change == ProviderChange.WITHDRAW_AND_RETURN) {
            compose.runOnIdle { results.value = listOf(theatrical) }
            compose.onNode(isDialog()).assertDoesNotExist()
            compose.runOnIdle { results.value = listOf(extended, theatrical) }
            compose.onNode(isDialog()).assertDoesNotExist()
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
            compose.runOnIdle {
                assertEquals(1, refreshClicks.get())
                assertTrue(selected.isEmpty())
            }
            return
        }
        if (change == ProviderChange.REORDER) {
            compose.runOnIdle { results.value = listOf(extended, theatrical) }
            compose.onNode(hasAnyAncestor(isDialog()) and hasText(filename), useUnmergedTree = true).assertIsDisplayed()
        }
        compose.runOnIdle { assertTrue(selected.isEmpty()) }
        // No idle, focus assertion, or delay between the two actual Android key sequences.
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.runOnIdle {
            assertEquals(listOf(extended to if (change == ProviderChange.REORDER) 0 else 1), selected)
            assertEquals(extended.pickerReturnKey(), focusedKey.get())
        }
    }

    @Test
    fun clippedFilenameAndBackupsOfferOneHoldHintAtLargeType() {
        val filename = "Release." + "Extended.Archive.Edition.".repeat(8) + "Final.mkv"
        val hints = StreamBehaviorHints(null, null, null, null, filename = filename)
        val first = primary.copy(behaviorHints = hints)
        val backup = first.copy(url = "https://mirror.invalid/video")
        open(listOf(first, backup), largeText = true)
        val hint = context.getString(R.string.stream_hold_ok_for_backups)
        compose.onNodeWithText(hint).assertIsDisplayed()
        compose.onNode(hasText(hint) and hasAnyAncestor(hasTestTag("stream_selected_details")),
            useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun accessibleLongClickOpensTheFilenameWithoutSelectingPlayback() {
        val filename = "Accessible.1080p.Commentary.mkv"
        val stream = primary.copy(behaviorHints = StreamBehaviorHints(null, null, null, null, filename = filename))
        open(listOf(stream))
        val release = compose.onNode(hasClickAction() and hasText("4K", substring = true))
        release.assertIsFocused().performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onNodeWithTag("stream_full_filename", useUnmergedTree = true).assertIsDisplayed()
        compose.onNode(hasAnyAncestor(isDialog()) and hasText(filename), useUnmergedTree = true).assertIsDisplayed()
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        release.assertIsFocused()
        compose.runOnIdle { assertTrue(choices.isEmpty()) }
    }

    @Test
    fun advertisedOnlyHoldDoesNotLaunchAndOrdinarySelectStillPlays() {
        open(listOf(primary))
        compose.onNodeWithText("+1 backup", substring = true).assertDoesNotExist()
        compose.onNodeWithText(context.resources.getQuantityString(R.plurals.stream_backups, 1, 1)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.stream_hold_ok_for_backups)).assertDoesNotExist()
        select(held = true)
        compose.onNodeWithText(context.getString(R.string.stream_backups_title)).assertDoesNotExist()
        compose.runOnIdle { assertTrue(choices.isEmpty()) }
        select(held = false)
        compose.runOnIdle { assertEquals(listOf(primary), choices) }
    }

    @Test fun selectingOneVideoDeliversBothSameLanguageCaptionFiles() {
        fun track(id: String) = com.nuvio.tv.domain.model.Subtitle(
            id, "https://example.invalid/$id.vtt", "en", "Fixture", null, true
        )
        val first = primary.copy(subtitles = listOf(track("full")))
        val second = primary.copy(subtitles = listOf(track("sdh")))
        open(listOf(first, second, second))
        select(held = false)
        compose.runOnIdle {
            assertEquals(listOf("full", "sdh"), choices.single().subtitles.map { it.id })
        }
    }

    @Test
    fun heldCenterOpensActualMirrorsAndOnlyANewClickSelectsTheBackup() {
        val backup = primary.copy(url = "https://mirror.invalid/movie")
        open(listOf(primary, backup))
        compose.onNodeWithText(context.getString(R.string.stream_hold_ok_for_backups)).assertIsDisplayed()
        select(held = true)
        compose.onNodeWithText(context.getString(R.string.stream_backups_title)).assertIsDisplayed()
        compose.runOnIdle { assertTrue(choices.isEmpty()) }
        select(held = false)
        compose.runOnIdle { assertEquals(listOf(backup), choices) }
    }

    @OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
    private fun open(
        streams: List<Stream>,
        largeText: Boolean = false,
        mediaTitles: Set<String> = emptySet(),
        observeKey: (KeyEvent) -> Unit = {},
    ) {
        val focused = AtomicBoolean()
        compose.setContent {
            val input = LocalInputModeManager.current
            LaunchedEffect(input) { input.requestInputMode(InputMode.Keyboard) }
            val display = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides if (largeText) Density(display.density, 2f) else display) {
                TestPickerHost {
                    Box((if (largeText) Modifier.width(600.dp) else Modifier).onPreviewKeyEvent {
                        observeKey(it.nativeKeyEvent)
                        false
                    }) {
                        StreamsList(
                            streams = streams, mediaTitles = mediaTitles, sharedStream = null, partySource = null,
                            onSharedStreamSelected = { _, _ -> }, onStreamSelected = { stream, _, _, _ -> choices += stream },
                            initialFocusPending = { !focused.get() }, onFocusedStreamKeyChanged = { focused.set(it != null) }
                        )
                    }
                }
            }
        }
        compose.waitUntil(5_000) { focused.get() }
    }

    private fun select(held: Boolean) {
        val downTime = SystemClock.uptimeMillis()
        fun send(action: Int, repeat: Int = 0, flags: Int = 0) = instrumentation.sendKeySync(
            KeyEvent(downTime, SystemClock.uptimeMillis(), action, KeyEvent.KEYCODE_DPAD_CENTER,
                repeat, 0, -1, 0, flags, InputDevice.SOURCE_DPAD)
        )
        send(KeyEvent.ACTION_DOWN)
        try {
            if (held) {
                SystemClock.sleep(ViewConfiguration.getLongPressTimeout() + 75L)
                send(KeyEvent.ACTION_DOWN, 1, KeyEvent.FLAG_LONG_PRESS)
            }
        } finally {
            send(KeyEvent.ACTION_UP)
        }
        compose.waitForIdle()
    }

    @Composable
    private fun TestPickerHost(content: @Composable () -> Unit) {
        NuvioTheme { StreamReleaseHost(content) }
    }
}
