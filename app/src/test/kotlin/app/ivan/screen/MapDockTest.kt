package app.ivan.screen

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import androidx.compose.ui.unit.dp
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

    @Test
    fun `the rail keeps its full size on the X72`() {
        val m = railMetrics(540f, compact = false)
        assertEquals(RailMetrics(68.dp, 54.dp, zoomLevel = true), m)
        assertEquals(425f, m.height.value, 0.01f)
    }

    @Test
    fun `on short landscape screens the rail shrinks and always ends above the bottom edge`() {
        for (h in listOf(400f, 369f, 360f, 340f, 320f, 300f)) {
            val m = railMetrics(h, compact = true)
            assertTrue(m.height.value <= h + 0.01f, "rail ${m.height} on $h dp")
            assertTrue(m.button.value >= 44f && m.zoomButton.value >= 40f, "glove-sized buttons on $h dp: $m")
        }
        // A phone in landscape (360 dp): smaller buttons, the zoom level stays
        val phone = railMetrics(360f, compact = true)
        assertTrue(phone.zoomLevel && phone.button < 56.dp, "$phone")
        // Shorter still: the zoom level label goes before the buttons get too small
        assertFalse(railMetrics(320f, compact = true).zoomLevel)
        // Compact sizes are used as they are where they fit
        assertEquals(RailMetrics(56.dp, 46.dp, zoomLevel = true), railMetrics(400f, compact = true))
    }

    @Test
    fun `tiny heights fall back to the smallest rail`() {
        assertEquals(RailMetrics(44.dp, 40.dp, zoomLevel = false), railMetrics(200f, compact = true))
    }

    @Test
    fun `the status line sits between the top cards only where there is room - beside the rail more is needed`() {
        assertTrue(statusBetweenCards(960f, rail = true)) // X72
        assertTrue(statusBetweenCards(806f, rail = true)) // phone landscape
        assertFalse(statusBetweenCards(780f, rail = true)) // the moved nav panel would touch it
        assertTrue(statusBetweenCards(780f, rail = false)) // tablet portrait
        assertFalse(statusBetweenCards(400f, rail = false)) // phone portrait: cards below it
    }
}
