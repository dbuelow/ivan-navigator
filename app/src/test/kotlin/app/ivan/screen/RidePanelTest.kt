package app.ivan.screen

import app.ivan.core.gpx.Waypoint
import app.ivan.core.nav.Ahead
import app.ivan.core.nav.ClimbAhead
import app.ivan.core.nav.FuelStation
import app.ivan.core.nav.Obstacle
import app.ivan.core.nav.ObstacleKind
import app.ivan.core.nav.TrackMatch
import app.ivan.core.nav.WaypointAhead
import app.ivan.ui.FAR_OFF_TRACK_M
import app.ivan.ui.distance
import app.ivan.ui.showsTrackAhead
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The panel's layout and texts, without drawing. */
class RidePanelTest {
    @Test
    fun `width - extended a third of the window, always room for the map`() {
        assertEquals(172f, panelWidth(960f, extended = false, fontScale = 1f))
        assertEquals(320f, panelWidth(960f, extended = true, fontScale = 1f)) // X72 landscape
        assertEquals(270f, panelWidth(540f, extended = true, fontScale = 1f)) // X72 portrait
        assertEquals(162f, panelWidth(360f, extended = false, fontScale = 1f), "narrow phone: the own position stays visible")
        assertEquals(172f * 1.3f, panelWidth(960f, extended = false, fontScale = 2f), "larger text, wider")
        assertEquals(172f, panelWidth(960f, extended = false, fontScale = 0.85f))
    }

    @Test
    fun `column - the last blocks go first, never those to keep`() {
        val heights = listOf(30, 70, 50, 120, 60, 40, 80)
        val none = List(7) { false }
        assertEquals((0..6).toList(), fitColumn(heights, none, 450))
        assertEquals((0..5).toList(), fitColumn(heights, none, 449))
        assertEquals(listOf(0, 1, 2, 3), fitColumn(heights, none, 300))
        val keep = listOf(false, true, false, true, false, false, false) // speed, way back
        assertEquals(listOf(1, 3), fitColumn(heights, keep, 200))
        assertEquals(listOf(1, 3), fitColumn(heights, keep, 10), "warnings stay in any case")
        assertEquals(emptyList(), fitColumn(emptyList(), emptyList(), 100))
    }

    @Test
    fun `band - rows as wide as the window, the status line on its own`() {
        val widths = listOf(0, 130, 220, 140, 150, 150, 170)
        val none = List(7) { false }
        assertEquals(listOf(listOf(0), (1..6).toList()), fitBand(widths, none, 960, maxRows = 1))
        assertEquals(listOf(listOf(0), listOf(1, 2, 3), listOf(4, 5, 6)), fitBand(widths, none, 540, maxRows = 3))
        assertEquals(listOf(listOf(0), listOf(1, 2, 3)), fitBand(widths, none, 540, maxRows = 1))
        val keep = List(7) { it == 4 }
        assertEquals(listOf(listOf(0), listOf(1, 4)), fitBand(widths, keep, 300, maxRows = 1), "what to keep takes the place of others")
        assertEquals(listOf(listOf(0), listOf(1)), fitBand(listOf(0, 500), listOf(false, true), 360, maxRows = 0), "kept although there is no room")
    }

    @Test
    fun `band - rows by the height of the window`() {
        assertEquals(1, bandRows(540f, landscape = true, extended = false))
        assertEquals(2, bandRows(540f, landscape = true, extended = true))
        assertEquals(1, bandRows(360f, landscape = true, extended = true), "phone in landscape")
        assertEquals(4, bandRows(960f, landscape = false, extended = true))
        assertEquals(3, bandRows(640f, landscape = false, extended = false))
        assertEquals(2, bandRows(300f, landscape = false, extended = false))
    }

    private fun ahead(kind: ObstacleKind, label: String, m: Double) = Ahead(Obstacle(kind, 0.0, 0.0, label), m, 0.0)
    private fun fuel(m: Double, off: Double = 0.0) = Ahead(FuelStation(0.0, 0.0, "Station"), m, off)

    @Test
    fun `extended points keep their places and show a dash for nothing ahead`() {
        val empty = pointCells(null, null, null, null)
        assertEquals(listOf("Gate · barrier · ford", "Fuel", "Waypoint", "Climb ahead"), empty.map { it.label })
        assertEquals(listOf("–", "–", "–", "–"), empty.map { it.value })
        assertEquals(setOf(CellTone.EMPTY), empty.map { it.tone }.toSet())

        val full = pointCells(
            ahead(ObstacleKind.GATE, "Gate", 1234.0), fuel(23_400.0, 400.0),
            WaypointAhead(Waypoint(0.0, 0.0, "CAMPING_Mirjam +386 40 262 040.", null), 14_200.0), ClimbAhead(820.4, 639.6),
        )
        assertEquals(PointCell("Gate", "1.2 km", CellTone.GATE), full[0])
        assertEquals(PointCell("Fuel (+0.4 km)", "23 km", CellTone.NORMAL, short = "Fuel"), full[1])
        assertEquals(PointCell("CAMPING Mirjam", "14 km", CellTone.NORMAL), full[2])
        assertEquals(PointCell("Climb ahead", "↑820 ↓640 m", CellTone.NORMAL, short = "Climb"), full[3])
    }

    @Test
    fun `points - barrier and ford, fuel on the track, unnamed waypoint, flat climb`() {
        val c = pointCells(ahead(ObstacleKind.BARRIER, "Barrier", 240.0), fuel(5_000.0, 50.0), WaypointAhead(Waypoint(0.0, 0.0, null, null), 900.0), ClimbAhead(4.0, 9.0))
        assertEquals(PointCell("Barrier", "240 m", CellTone.BARRIER), c[0])
        assertEquals("Fuel", c[1].label, "a detour under 100 m is not worth a note")
        assertEquals("Waypoint", c[2].label)
        assertEquals("–", c[3].value, "less than 10 m up and down is flat")
        assertEquals(PointCell("Ford", "50 m", CellTone.FORD), pointCells(ahead(ObstacleKind.FORD, "ford", 50.0), null, null, null)[0])
    }

    @Test
    fun `compact shows the nearest point, the climb only with nothing else ahead`() {
        val camp = WaypointAhead(Waypoint(0.0, 0.0, "Camp", null), 900.0)
        assertEquals("Gate", nextPoint(ahead(ObstacleKind.GATE, "Gate", 300.0), fuel(5_000.0), camp, ClimbAhead(90.0, 0.0)).label)
        assertEquals("Camp", nextPoint(ahead(ObstacleKind.GATE, "Gate", 3000.0), fuel(5_000.0), camp, null).label)
        assertEquals("Fuel", nextPoint(null, fuel(5_000.0), null, ClimbAhead(90.0, 0.0)).label)
        assertEquals("↑90 ↓0 m", nextPoint(null, null, null, ClimbAhead(90.0, 0.0)).value)
        assertEquals(PointCell("No points ahead", "", CellTone.EMPTY), nextPoint(null, null, null, ClimbAhead(4.0, 9.0)))
    }

    private fun match(distanceM: Double = 0.0, off: Boolean = false, done: Double = 0.0, left: Double = 386_000.0) =
        TrackMatch(distanceM, 0.0, left, done, 0.0, 90.0, off, 46.0, 14.0)

    @Test
    fun `distance left, done and share`() {
        assertEquals("312 km" to "74 km done · 19 %", trackProgress(match(done = 74_000.0, left = 312_000.0)))
        assertEquals("0.0 km" to "0.0 km done · 0 %", trackProgress(match(done = 0.0, left = 0.0)), "empty track: no division by zero")
        assertEquals("0.5 km" to "386 km done · 100 %", trackProgress(match(done = 386_000.0, left = 500.0)))
    }

    @Test
    fun `points are hidden only far off the track`() {
        assertTrue(showsTrackAhead(match(2_500.0, off = false)), "not off track (hysteresis) – always shown")
        assertTrue(showsTrackAhead(match(FAR_OFF_TRACK_M, off = true)), "a detour: still useful")
        assertFalse(showsTrackAhead(match(2_001.0, off = true)), "far off")
    }

    @Test
    fun `distances are rounded for reading`() {
        assertEquals("240 m", distance(244.0))
        assertEquals("990 m", distance(994.0))
        assertEquals("1.5 km", distance(1_500.0))
        assertEquals("685 km", distance(685_000.0))
    }
}
