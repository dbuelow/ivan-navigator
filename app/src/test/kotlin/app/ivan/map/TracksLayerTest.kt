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
}
