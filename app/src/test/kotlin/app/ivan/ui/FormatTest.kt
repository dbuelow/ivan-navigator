package app.ivan.ui

import app.ivan.core.download.CatalogMap
import app.ivan.core.nav.SurfaceClass
import app.ivan.download.isUpdate
import app.ivan.module.ui.km
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FormatTest {
    @Test
    fun `file sizes stay readable below one megabyte and keep exact whole megabytes`() {
        assertEquals("500 KB", mb(500_000))
        assertEquals("0 KB", mb(0))
        assertEquals("1.5 MB", mb(1_500_000))
        assertEquals("28 MB", mb(28_000_000))
        assertEquals("28.4 MB", mb(28_400_000))
        assertEquals("1.2 GB", mb(1_234_000_000))
    }

    @Test
    fun `kilometers keep one decimal below 10 km`() {
        assertEquals("0.0", kmNumber(0.0))
        assertEquals("9.9", kmNumber(9_949.0))
        assertEquals("10", kmNumber(10_000.0))
        assertEquals("386", kmNumber(386_400.0))
        assertEquals("1.5 km", km(1_500.0))
        assertEquals("12 km", km(12_300.0))
    }

    @Test
    fun `each surface class has its own color`() {
        assertEquals(SurfaceClass.entries.size, SurfaceClass.entries.map { surfaceColor(it) }.distinct().size)
    }

    @Test
    fun `a map counts as updated only when the server has it more than a day newer`() {
        val day = 86_400_000L
        fun map(modified: Long) = CatalogMap("europe", "A", "https://x/A.zip", 1, modified)
        assertFalse(isUpdate(map(10 * day), 9 * day), "exactly one day")
        assertTrue(isUpdate(map(10 * day + 1), 9 * day))
        assertFalse(isUpdate(map(5 * day), 9 * day), "older on the server")
    }
}
