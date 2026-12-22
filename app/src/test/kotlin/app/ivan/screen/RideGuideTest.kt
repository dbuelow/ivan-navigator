package app.ivan.screen

import app.ivan.core.gpx.Waypoint
import app.ivan.core.nav.Ahead
import app.ivan.core.nav.ClimbAhead
import app.ivan.core.nav.FuelStation
import app.ivan.core.nav.Obstacle
import app.ivan.core.nav.ObstacleKind
import app.ivan.core.nav.TrackMatch
import app.ivan.core.nav.WaypointAhead
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RideGuideTest {
    @Test
    fun `split view - guide left in landscape, on top in portrait, 40 percent, only while a track is followed`() {
        assertEquals(SplitLayout(GuideSide.START, 384f), splitLayout(960f, 540f, on = true, following = true))  // X72 landscape
        assertEquals(SplitLayout(GuideSide.TOP, 384f), splitLayout(540f, 960f, on = true, following = true))  // X72 portrait
        assertEquals(GuideSide.START, splitLayout(806f, 360f, on = true, following = true)?.side)  // phone landscape
        assertNull(splitLayout(960f, 540f, on = false, following = true), "switched off")
        assertNull(splitLayout(960f, 540f, on = true, following = false), "no track followed: nothing to guide – full map")
        assertNull(splitLayout(0f, 0f, on = true, following = true), "not measured yet")
        assertEquals(GuideSide.TOP, splitLayout(600f, 600f, on = true, following = true)?.side, "square counts as portrait")
    }

    private fun ahead(kind: ObstacleKind, label: String, m: Double) = Ahead(Obstacle(kind, 0.0, 0.0, label), m, 0.0)

    @Test
    fun `guide fields keep their places and show a dash for nothing ahead`() {
        val empty = guideCells(null, null, null, null)
        assertEquals(listOf("Gate · barrier · ford", "Fuel", "Waypoint", "Climb ahead"), empty.map { it.label })
        assertEquals(listOf("–", "–", "–", "–"), empty.map { it.value })
        assertEquals(setOf(CellTone.EMPTY), empty.map { it.tone }.toSet())

        val full = guideCells(
            ahead(ObstacleKind.GATE, "Gate", 1234.0),
            Ahead(FuelStation(0.0, 0.0, "Station"), 23_400.0, 400.0),
            WaypointAhead(Waypoint(0.0, 0.0, "CAMPING_Mirjam +386 40 262 040.", null), 14_200.0),
            ClimbAhead(820.4, 639.6),
        )
        assertEquals(GuideCell("Gate", "1.2 km", CellTone.GATE), full[0])
        assertEquals(GuideCell("Fuel (+0.4 km)", "23 km", CellTone.NORMAL), full[1])
        assertEquals(GuideCell("CAMPING Mirjam", "14 km", CellTone.NORMAL), full[2])
        assertEquals(GuideCell("Climb ahead", "↑820 ↓640 m", CellTone.NORMAL, short = "Climb"), full[3])
    }

    @Test
    fun `guide fields - barrier and ford, fuel on the track, unnamed waypoint, flat climb`() {
        val c = guideCells(
            ahead(ObstacleKind.BARRIER, "Barrier", 240.0), Ahead(FuelStation(0.0, 0.0, null), 5_000.0, 50.0),
            WaypointAhead(Waypoint(0.0, 0.0, null, null), 900.0), ClimbAhead(4.0, 9.0),
        )
        assertEquals(GuideCell("Barrier", "240 m", CellTone.BARRIER), c[0])
        assertEquals("Fuel", c[1].label, "a detour under 100 m is not worth a note")
        assertEquals("Waypoint", c[2].label)
        assertEquals(GuideCell("Climb ahead", "–", CellTone.EMPTY, short = "Climb"), c[3], "less than 10 m up and down is flat")
        assertEquals(GuideCell("Ford", "50 m", CellTone.FORD), guideCells(ahead(ObstacleKind.FORD, "ford", 50.0), null, null, null)[0])
    }

    @Test
    fun `progress line - distance left, done and share`() {
        fun m(done: Double, left: Double) = TrackMatch(0.0, 0.0, left, done, 0.0, 0.0, false, 0.0, 0.0)
        assertEquals("312 km" to "74 km done · 19 %", guideProgress(m(74_000.0, 312_000.0)))
        assertEquals("0.0 km" to "0.0 km done · 0 %", guideProgress(m(0.0, 0.0)), "empty track: no division by zero")
        assertEquals("0.5 km" to "386 km done · 100 %", guideProgress(m(386_000.0, 500.0)))
    }

    // Heights as on a phone (dp = px here): header 41, two rows of fields 62, progress 57 with bar, 46 without
    private fun fit(height: Int, header: Int = 41, rows: List<Int> = listOf(62, 62), full: Int = 57, line: Int = 46) =
        guideFit(height, gapPx = 8, mainMinPx = 72, headerPx = header, rowPx = rows, progressFullPx = full, progressLinePx = line)

    @Test
    fun `guide fit - everything where there is room`() {
        assertEquals(GuideFit(2, ProgressFit.FULL), fit(400))
        // header 41 + main 72 + rows 124 + progress 57 + 4 gaps 32 = 326
        assertEquals(GuideFit(2, ProgressFit.FULL), fit(326))
    }

    @Test
    fun `guide fit - too low - first the bar, then the second row, then the progress card`() {
        assertEquals(GuideFit(2, ProgressFit.LINE), fit(325))
        assertEquals(GuideFit(2, ProgressFit.LINE), fit(315))
        assertEquals(GuideFit(1, ProgressFit.LINE), fit(314))
        // Phone portrait with status line (about 247 dp): the curve keeps its room, one row of fields stays
        assertEquals(GuideFit(1, ProgressFit.LINE), fit(247))
        assertEquals(GuideFit(1, ProgressFit.LINE), fit(245))
        assertEquals(GuideFit(1, ProgressFit.NONE), fit(244))
        assertEquals(GuideFit(1, ProgressFit.NONE), fit(10), "nothing fits: the least, the main card gets what is left")
    }

    @Test
    fun `guide fit - without header, fields or progress card`() {
        assertEquals(GuideFit(2, ProgressFit.FULL), fit(279, header = 0))
        assertEquals(GuideFit(0, ProgressFit.FULL), fit(200, rows = emptyList()))
        assertEquals(GuideFit(0, ProgressFit.NONE), fit(100, rows = emptyList()))
        assertEquals(GuideFit(2, ProgressFit.NONE), fit(400, full = 0, line = 0), "off track: no progress card to show")
    }
}
