package app.ivan.download

import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.io.TempDir

/** Regression tests for the downloader findings of the December 2026 review (REVIEW.md). */
class ReviewRegressionAppTest {
    @TempDir lateinit var tmp: File

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val base get() = "http://127.0.0.1:${server.address.port}"
    @Volatile private var requests = 0

    init {
        server.createContext("/500") { ex -> requests++; ex.sendResponseHeaders(500, -1); ex.close() }
        server.createContext("/404") { ex -> requests++; ex.sendResponseHeaders(404, -1); ex.close() }
        server.start()
    }

    @AfterEach fun stopServer() = server.stop(0)

    @Test
    fun `HTTP errors are retried and end as IOException after the attempts`() {
        for (path in listOf("/500", "/404")) {
            requests = 0
            val slept = mutableListOf<Long>()
            val d = Downloader(sleep = { slept += it }, freeBytes = { 1_000_000_000L })
            val e = assertFailsWith<IOException> { d.fetchResumable(base + path, File(tmp, "part$path"), 1_000L) }
            assertEquals("HTTP ${path.drop(1)}", e.message)
            assertEquals(Downloader.MAX_ATTEMPTS + 1, requests)
            assertEquals(Downloader.MAX_ATTEMPTS, slept.size)
            assertEquals(listOf(3_000L, 6_000L, 9_000L, 12_000L, 15_000L), slept)
        }
    }

    private fun zip(entries: List<Pair<String, ByteArray>>): File {
        val f = File(tmp, "test-${Random.nextInt(100_000)}.zip")
        ZipOutputStream(f.outputStream()).use { z ->
            for ((name, data) in entries) { z.putNextEntry(ZipEntry(name)); z.write(data); z.closeEntry() }
        }
        return f
    }

    @Test
    fun `an archive that unpacks beyond the limit fails instead of filling the storage`() {
        val big = ByteArray(1_000_000)
        val bomb = File(tmp, "bomb.zip")
        ZipOutputStream(bomb.outputStream().buffered()).use { z ->
            z.putNextEntry(ZipEntry("big.map"))
            repeat(301) { z.write(big) }
            z.closeEntry()
        }
        val dir = File(tmp, "out").apply { mkdirs() }
        val d = Downloader(freeBytes = { 1_000_000_000L })
        val e = assertFailsWith<IOException> { d.unpackMaps(bomb, dir, ".map") { } }
        assertTrue("300 MB" in e.message!!)
        assertEquals(emptyList(), dir.list()!!.toList(), "no temporary file left behind")

        val declared = zip(listOf("sixty.map" to ByteArray(60_000_000)))
        val tight = Downloader(freeBytes = { 60_000_000L })
        assertFailsWith<IllegalArgumentException> { tight.unpackMaps(declared, dir, ".map") { } }
    }

    private fun zipDuplicate(name: String, first: ByteArray, second: ByteArray): File {
        val out = ByteArrayOutputStream()
        fun u16(v: Int) { out.write(v and 0xff); out.write((v shr 8) and 0xff) }
        fun u32(v: Long) { out.write((v and 0xff).toInt()); out.write(((v shr 8) and 0xff).toInt()); out.write(((v shr 16) and 0xff).toInt()); out.write(((v shr 24) and 0xff).toInt()) }
        val nameBytes = name.toByteArray()
        val offsets = mutableListOf<Long>()
        for (data in listOf(first, second)) {
            offsets += out.size().toLong()
            val crc = java.util.zip.CRC32().apply { update(data) }.value
            u32(0x04034b50L); u16(20); u16(0); u16(0); u16(0); u16(0); u32(crc); u32(data.size.toLong()); u32(data.size.toLong()); u16(nameBytes.size); u16(0); out.write(nameBytes); out.write(data)
        }
        val cdStart = out.size().toLong()
        for ((i, data) in listOf(first, second).withIndex()) {
            val crc = java.util.zip.CRC32().apply { update(data) }.value
            u32(0x02014b50L); u16(20); u16(20); u16(0); u16(0); u16(0); u16(0); u32(crc); u32(data.size.toLong()); u32(data.size.toLong()); u16(nameBytes.size); u16(0); u16(0); u16(0); u16(0); u32(0); u32(offsets[i]); out.write(nameBytes)
        }
        val cdSize = out.size().toLong() - cdStart
        u32(0x06054b50L); u16(0); u16(0); u16(2); u16(2); u32(cdSize); u32(cdStart); u16(0)
        return File(tmp, "dup-${Random.nextInt(100_000)}.zip").apply { writeBytes(out.toByteArray()) }
    }

    @Test
    fun `archive verification rejects duplicate names, missing maps and oversized entries`() {
        val dup = zipDuplicate("a.map", byteArrayOf(1, 2), byteArrayOf(3, 4))
        assertFailsWith<IllegalArgumentException> { Downloader(freeBytes = { 1_000_000_000L }).verifyArchive(dup) }
        val noMap = zip(listOf("readme.txt" to "hello".toByteArray()))
        val e = assertFailsWith<IllegalArgumentException> { Downloader(freeBytes = { 1_000_000_000L }).verifyArchive(noMap) }
        assertTrue("no map" in e.message!!)
        val ok = zip(listOf("ok.map" to ByteArray(1_000)))
        Downloader(freeBytes = { 1_000_000_000L }).verifyArchive(ok)
    }
}
