package app.ivan.map

import kotlin.test.assertFalse
import kotlin.test.assertTrue
import app.ivan.testing.straightTrack
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class TracksLayerTest {
    @Test
    fun `waypoint names lose phone numbers and underscores`() {
        assertEquals("CAMPING Mirjam", TracksLayer.cleanName("CAMPING_Mirjam +386 40 262 040."))
        assertEquals("Fuel (24h)", TracksLayer.cleanName("Fuel (24h)"))
        assertEquals("", TracksLayer.cleanName(null))
        assertEquals(28, TracksLayer.cleanName("x".repeat(40)).length)
    }

    @Test
    fun `track colors are stable per file and track and differ for neighbours`() {
        assertEquals(TracksLayer.colorFor(1, 0), TracksLayer.colorFor(1, 0))
        assertNotEquals(TracksLayer.colorFor(0, 0), TracksLayer.colorFor(0, 1))
        assertNotEquals(TracksLayer.colorFor(0, 0), TracksLayer.colorFor(1, 0))
        assertEquals(TracksLayer.COLORS[0], TracksLayer.colorFor(0, 0))
    }

    @Test
    fun `surface and obstacles stay with the active track when it is reversed or recolored, not when another one is followed`() {
        val a = straightTrack(n = 3)
        val b = straightTrack(n = 3)
        assertTrue(TracksLayer.keepsTrackData(a, a), "same track: reverse, new color, other tracks changed")
        assertFalse(TracksLayer.keepsTrackData(a, b), "another track (also the same file read again)")
        assertFalse(TracksLayer.keepsTrackData(a, null), "stopped following")
        assertFalse(TracksLayer.keepsTrackData(null, a), "nothing was followed")
    }

    @Test
    fun `off-track line is redrawn only when an end moved noticeably`() {
        // ~100 m line (the 5 m minimum applies); 1e-5 degrees of latitude ≈ 1.1 m
        val line = doubleArrayOf(46.0, 14.0, 46.0009, 14.0)
        assertTrue(TracksLayer.offTrackLineMoved(null, line), "first line")
        assertFalse(TracksLayer.offTrackLineMoved(line, line.copyOf()), "same ends (standing, held position)")
        assertFalse(TracksLayer.offTrackLineMoved(line, doubleArrayOf(46.0, 14.0, 46.00093, 14.0)), "track end 3 m – GPS noise")
        assertTrue(TracksLayer.offTrackLineMoved(line, doubleArrayOf(46.0, 14.0, 46.00097, 14.0)), "track end 8 m")
        assertTrue(TracksLayer.offTrackLineMoved(line, doubleArrayOf(46.0001, 14.0, 46.0009, 14.0)), "rider moved 11 m")
    }

    @Test
    fun `a long off-track line tolerates proportionally more`() {
        // ~1 km line: 2 % ≈ 20 m
        val km = doubleArrayOf(46.0, 14.0, 46.009, 14.0)
        assertFalse(TracksLayer.offTrackLineMoved(km, doubleArrayOf(46.0, 14.0, 46.00907, 14.0)), "8 m at 1 km")
        assertTrue(TracksLayer.offTrackLineMoved(km, doubleArrayOf(46.0, 14.0, 46.0092, 14.0)), "22 m at 1 km")
        // ~111 km line: 2 % ≈ 2.2 km
        val line = doubleArrayOf(46.0, 14.0, 47.0, 14.0)
        assertFalse(TracksLayer.offTrackLineMoved(line, doubleArrayOf(46.01, 14.0, 47.0, 14.0)), "1.1 km at 111 km")
        assertTrue(TracksLayer.offTrackLineMoved(line, doubleArrayOf(46.03, 14.0, 47.0, 14.0)), "3.3 km at 111 km")
    }
}
