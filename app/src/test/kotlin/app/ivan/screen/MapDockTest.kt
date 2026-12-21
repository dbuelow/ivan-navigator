package app.ivan.screen

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Test

class MapDockTest {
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
    fun `the bar keeps glove-sized buttons, smaller on small screens`() {
        assertEquals(135.dp, dockBarHeight(compact = false))
        assertEquals(123.dp, dockBarHeight(compact = true))
    }

    @Test
    fun `the status line sits between the top cards only where there is room`() {
        assertTrue(statusBetweenCards(960f)) // X72 landscape
        assertTrue(statusBetweenCards(806f)) // phone landscape
        assertTrue(statusBetweenCards(780f)) // tablet portrait
        assertFalse(statusBetweenCards(576f)) // X72 split: the map part
        assertFalse(statusBetweenCards(400f)) // phone portrait: cards below it
    }
}
