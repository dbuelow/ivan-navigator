package app.ivan.screen

import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MapDockTest {
    @Test
    fun `time left falls evenly`() {
        assertEquals(1f, dockTimeLeft(0, 10_000))
        assertEquals(1f, dockTimeLeft(-50, 10_000)) // clock read before the trigger was set
        assertEquals(0.9984f, dockTimeLeft(16, 10_000), 1e-6f)
        assertEquals(0.48f, dockTimeLeft(5_200, 10_000), 1e-6f)
        assertEquals(0f, dockTimeLeft(10_000, 10_000))
        assertEquals(0f, dockTimeLeft(60_000, 10_000))
    }

    @Test
    fun `the line follows the time and runs back up after a press`() {
        assertEquals(0.4984f, dockLine(0.5f, 0.4984f, 16), 1e-6f)
        assertEquals(0.264f, dockLine(0.2f, 1f, 16), 1e-6f)
        var line = 0.2f
        for (t in 16L..256L step 16) line = dockLine(line, dockTimeLeft(t, 10_000), 16)
        assertEquals(dockTimeLeft(256, 10_000), line) // back on the time after a quarter of a second
    }

    @Test
    fun `the line moves a little every frame and ends at zero with the time`() = runBlocking {
        var t = 0L
        val shown = mutableListOf<Float>()
        runDockLine(1f, 10_000, { t }, { t += 16 }) { shown += it }
        assertEquals(625, shown.size) // 10 s in frames of 16 ms
        assertEquals(0f, shown.last())
        assertTrue(shown.zipWithNext().all { (a, b) -> a - b in 0.0001f..0.002f })
    }

    @Test
    fun `the bar keeps glove-sized buttons, smaller on small screens`() {
        assertEquals(79.dp, dockBarHeight(compact = false))
        assertEquals(67.dp, dockBarHeight(compact = true))
    }
}
