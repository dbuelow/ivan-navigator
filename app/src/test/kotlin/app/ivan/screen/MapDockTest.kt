package app.ivan.screen

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MapDockTest {
    @Test
    fun `rail in landscape, bar in portrait`() {
        assertTrue(dockAsRail(960f, 540f)) // X72
        assertTrue(dockAsRail(800f, 360f)) // phone landscape
        assertFalse(dockAsRail(540f, 960f))
        assertFalse(dockAsRail(360f, 800f))
        assertFalse(dockAsRail(600f, 600f)) // square: bar
    }

    @Test
    fun `time left falls in half-second steps`() {
        assertEquals(1f, dockTimeLeft(0, 10_000))
        assertEquals(1f, dockTimeLeft(-50, 10_000)) // clock read before the trigger was set
        assertEquals(1f, dockTimeLeft(499, 10_000))
        assertEquals(0.95f, dockTimeLeft(500, 10_000), 1e-6f)
        assertEquals(0.95f, dockTimeLeft(999, 10_000), 1e-6f)
        assertEquals(0.5f, dockTimeLeft(5_200, 10_000), 1e-6f)
        assertEquals(0f, dockTimeLeft(10_000, 10_000))
        assertEquals(0f, dockTimeLeft(60_000, 10_000))
    }
}
