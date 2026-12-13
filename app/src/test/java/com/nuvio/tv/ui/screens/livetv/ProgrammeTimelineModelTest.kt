package com.nuvio.tv.ui.screens.livetv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ProgrammeTimelineModelTest {
    @Test fun windowProjectionSharesTheSelectedAndVisibleRowUntilTheWindowChanges() {
        val row = GuideRow("local", "Station", entries = listOf(GuideEntry("a", "Morning", 0, 60)))
        val other = GuideRow("other", "Other station", entries = emptyList())
        val projection = GuideWindowCells(listOf(row, other), 90)
        val first = projection.forRow(0, 0)
        projection.forRow(1, 0)
        assertSame(first, projection.forRow(0, 0))
        assertEquals(listOf(GuideCell(30, 60, row.entries.first()), GuideCell(60, 120, null)), projection.forRow(0, 30))
        assertEquals(emptyList<GuideCell>(), projection.forRow(9, 30))
    }

    @Test fun clipsToWindowAndIncludesGapsWithoutChangingProgramIdentity() {
        val early = GuideEntry("early", "Early news", 0, 25, description = "Morning edition")
        val late = GuideEntry("late", "Late news", 75, 125, imageUrl = "local-poster")
        val cells = guideCells(listOf(late, early), 10, 100)

        assertEquals(listOf(GuideCell(10, 25, early), GuideCell(25, 75, null), GuideCell(75, 100, late)), cells)
        assertSame(early, cells.first().program)
        assertSame(late, cells.last().program)
    }

    @Test fun ordersOverlapsByStartAndKeepsSourceOrderForTies() {
        val first = GuideEntry("first", "First", 10, 40)
        val tied = GuideEntry("tied", "Tied start", 10, 60)
        val hidden = GuideEntry("hidden", "Covered", 20, 30)
        val later = GuideEntry("later", "Later", 45, 70)
        assertEquals(
            listOf(
                GuideCell(0, 10, null), GuideCell(10, 40, first), GuideCell(40, 60, tied),
                GuideCell(60, 70, later), GuideCell(70, 80, null),
            ),
            guideCells(listOf(later, first, hidden, tied), 0, 80),
        )
    }

    @Test fun liveChannelNowAndNextAgreeWithProjectedCellsAtEveryOverlapAndBoundary() {
        val programmes = listOf(
            com.nuvio.tv.core.livetv.LiveTvProgram("Later", 45, 70),
            com.nuvio.tv.core.livetv.LiveTvProgram("First", 10, 40),
            com.nuvio.tv.core.livetv.LiveTvProgram("Covered", 20, 30),
            com.nuvio.tv.core.livetv.LiveTvProgram("Tied", 10, 60),
        )
        val cells = guideCells(programmes.map { GuideEntry(it.title, it.title, it.startMillis, it.endMillis) }, 0, 80)
        for (time in 0L until 80L) {
            val index = guideCellAt(cells, time)
            val listing = com.nuvio.tv.core.livetv.nowNextPrograms(programmes, time)
            assertEquals(cells[index].program?.title, listing.now?.title)
            assertEquals(cells.drop(index + 1).firstOrNull { it.program != null }?.program?.title, listing.next?.title)
        }
    }

    @Test fun emptyOrMalformedDataLeavesOnlyTheValidWindow() {
        val invalid = listOf(
            GuideEntry("backwards", "Backwards", 60, 10), GuideEntry("zero", "Zero duration", 50, 50),
            GuideEntry("before", "Before", -10, 10), GuideEntry("after", "After", 100, 130),
        )
        assertEquals(listOf(GuideCell(10, 100, null)), guideCells(invalid, 10, 100))
        assertEquals(listOf(GuideCell(10, 100, null)), guideCells(emptyList(), 10, 100))
        assertEquals(emptyList<GuideCell>(), guideCells(invalid, 100, 100))
        assertEquals(emptyList<GuideCell>(), guideCells(invalid, 101, 100))
        assertEquals(-1, guideCellAt(emptyList(), 50))
    }

    @Test fun rowJumpUsesWallTimeAcrossDistantCellsAndClampsAtBothEnds() {
        val entries = List(128) { index ->
            val start = index * 100L
            GuideEntry(index.toString(), "Programme $index", start, start + 50)
        }
        val cells = guideCells(entries, 0, 12_800)
        assertEquals(0, guideCellAt(cells, Long.MIN_VALUE))
        assertEquals(cells.lastIndex, guideCellAt(cells, Long.MAX_VALUE))
        assertSame(entries[97], cells[guideCellAt(cells, 9_749)].program)
        assertNull(cells[guideCellAt(cells, 9_750)].program)
        assertSame(entries[2], cells[guideCellAt(cells, 200)].program)
    }

    @Test fun kickoffOnlyEntriesHaveBoundedVisualFootprintsAndKeepTheirUnknownEnds() {
        val minute = 60_000L
        val kickoff = GuideEntry("kickoff", "Kickoff", 10 * minute)
        val following = GuideEntry("following", "Following", 20 * minute, 40 * minute)
        fun firstProgram(cells: List<GuideCell>) = cells.first { it.program != null }

        assertEquals(35 * minute, firstProgram(guideCells(listOf(kickoff), 0, 50 * minute)).end)
        assertEquals(15 * minute, firstProgram(guideCells(listOf(kickoff), 0, 15 * minute)).end)
        val clipped = firstProgram(guideCells(listOf(following, kickoff), 0, 50 * minute))
        assertEquals(20 * minute, clipped.end)
        assertSame(kickoff, clipped.program)
        assertNull(clipped.program?.endMillis)
    }
}
