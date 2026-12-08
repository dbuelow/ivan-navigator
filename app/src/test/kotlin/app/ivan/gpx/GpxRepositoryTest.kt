package app.ivan.gpx

import app.ivan.core.gpx.GpxFile
import app.ivan.testing.FakeContext
import app.ivan.testing.gpxXml
import app.ivan.testing.straightTrack
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GpxRepositoryTest {
    @TempDir lateinit var tmp: File

    @Test
    fun `own files are added, listed sorted and deleted with their settings`() {
        val repo = GpxRepository(FakeContext(tmp))
        val b = File(tmp, "b.gpx").apply { writeText(gpxXml("B")) }
        val a = File(tmp, "A.gpx").apply { writeText(gpxXml("A")) }
        repo.importFile(b); val entryA = repo.importFile(a)
        File(tmp, "files/gpx/broken.gpx").writeText("nope")
        assertEquals(listOf("A.gpx", "b.gpx"), repo.loadAll().map { it.file.name }, "sorted, unreadable skipped")

        repo.setHidden(setOf("A.gpx#0", "b.gpx#0"))
        repo.activeKey = "A.gpx#0"; repo.activeReversed = true
        repo.delete(entryA)
        assertEquals(setOf("b.gpx#0"), repo.hiddenKeys())
        assertNull(repo.activeKey)
        assertFalse(entryA.file.exists())
        assertTrue(repo.activeReversed)
    }

    @Test
    fun `the title is the file's name, else its only track's own name, else the file name`() {
        val f = File("x.gpx")
        val named = straightTrack(name = "Day 1")
        val unnamed = app.ivan.core.gpx.Track("x 1", named.points, hasOwnName = false)
        assertEquals("File", GpxRepository.Entry(f, GpxFile("File", listOf(named), emptyList())).title)
        assertEquals("Day 1", GpxRepository.Entry(f, GpxFile(null, listOf(named), emptyList())).title)
        assertEquals("x", GpxRepository.Entry(f, GpxFile(null, listOf(unnamed), emptyList())).title)
        assertEquals("x", GpxRepository.Entry(f, GpxFile(null, listOf(named, named), emptyList())).title)
        assertEquals("x.gpx#2", GpxRepository.Entry(f, GpxFile(null, emptyList(), emptyList())).trackKey(2))
    }
}
