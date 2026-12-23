package app.ivan.gpx

import app.ivan.testing.gpxXml
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.CountDownLatch
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

/** Regression tests for the importer findings of the December 2026 review (REVIEW.md). */
class ReviewRegressionImporterTest {
    @TempDir lateinit var tmp: File

    private fun zip(entries: List<Pair<String, ByteArray>>): ByteArray = ByteArrayOutputStream().also { bytes ->
        ZipOutputStream(bytes).use { z -> for ((name, data) in entries) { z.putNextEntry(ZipEntry(name)); z.write(data); z.closeEntry() } }
    }.toByteArray()

    @Test
    fun `an archive with many non-GPX entries is streamed without unpacking them`() {
        val entries = (0 until 20_000).map { "dir/file$it.txt" to ByteArray(0) } + ("track.gpx" to gpxXml("One").toByteArray())
        val data = zip(entries)
        val dir = File(tmp, "gpx").apply { mkdirs() }
        val importer = GpxImporter(dir, File(tmp, "cache").apply { mkdirs() })
        val t0 = System.nanoTime()
        val result = importer.import(data.inputStream(), "many.zip")
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertEquals(listOf("One"), result.map { it.second.tracks.single().name })
        assertTrue(ms < 5_000, "took $ms ms")
        assertEquals(listOf("track.gpx"), dir.list()!!.toList())
    }

    @Test
    fun `more GPX entries than the limit are rejected`() {
        val entries = (0 until GpxImporter.MAX_ZIP_ENTRIES + 1).map { "t$it.gpx" to gpxXml("T$it").toByteArray() }
        val dir = File(tmp, "gpx").apply { mkdirs() }
        val importer = GpxImporter(dir, File(tmp, "cache").apply { mkdirs() })
        val e = assertFailsWith<IllegalArgumentException> { importer.import(zip(entries).inputStream(), "many-gpx.zip") }
        assertTrue("more than" in e.message!!)
    }

    @Test
    fun `parallel imports of the same content create only one file`() {
        val input = File(tmp, "race.gpx").apply { writeText(gpxXml("Race") + " ".repeat(200_000)) }
        val dir = File(tmp, "gpx").apply { mkdirs() }
        val importer = GpxImporter(dir, File(tmp, "cache").apply { mkdirs() })
        val latch = CountDownLatch(1)
        val out = arrayOfNulls<File>(2)
        val threads = (0 until 2).map { i ->
            Thread {
                latch.await()
                out[i] = importer.importFile(input, "race.gpx").first
            }.also { it.start() }
        }
        latch.countDown()
        threads.forEach { it.join() }
        assertEquals(out[0], out[1])
        assertEquals(listOf("race.gpx"), dir.list()!!.toList())
    }
}
