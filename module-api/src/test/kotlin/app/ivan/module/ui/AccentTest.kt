package app.ivan.module.ui

import androidx.compose.ui.graphics.Color
import app.ivan.module.ui.IvanAccent
import app.ivan.module.ui.IvanColors
import app.ivan.module.ui.contrast
import app.ivan.module.ui.readableAccent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AccentTest {
    @Test
    fun `Ivan's own accents pass the readability guard unchanged`() {
        for (a in listOf(IvanAccent.ICE, IvanAccent.LIME)) {
            val c = a.colors
            assertTrue(contrast(c.accent, IvanColors.Night) >= 7.0, "${a.label} on night")
            val r = readableAccent(c.accent, c.onAccent, c.heroTop, c.heroBottom)
            assertEquals(c.accent, r.accent); assertEquals(c.onAccent, r.onAccent)
        }
    }

    @Test
    fun `a dark wallpaper color is lightened until it reads in sunlight`() {
        val purple = Color(0xFF4A2C6E)
        val r = readableAccent(purple, Color.White, purple, purple)
        assertTrue(contrast(r.accent, IvanColors.Night) >= 7.0, "contrast ${contrast(r.accent, IvanColors.Night)}")
        // White text on the lightened accent would not read any more – night instead
        assertEquals(IvanColors.Night, r.onAccent)
        assertTrue(contrast(r.onAccent, r.accent) >= 4.5)
    }

    @Test
    fun `contrast is symmetric and spans 1 to 21`() {
        assertEquals(21.0, contrast(Color.White, Color.Black), 0.01)
        assertEquals(1.0, contrast(IvanColors.Night, IvanColors.Night), 0.001)
        assertEquals(contrast(Color.Red, Color.Blue), contrast(Color.Blue, Color.Red))
    }
}
