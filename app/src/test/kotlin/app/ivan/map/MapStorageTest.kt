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
