package app.ivan.gpx

import app.ivan.testing.gpxXml
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GpxImporterTest {
    @TempDir lateinit var tmp: File
    private val dir get() = File(tmp, "gpx").apply { mkdirs() }
    private val importer get() = GpxImporter(dir, File(tmp, "cache").apply { mkdirs() })

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { bytes ->
        ZipOutputStream(bytes).use { z -> for ((name, data) in entries) { z.putNextEntry(ZipEntry(name)); z.write(data); z.closeEntry() } }
    }.toByteArray()

    @Test
    fun `a plain GPX is validated and stored under its source name`() {
        val result = importer.import(gpxXml("Day 1").byteInputStream(), "TET Slovenia.gpx")
        assertEquals(listOf("TET Slovenia.gpx"), dir.list()!!.toList())
        assertEquals("Day 1", result.single().second.tracks.single().name)
    }

    @Test
    fun `unsafe characters in the source name are replaced`() {
        importer.import(gpxXml().byteInputStream(), "../../evil:name?.gpx")
        assertEquals(listOf(".._.._evil_name_.gpx"), dir.list()!!.toList())
        assertEquals("import", GpxImporter.baseName(".gpx"))
    }

    @Test
    fun `the same content again is reused, other content gets a new name`() {
        val a = importer.import(gpxXml("A").byteInputStream(), "x.gpx").single().first
        val again = importer.import(gpxXml("A").byteInputStream(), "other name.gpx").single().first
        val b = importer.import(gpxXml("B").byteInputStream(), "x.gpx").single().first
        assertEquals(a, again)
        assertEquals("x (2).gpx", b.name)
        assertEquals(2, dir.list()!!.size)
    }

    /** As when the rider deletes a track of the same size while another one is imported (seen once in the CI). */
    @Test
    fun `a stored file that can't be read does not stop an import`() {
        val old = importer.import(gpxXml("A").byteInputStream(), "old.gpx").single().first
        org.junit.jupiter.api.Assumptions.assumeTrue(old.setReadable(false) && !old.canRead(), "not as root")
        assertEquals("new.gpx", importer.import(gpxXml("B").byteInputStream(), "new.gpx").single().first.name)
    }

    @Test
    fun `a ZIP gives all its valid GPX files, ignoring folders, other files and broken GPX`() {
        val data = zip(
            "TET/Part 1.gpx" to gpxXml("One").toByteArray(),
            "TET/readme.txt" to "hello".toByteArray(),
            "TET/broken.gpx" to "<gpx><trk>".toByteArray(),
            "Part 2.GPX" to gpxXml("Two", listOf(47.0 to 15.0, 47.01 to 15.0)).toByteArray(),
        )
        val result = importer.import(data.inputStream(), "tet.zip")
        assertEquals(setOf("Part 1.gpx", "Part 2.gpx"), dir.list()!!.toSet())
        assertEquals(listOf("One", "Two"), result.map { it.second.tracks.single().name })
    }

    @Test
    fun `an unreadable entry in a ZIP is skipped, the others are imported`() {
        val data = zip(
            "Part 1.gpx" to gpxXml("One").toByteArray(),
            "Part 2.gpx" to gpxXml("Two", listOf(47.0 to 15.0, 47.01 to 15.0)).toByteArray(),
            "Part 3.gpx" to gpxXml("Three", listOf(48.0 to 15.0, 48.01 to 15.0)).toByteArray(),
        )
        // Damage the compressed data of "Part 2.gpx": its local header is the first occurrence of the name (30 bytes
        // in), the data follows name and extra field; 0xFF makes the first deflate block an invalid type
        val name = "Part 2.gpx".toByteArray()
        val at = (0..data.size - name.size).first { i -> name.indices.all { data[i + it] == name[it] } } - 30
        val extra = (data[at + 28].toInt() and 0xff) or ((data[at + 29].toInt() and 0xff) shl 8)
        data[at + 30 + name.size + extra] = 0xff.toByte()
        val result = importer.import(data.inputStream(), "tet.zip")
        assertEquals(listOf("One", "Three"), result.map { it.second.tracks.single().name })
        assertEquals(setOf("Part 1.gpx", "Part 3.gpx"), dir.list()!!.toSet())
    }

    @Test
    fun `huge padding entries in a ZIP are not unpacked`() {
        // 1 GB of zeros as a non-GPX entry: a stream reader would have to inflate all of it (seconds)
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { z ->
            z.setLevel(9)
            z.putNextEntry(ZipEntry("padding.bin")); val block = ByteArray(1 shl 20); repeat(1024) { z.write(block) }; z.closeEntry()
            z.putNextEntry(ZipEntry("t.gpx")); z.write(gpxXml().toByteArray()); z.closeEntry()
        }
        val t0 = System.nanoTime()
        importer.import(bytes.toByteArray().inputStream(), "bomb.zip")
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue(ms < 500, "import took $ms ms")
    }

    @Test
    fun `a ZIP without valid GPX fails`() {
        val e = assertFailsWith<IllegalArgumentException> { importer.import(zip("a.txt" to "x".toByteArray()).inputStream(), "a.zip") }
        assertTrue("no valid GPX" in e.message!!)
    }

    @Test
    fun `too many GPX entries are refused`() {
        val many = Array(GpxImporter.MAX_ZIP_ENTRIES + 1) { "t$it.gpx" to gpxXml().toByteArray() }
        assertFailsWith<IllegalArgumentException> { importer.import(zip(*many).inputStream(), "many.zip") }
        assertTrue(dir.list()!!.isEmpty())
    }

    @Test
    fun `invalid GPX fails and leaves nothing behind`() {
        assertFailsWith<Exception> { importer.import("not xml".byteInputStream(), "x.gpx") }
        assertTrue(dir.list()!!.isEmpty())
        assertTrue(File(tmp, "cache").list()!!.isEmpty(), "temp files removed")
    }

    @Test
    fun `copies are limited`() {
        val out = ByteArrayOutputStream()
        assertEquals(5, GpxImporter.copyLimited("hello".byteInputStream(), out, 5, "x"))
        assertFailsWith<IllegalArgumentException> { GpxImporter.copyLimited("hello!".byteInputStream(), ByteArrayOutputStream(), 5, "x") }
    }

    @Test
    fun `an import that can not be saved leaves nothing in the track folder (Review 21 B2)`() {
        val src = File(tmp, "src.gpx").apply { writeText(gpxXml("One")) }
        File(dir, "import.part").writeText("half a track of a killed import")
        assertEquals("a.gpx", importer.importFile(src, "a.gpx").first.name)
        assertEquals(listOf("a.gpx"), dir.list()!!.toList())
        // The partial file can't be written
        File(dir, "import.part").apply { mkdirs(); File(this, "x").writeText("x") }
        src.writeText(gpxXml("Two"))
        assertTrue(runCatching { importer.importFile(src, "b.gpx") }.isFailure)
        assertFalse(File(dir, "b.gpx").exists())
    }

    @Test
    fun `an archive may hold many other files, but not too many tracks`() {
        val others = Array(GpxImporter.MAX_ZIP_ENTRIES + 100) { "photo$it.jpg" to ByteArray(1) }
        val file = importer.import(zip(*others, "day.gpx" to gpxXml("Day").toByteArray()).inputStream(), "a.zip").single().first
        assertEquals("day.gpx", file.name)
        val many = Array(GpxImporter.MAX_ZIP_ENTRIES + 1) { "t$it.gpx" to ByteArray(1) }
        val e = assertFailsWith<IllegalArgumentException> { importer.import(zip(*many).inputStream(), "b.zip") }
        assertTrue("more than" in e.message!!, e.message)
    }

    @Test
    fun `the same file imported several times at once is one track`() {
        val src = File(tmp, "src.gpx").apply { writeText(gpxXml("One")) }
        val pool = java.util.concurrent.Executors.newFixedThreadPool(8)
        try {
            repeat(10) { round ->
                dir.listFiles()!!.forEach { it.delete() }
                val start = java.util.concurrent.CountDownLatch(1)
                val done = List(8) { pool.submit<String> { start.await(); importer.importFile(src, "a.gpx").first.name } }
                start.countDown()
                assertEquals(setOf("a.gpx"), done.map { it.get() }.toSet(), "round $round")
                assertEquals(listOf("a.gpx"), dir.list()!!.toList())
            }
        } finally { pool.shutdownNow() }
    }
}
