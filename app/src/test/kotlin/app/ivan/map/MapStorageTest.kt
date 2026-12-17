package app.ivan.map

import app.ivan.testing.FakeContext
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MapStorageTest {
    @TempDir lateinit var tmp: File

    @Test
    fun `local map files are listed, unreadable ones skipped when opening, and removed`() {
        val s = MapStorage(FakeContext(tmp))
        File(s.mapsDir, "b.map").writeText("not a map")
        File(s.mapsDir, "A.map").writeText("not a map either")
        File(s.mapsDir, "notes.txt").writeText("x")
        val entries = s.entries()
        assertEquals(listOf("A.map", "b.map"), entries.map { it.name })
        assertNull(entries.first().bounds)
        s.openAll().use { assertTrue(it.stores.isEmpty()) }
        s.remove(entries.first())
        assertFalse(File(s.mapsDir, "A.map").exists())
        assertEquals(listOf("b.map"), s.entries().map { it.name })
    }
}

class TinyMapTest {
    @TempDir lateinit var tmp: File

    @Test
    fun `the tiny test map opens and reports its bounds`() {
        val f = app.ivan.testing.writeTinyMap(File(tmp, "t.map"), 45.5, 13.5, 46.5, 15.0)
        val m = org.mapsforge.map.reader.MapFile(f, null)
        val b = m.boundingBox(); m.close()
        assertEquals(45.5, b.minLatitude, 1e-6); assertEquals(15.0, b.maxLongitude, 1e-6)
    }
}
