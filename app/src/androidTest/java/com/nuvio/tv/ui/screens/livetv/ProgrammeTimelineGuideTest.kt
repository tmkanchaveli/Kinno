@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.nuvio.tv.ui.screens.livetv

import androidx.compose.runtime.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.R
import com.nuvio.tv.core.livetv.LiveTvState
import com.nuvio.tv.ui.theme.NuvioTheme
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProgrammeTimelineGuideTest {
    @get:Rule val compose = createComposeRule()
    private val start = java.util.Calendar.getInstance().apply {
        set(2026, 10, 18, 18, 0, 0)
        set(java.util.Calendar.MILLISECOND, 0)
    }.timeInMillis
    private fun entry(id: String, name: String, a: Int, b: Int?) =
        GuideEntry(id, name, start + a * 60_000L, b?.let { start + it * 60_000L })

    private fun backButton() = compose.onNode(hasClickAction() and hasAnyAncestor(hasTestTag("timeline_back")))

    @Test fun unequalProgrammeLengthsPreserveTimeAndWindowThroughDetailReturn() {
        val station = GuideRow("de", "DAZN 2 Germany", entries = listOf(
            entry("league", "Nations League", 0, 45), entry("goals", "LaLiga Top Goals", 45, 60),
            entry("next", "Nations League", 60, 120)))
        val long = GuideRow("match", "Sports 8", entries = listOf(entry("football", "Estonia vs Bulgaria", 0, 120)))
        var guideOpen by mutableStateOf(true)
        var saved: GuidePosition? = null
        val now by mutableLongStateOf(start + 15 * 60_000L)
        compose.setContent { NuvioTheme {
            if (guideOpen) ProgrammeTimelineGuideWithAnchor("Sports guide", listOf(station, long), now,
                station.id, {}, onActivate = { _, _, position -> saved = position; guideOpen = false },
                restoredPosition = saved)
        } }
        fun requestGrid() = compose.onNodeWithTag("timeline_grid").performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        fun press(key: Key) = compose.onRoot().performKeyInput { pressKey(key) }
        fun left(tag: String) = compose.onNodeWithTag(tag, true).getUnclippedBoundsInRoot().left.value
        requestGrid()
        val first = left("timeline_cell_de_0")
        val goals = left("timeline_cell_de_1")
        assertEquals("Now is 15 minutes from the start of the 45-minute programme",
            first + (goals - first) / 3, left("timeline_now"), 2f)
        compose.onNodeWithTag("timeline_now_label", true).assertIsDisplayed()
        press(Key.DirectionRight); press(Key.DirectionDown)
        compose.onNodeWithTag("timeline_cell_match_0", true).assertIsSelected()
        press(Key.DirectionCenter)
        compose.runOnIdle {
            assertEquals(start + 45 * 60_000L, saved?.time)
            assertEquals(start, saved?.windowStart)
            guideOpen = true
        }
        requestGrid(); press(Key.DirectionUp)
        compose.onNodeWithTag("timeline_cell_de_1", true).assertIsSelected()
        compose.onNodeWithTag("timeline_preview_title", true).assertTextEquals("LaLiga Top Goals")
        assertEquals(goals, left("timeline_cell_de_1"), 0.1f)
    }

    @Test fun nowLabelTakesPrecedenceAtHalfHourAndMirrorsWithTheRuler() {
        val row = GuideRow("news", "News", entries = listOf(entry("news", "News", 0, 150)))
        val direction = mutableStateOf(LayoutDirection.Ltr)
        compose.setContent { CompositionLocalProvider(LocalLayoutDirection provides direction.value) {
            NuvioTheme { ProgrammeTimelineGuide("Guide", listOf(row), start, row.id, {}, { _, _ -> }) }
        } }
        val marker = compose.onNodeWithTag("timeline_now", true)
        val label = compose.onNodeWithTag("timeline_now_label", true)
        val axis = compose.onNodeWithTag("timeline_ruler", true)
        label.assertIsDisplayed()
        compose.onNodeWithTag("timeline_tick_0", true).assertIsNotDisplayed()
        assertEquals(axis.getUnclippedBoundsInRoot().left.value, marker.getUnclippedBoundsInRoot().left.value, 2f)
        compose.runOnIdle { direction.value = LayoutDirection.Rtl }
        label.assertIsDisplayed()
        compose.onNodeWithTag("timeline_tick_0", true).assertIsNotDisplayed()
        assertEquals(axis.getUnclippedBoundsInRoot().right.value, marker.getUnclippedBoundsInRoot().right.value, 2f)
    }

    @Test fun timescaleFocusGapsPagesAndDataChanges() {
        val news = GuideRow("news", "News", entries = listOf(
            entry("lead", "Evening Report", -10, 20), entry("world", "World Tonight", 20, 60),
            entry("business", "Business Review", 60, 150)))
        val culture = GuideRow("culture", "Culture", entries = listOf(
            entry("exhibition", "Inside the Gallery", 5, 25), entry("film", "The Studio", 50, 115)))
        val sports = GuideRow("sports", "Sports", entries = listOf(entry("game", "United v City", 0, null),
            entry("replay", "Weekend Review", 40, 120)))
        var rows by mutableStateOf(listOf(news, culture, sports, GuideRow("empty", "Local TV", entries = emptyList())))
        val activated = mutableListOf<Pair<String, String?>>()
        var back = false
        lateinit var mode: InputModeManager
        compose.setContent { NuvioTheme {
            mode = LocalInputModeManager.current
            ProgrammeTimelineGuide("Guide", rows, start + 10 * 60_000L, "news", { back = true },
                { row, cell -> activated += row.id to cell?.id })
        } }
        compose.runOnIdle { mode.requestInputMode(InputMode.Keyboard) }
        compose.waitUntil(5000) { runCatching { compose.onNodeWithTag("timeline_grid").assertIsFocused(); true }.getOrDefault(false) }
        compose.onNodeWithTag("timeline_cell_news_0", true).assertIsSelected()
        val first = compose.onNodeWithTag("timeline_cell_news_0", true).getUnclippedBoundsInRoot()
        val second = compose.onNodeWithTag("timeline_cell_news_1", true).getUnclippedBoundsInRoot()
        assertEquals("40 minutes should take twice the width of the clipped 20 minutes",
            2.0, (second.right - second.left).value.toDouble() / (first.right - first.left).value, 0.05)
        compose.onNodeWithTag("timeline_now").assertIsDisplayed()
        val file = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "timeline-proof/live-tv-guide.png")
        file.parentFile?.mkdirs()
        val snapshot = compose.onRoot().captureToImage().asAndroidBitmap()
        file.outputStream().use { assertTrue(snapshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        fun press(key: Key) { compose.onRoot().performKeyInput { pressKey(key) } }
        press(Key.DirectionRight) // 18:20
        press(Key.DirectionDown)  // Same wall-clock time, inside the exhibition.
        compose.onNodeWithTag("timeline_cell_culture_1", true).assertIsSelected()
        press(Key.DirectionCenter)
        press(Key.DirectionRight) // 18:25, the gap before the next show.
        press(Key.DirectionCenter)
        compose.runOnIdle { assertEquals(listOf("culture" to "exhibition", "culture" to null), activated) }
        compose.runOnIdle { rows = listOf(news, culture.copy(entries = listOf(entry("new", "Schedule update", 0, 70)))) }
        compose.onNodeWithTag("timeline_cell_culture_0", true).assertIsSelected()
        press(Key.DirectionCenter)
        compose.runOnIdle { assertEquals("culture" to "new", activated.last()) }
        press(Key.DirectionUp)
        press(Key.DirectionRight)
        press(Key.DirectionRight)
        compose.onNodeWithTag("timeline_grid").assertIsFocused()
        backButton().performClick()
        compose.runOnIdle { assertTrue(back) }
    }

    @Test fun emptyGuideOffersSourceSetupOrClearFiltersAndFocusMovesToTheResult() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var rows by mutableStateOf(emptyList<GuideRow>())
        var hasChannels by mutableStateOf(false)
        var openedSources = 0
        var cleared = 0
        lateinit var mode: InputModeManager
        compose.setContent { NuvioTheme {
            mode = LocalInputModeManager.current
            val empty = liveGuideEmptyState(LiveTvState(ready = true), hasChannels, searchPending = false,
                onSources = { openedSources++ }, onClearFilters = {
                    cleared++
                    rows = listOf(GuideRow("local", "Local TV", entries = emptyList()))
                })
            ProgrammeTimelineGuideWithAnchor("Guide", rows, start, null, {}, { _, _, _ -> }, emptyState = empty)
        } }
        compose.runOnIdle { mode.requestInputMode(InputMode.Keyboard) }
        val action = compose.onNode(hasClickAction() and hasAnyAncestor(hasTestTag("timeline_recovery")))
        fun press(key: Key) = compose.onRoot().performKeyInput { pressKey(key) }
        action.assertTextEquals(context.getString(R.string.livetv_add_source))
            .performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        press(Key.DirectionUp)
        backButton().assertIsFocused()
        press(Key.DirectionDown)
        action.assertIsFocused()
        press(Key.DirectionCenter)
        compose.runOnIdle { assertEquals(1, openedSources); assertEquals(0, cleared); hasChannels = true }
        action.assertTextEquals(context.getString(R.string.kinno_library_clear_filters)).assertIsFocused()
        press(Key.DirectionCenter)
        compose.runOnIdle { assertEquals(1, openedSources); assertEquals(1, cleared) }
        compose.onNodeWithTag("timeline_recovery").assertDoesNotExist()
        compose.onNodeWithTag("timeline_grid").assertIsFocused()
    }

    @Test fun noChannelsProvidesAnAccessibleExitAndAnUnscheduledChannelRetainsItsIdentity() {
        var rows by mutableStateOf(emptyList<GuideRow>())
        var activated: Pair<String, String?>? = null
        var exits = 0
        compose.setContent { NuvioTheme {
            ProgrammeTimelineGuide("Guide", rows, start, null, { exits++ },
                { row, cell -> activated = row.id to cell?.id })
        } }
        backButton().assertHasClickAction().performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        backButton().assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(1, exits) }
        compose.onNodeWithTag("timeline_grid").assertDoesNotExist()
        compose.runOnIdle { rows = listOf(GuideRow("local", "Local TV", entries = emptyList())) }
        compose.onNodeWithTag("timeline_cell_local_0", true).performClick()
        compose.runOnIdle { assertEquals("local" to null, activated) }
    }

    @Test fun fastMovementDoesNotStartIntermediateProgrammeArtwork() {
        val row = GuideRow("news", "News", entries = listOf(
            entry("one", "Bulletin", 0, 15).copy(imageUrl = "file:///missing-guide-art/one"),
            entry("two", "Headlines", 15, 30).copy(imageUrl = "file:///missing-guide-art/two"),
            entry("three", "World news", 30, 60).copy(imageUrl = "file:///missing-guide-art/three")))
        compose.mainClock.autoAdvance = false
        compose.setContent { NuvioTheme { ProgrammeTimelineGuide("Guide", listOf(row), start, row.id, {}, { _, _ -> }) } }
        compose.mainClock.advanceTimeBy(64)
        compose.onNodeWithTag("timeline_grid").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus) { it() }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.mainClock.advanceTimeBy(64)
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.mainClock.advanceTimeBy(128)
        compose.onNodeWithTag("timeline_selected_artwork", true).assertDoesNotExist()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithTag("timeline_selected_artwork", true).assertExists()
        compose.mainClock.autoAdvance = true
    }

    @Test fun accessibilityPagesMirrorTheTimeAxisInRtlAndRestoreTheOriginalWindow() {
        val row = GuideRow("all", "Station", entries = listOf(entry("long", "Coverage", 0, 240)))
        compose.setContent { CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            NuvioTheme { ProgrammeTimelineGuide("Guide", listOf(row), start, row.id, {}, { _, _ -> }) }
        } }
        val grid = compose.onNodeWithTag("timeline_grid")
        compose.waitUntil(5000) { grid.fetchSemanticsNode().config.contains(SemanticsActions.PageLeft) }
        grid.assert(SemanticsMatcher.keyNotDefined(SemanticsActions.PageRight))
        grid.performSemanticsAction(SemanticsActions.PageLeft) { assertTrue(it()) }
        compose.onNodeWithTag("timeline_now").assertDoesNotExist()
        grid.performSemanticsAction(SemanticsActions.PageRight) { assertTrue(it()) }
        compose.onNodeWithTag("timeline_now").assertIsDisplayed()
        grid.assert(SemanticsMatcher.keyNotDefined(SemanticsActions.PageRight))
    }

    @Test fun selectedProgrammeWrapsBeforeItsSynopsisAndKeepsItsAirtime() {
        val title = "UEFA Nations League Highlights from the European Qualifiers"
        val row = GuideRow("sports", "Sports", entries = listOf(
            entry("qualifiers", title, 0, 15).copy(description = "Highlights from today's matches.")))
        compose.setContent { NuvioTheme { ProgrammeTimelineGuide("Sports guide", listOf(row), start, row.id, {}, { _, _ -> }) } }
        val titleNode = compose.onNodeWithTag("timeline_preview_title", useUnmergedTree = true)
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        titleNode.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals(2, layouts.single().lineCount)
        assertFalse(layouts.single().hasVisualOverflow)
        val time = compose.onNodeWithTag("timeline_preview_time", useUnmergedTree = true).assertIsDisplayed()
        assertTrue(time.getUnclippedBoundsInRoot().top >= titleNode.getUnclippedBoundsInRoot().bottom)
    }

    @Test fun enlargedTextKeepsPreviewInsideItsBudgetAndFullDescriptionAccessible() {
        val description = "Interviews from the national exhibition."
        val row = GuideRow("local", "Station", entries = listOf(entry("arts", "Arts", 0, 45).copy(description = description)))
        compose.setContent {
            val nativeDensity = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(nativeDensity, 2f)) {
                NuvioTheme { Box(Modifier.fillMaxWidth().height(320.dp)) {
                    ProgrammeTimelineGuide("Guide", listOf(row), start, row.id, {}, { _, _ -> })
                } }
            }
        }
        val preview = compose.onNodeWithTag("timeline_preview", true).getUnclippedBoundsInRoot()
        assertTrue(preview.bottom - preview.top <= 107.dp)
        for (tag in listOf("timeline_preview_title", "timeline_preview_time")) {
            val bounds = compose.onNodeWithTag(tag, true).getUnclippedBoundsInRoot()
            assertTrue(bounds.bottom > bounds.top && bounds.top >= preview.top && bounds.bottom <= preview.bottom)
        }
        compose.onNodeWithTag("timeline_preview_info", true).assertContentDescriptionContains(description, substring = true)
        compose.onNodeWithTag("timeline_grid").assertIsDisplayed()
    }
}
