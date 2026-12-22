package app.ivan.ui

import app.ivan.core.nav.TrackMatch
import app.ivan.module.ui.km
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NavPanelTest {
    private fun match(distanceM: Double, off: Boolean) =
        TrackMatch(distanceM, 0.0, 386_000.0, 0.0, 0.0, 90.0, off, 46.0, 14.0)

    @Test
    fun `waypoint, fuel and obstacle rows are hidden only far off the track`() {
        assertTrue(showsTrackAhead(match(5.0, off = false)), "on the track")
        assertTrue(showsTrackAhead(match(2_500.0, off = false)), "not off track (hysteresis) – always shown")
        assertTrue(showsTrackAhead(match(300.0, off = true)), "a detour: still useful")
        assertTrue(showsTrackAhead(match(FAR_OFF_TRACK_M, off = true)), "at the limit")
        assertFalse(showsTrackAhead(match(2_001.0, off = true)), "far off")
        assertFalse(showsTrackAhead(match(685_000.0, off = true)), "at home, 685 km from the track")
    }

    @Test
    fun `distances are rounded for reading`() {
        assertEquals("240 m", distance(244.0))
        assertEquals("990 m", distance(994.0))
        assertEquals("1.5 km", distance(1_500.0))
        assertEquals("685 km", distance(685_000.0))
    }
}
