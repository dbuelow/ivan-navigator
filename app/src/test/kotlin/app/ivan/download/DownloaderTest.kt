package app.ivan.download

import app.ivan.core.download.DemTiles
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Downloads against a local HTTP server that behaves like the map mirror (ranges, ETag, If-Range). */
class DownloaderTest {
    @TempDir lateinit var tmp: File

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val base get() = "http://127.0.0.1:${server.address.port}"

    /** What the server serves at /map.zip. */
    @Volatile var content = Random(1).nextBytes(1_000_000)
    @Volatile var etag = "\"v1\""
    /** The first n requests break off after this many bytes. */
    @Volatile var breakAfter: Int? = null
    @Volatile var breaks = 0
    /** The first requests are answered with these codes. */
    val failures = ArrayDeque<Int>()
    val requests = mutableListOf<Pair<String?, String?>>() // Range, If-Range
    val tiles = HashMap<String, ByteArray>()
    val tileFailures = ArrayDeque<Int>()

    init {
        server.createContext("/map.zip") { ex ->
            val range = ex.requestHeaders.getFirst("Range")
            val ifRange = ex.requestHeaders.getFirst("If-Range")
            synchronized(requests) { requests += range to ifRange }
            failures.removeFirstOrNull()?.let { ex.sendResponseHeaders(it, -1); ex.close(); return@createContext }
            val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt()
            val partial = from != null && (ifRange == null || ifRange == etag)
            if (partial && from >= content.size) { ex.sendResponseHeaders(416, -1); ex.close(); return@createContext }
            val body = if (partial) content.copyOfRange(from, content.size) else content
            ex.responseHeaders.add("ETag", etag)
            ex.sendResponseHeaders(if (partial) 206 else 200, body.size.toLong())
            ex.responseBody.use { out ->
                val cut = breakAfter
                if (cut != null && breaks > 0) { breaks--; out.write(body, 0, cut); out.flush(); ex.close(); return@use }
                out.write(body)
            }
        }
        server.createContext("/skadi/") { ex ->
            val name = ex.requestURI.path.substringAfterLast('/').removeSuffix(".hgt.gz")
            tileFailures.removeFirstOrNull()?.let { ex.sendResponseHeaders(it, -1); ex.close(); return@createContext }
            val data = tiles[name]
            if (data == null) { ex.sendResponseHeaders(404, -1); ex.close(); return@createContext }
            ex.sendResponseHeaders(200, data.size.toLong())
            ex.responseBody.use { it.write(data) }
        }
        server.createContext("/listing") { ex ->
            synchronized(requests) { agents += ex.requestHeaders.getFirst("User-Agent") }
            val body = "<html>maps</html>".toByteArray()
            if (ex.requestURI.query == "missing") { ex.sendResponseHeaders(404, -1); ex.close(); return@createContext }
            ex.sendResponseHeaders(200, body.size.toLong()); ex.responseBody.use { it.write(body) }
        }
        server.start()
    }
    val agents = mutableListOf<String?>()

    @Test
    fun `catalog pages are read with a generic user agent, up to a size limit, and an HTTP error fails`() {
        assertEquals("<html>maps</html>", Http.text("$base/listing", maxBytes = 1000))
        assertTrue(agents.single()!!.startsWith("Ivan/") && "offline map viewer" in agents.single()!!, "nothing about the user: ${agents.single()}")
        kotlin.test.assertFailsWith<Exception> { Http.text("$base/listing", maxBytes = 5) }
        val e = kotlin.test.assertFailsWith<IllegalStateException> { Http.text("$base/listing?missing", maxBytes = 1000) }
        assertEquals("HTTP 404", e.message)
    }

    @AfterEach fun stop() = server.stop(0)

    private fun downloader(check: () -> Unit = {}) = Downloader(
        open = { url, from -> Http.open(url.replace(DemTiles.BASE_URL, "$base/skadi/"), from) },
        check = check, sleep = {}, freeBytes = { Long.MAX_VALUE },
    )

    @Test
    fun `a fresh download gets the whole file and reports progress`() {
        val file = File(tmp, "map.zip.part")
        var last = 0L
        downloader().fetchResumable("$base/map.zip", file, content.size.toLong()) { done, total -> last = done; assertEquals(content.size.toLong(), total) }
        assertContentEquals(content, file.readBytes())
        assertEquals(content.size.toLong(), last)
        assertEquals(etag, File(file.path + ".version").readText(), "the version stays known until the map is installed")
    }

    @Test
    fun `a partial file is continued with a range request of the same version`() {
        val file = File(tmp, "map.zip.part").apply { writeBytes(content.copyOf(300_000)) }
        File(file.path + ".version").writeText(etag)
        downloader().fetchResumable("$base/map.zip", file, content.size.toLong())
        assertContentEquals(content, file.readBytes())
        assertEquals("bytes=300000-" to etag, requests.single())
    }

    @Test
    fun `a changed file on the server is loaded again from the start`() {
        val file = File(tmp, "map.zip.part").apply { writeBytes(Random(2).nextBytes(300_000)) }
        File(file.path + ".version").writeText("\"old\"")
        downloader().fetchResumable("$base/map.zip", file, content.size.toLong())
        assertContentEquals(content, file.readBytes())
    }

    @Test
    fun `a complete download waiting for storage starts afresh when the map changed meanwhile`() {
        for (newSize in listOf(1_400_000, 600_000)) {
            content = Random(1).nextBytes(1_000_000); etag = "\"v1\""
            val file = File(tmp, "$newSize.zip.part")
            downloader().fetchResumable("$base/map.zip", file, content.size.toLong())
            content = Random(2).nextBytes(newSize); etag = "\"v2\""
            downloader().fetchResumable("$base/map.zip", file, content.size.toLong())
            assertContentEquals(content, file.readBytes(), "new size $newSize")
        }
    }

    @Test
    fun `bytes of an unknown version are not continued`() {
        val file = File(tmp, "map.zip.part").apply { writeBytes(Random(2).nextBytes(300_000)) }
        downloader().fetchResumable("$base/map.zip", file, content.size.toLong())
        assertContentEquals(content, file.readBytes())
        assertEquals(listOf<Pair<String?, String?>>(null to null), requests)
    }

    @Test
    fun `an unknown size with nothing left on the server loads the map again`() {
        val file = File(tmp, "map.zip.part").apply { writeBytes(Random(2).nextBytes(1_200_000)) }
        File(file.path + ".version").writeText("")
        downloader().fetchResumable("$base/map.zip", file, -1)
        assertContentEquals(content, file.readBytes())
    }

    @Test
    fun `a different size than the catalog says is an error`() {
        val e = assertFailsWith<IllegalArgumentException> { downloader().fetchResumable("$base/map.zip", File(tmp, "p"), 999L) }
        assertTrue("changed on the server" in e.message!!)
    }

    @Test
    fun `a connection that breaks often still gets there`() {
        breakAfter = 50_000; breaks = 12
        val file = File(tmp, "map.zip.part")
        downloader().fetchResumable("$base/map.zip", file, content.size.toLong())
        assertContentEquals(content, file.readBytes())
        assertEquals(13, requests.size)
    }

    @Test
    fun `a broken connection is resumed where it broke`() {
        breakAfter = 200_000; breaks = 2
        val file = File(tmp, "map.zip.part")
        downloader().fetchResumable("$base/map.zip", file, content.size.toLong())
        assertContentEquals(content, file.readBytes())
        assertEquals(3, requests.size)
        assertEquals(null, requests[0].first)
        assertTrue(requests[1].first!!.startsWith("bytes="))
    }

    @Test
    fun `a connection that brings nothing gives up after a few attempts`() {
        breakAfter = 0; breaks = 100
        assertFailsWith<IOException> { downloader().fetchResumable("$base/map.zip", File(tmp, "p"), content.size.toLong()) }
        assertEquals(Downloader.MAX_ATTEMPTS + 1, requests.size)
    }

    @Test
    fun `a busy server is asked again, a missing file is not`() {
        failures += listOf(500, 503, 429, 408)
        val file = File(tmp, "map.zip.part")
        downloader().fetchResumable("$base/map.zip", file, content.size.toLong())
        assertContentEquals(content, file.readBytes())
        assertEquals(5, requests.size)
        requests.clear(); failures += 404
        val e = assertFailsWith<IllegalArgumentException> { downloader().fetchResumable("$base/map.zip", File(tmp, "q"), content.size.toLong()) }
        assertEquals("HTTP 404", e.message)
        assertEquals(1, requests.size)
        requests.clear(); failures += List(50) { 503 }
        assertEquals("HTTP 503", assertFailsWith<IOException> { downloader().fetchResumable("$base/map.zip", File(tmp, "r"), content.size.toLong()) }.message)
        assertEquals(Downloader.MAX_ATTEMPTS + 1, requests.size)
    }

    @Test
    fun `cancel and stop end the transfer at once, without retries`() {
        for (signal in listOf(Cancelled(), Stopped())) {
            requests.clear()
            var blocks = 0
            val file = File(tmp, "p-${signal.message}")
            val e = assertFailsWith<IOException> {
                downloader(check = { if (++blocks > 2) throw signal }).fetchResumable("$base/map.zip", file, content.size.toLong())
            }
            assertEquals(signal::class, e::class)
            assertEquals(1, requests.size)
            assertTrue(file.length() < content.size, "stopped before the end")
        }
    }

    @Test
    fun `a complete partial file needs no request`() {
        val file = File(tmp, "p").apply { writeBytes(content) }
        downloader().fetchResumable("$base/map.zip", file, content.size.toLong())
        assertTrue(requests.isEmpty())
    }

    private fun mapZip(vararg entries: Pair<String, ByteArray>) = File(tmp, "dl.zip").also { f ->
        ZipOutputStream(f.outputStream()).use { z -> for ((n, d) in entries) { z.putNextEntry(ZipEntry(n)); z.write(d); z.closeEntry() } }
    }

    @Test
    fun `maps are unpacked by file name only, after the check`() {
        val maps = File(tmp, "maps").apply { mkdirs() }
        val zip = mapZip("Slovenia/../../Slovenia_oam.osm.map" to byteArrayOf(1, 2, 3), "readme.txt" to byteArrayOf(9))
        val checked = mutableListOf<String>()
        val names = downloader().unpackMaps(zip, maps) { checked += it.name }
        assertEquals(listOf("Slovenia_oam.osm.map"), names)
        assertEquals(listOf("Slovenia_oam.osm.map.tmp"), checked)
        assertEquals(listOf("Slovenia_oam.osm.map"), maps.list()!!.toList())
    }

    @Test
    fun `an unreadable map replaces nothing`() {
        val maps = File(tmp, "maps").apply { mkdirs() }
        File(maps, "A.map").writeText("old")
        val zip = mapZip("A.map" to byteArrayOf(1))
        assertFailsWith<IOException> { downloader().unpackMaps(zip, maps) { throw IllegalStateException("bad") } }
        assertEquals("old", File(maps, "A.map").readText())
        assertEquals(listOf("A.map"), maps.list()!!.toList(), "no temp file left")
    }

    @Test
    fun `an archive without a map fails`() {
        assertFailsWith<IllegalArgumentException> { downloader().unpackMaps(mapZip("a.txt" to byteArrayOf(1)), tmp) {} }
    }

    @Test
    fun `unpacking needs free space`() {
        val d = Downloader(check = {}, freeBytes = { 10L })
        assertFailsWith<NoStorage> { d.unpackMaps(mapZip("A.map" to byteArrayOf(1)), File(tmp, "m").apply { mkdirs() }) {} }
    }

    @Test
    fun `overview files are unpacked by their own extension`() {
        val maps = File(tmp, "maps").apply { mkdirs() }
        val zip = mapZip("OAM-World-1-8-J80.mbtiles" to byteArrayOf(1, 2), "Other.map" to byteArrayOf(3))
        assertEquals(listOf("OAM-World-1-8-J80.mbtiles"), downloader().unpackMaps(zip, maps, ".mbtiles") {})
        assertEquals(listOf("OAM-World-1-8-J80.mbtiles"), maps.list()!!.toList())
    }

    @Test
    fun `a bare overview file is checked, then moved into the maps folder`() {
        val maps = File(tmp, "maps").apply { mkdirs() }
        val part = File(tmp, "EP.mbtiles.part").apply { writeBytes(byteArrayOf(7)) }
        val checked = mutableListOf<String>()
        assertEquals("EP_x.mbtiles", downloader().installFile(part, maps, "EP x.mbtiles") { checked += it.name })
        assertEquals(listOf("EP.mbtiles.part"), checked)
        assertFalse(part.exists())
        assertContentEquals(byteArrayOf(7), File(maps, "EP_x.mbtiles").readBytes())
    }

    @Test
    fun `an unreadable bare overview is not installed`() {
        val maps = File(tmp, "maps").apply { mkdirs() }
        val part = File(tmp, "EP.mbtiles.part").apply { writeBytes(byteArrayOf(7)) }
        assertFailsWith<IOException> { downloader().installFile(part, maps, "EP.mbtiles") { error("bad") } }
        assertTrue(part.exists())
        assertEquals(0, maps.list()!!.size)
        // a failed rename (maps folder gone) is an error too
        assertFailsWith<IOException> { downloader().installFile(part, File(tmp, "missing"), "EP.mbtiles") {} }
    }

    private fun gz(data: ByteArray) = ByteArrayOutputStream().also { GZIPOutputStream(it).use { z -> z.write(data) } }.toByteArray()

    @Test
    fun `an elevation tile is stored as a readable zip`() {
        val hgt = ByteArray(1201 * 1201 * 2) { (it % 7).toByte() }
        tiles["N46E013"] = gz(hgt)
        assertTrue(downloader().fetchTile("N46E013", tmp))
        ZipFile(File(tmp, "N46E013.zip")).use { z -> assertContentEquals(hgt, z.getInputStream(z.getEntry("N46E013.hgt")).readBytes()) }
    }

    @Test
    fun `an elevation tile is tried again when the server is busy, not without end`() {
        tiles["N46E013"] = gz(ByteArray(1201 * 1201 * 2))
        tileFailures += listOf(503, 429)
        assertTrue(downloader().fetchTile("N46E013", tmp))
        tileFailures += List(20) { 503 }
        assertFailsWith<IOException> { downloader().fetchTile("N46E013", tmp) }
        assertEquals(20 - 1 - Downloader.MAX_ATTEMPTS, tileFailures.size)
        // Cancelled meanwhile: ends at once
        var n = 0
        assertFailsWith<Cancelled> { downloader(check = { if (++n == 2) throw Cancelled() }).fetchTile("N46E013", tmp) }
        assertEquals(20 - 2 - Downloader.MAX_ATTEMPTS, tileFailures.size)
    }

    @Test
    fun `a complete download stays when only storage or time was missing to unpack it`() {
        assertTrue(Downloader.keepsDownload(NoStorage())); assertTrue(Downloader.keepsDownload(Stopped()))
        assertFalse(Downloader.keepsDownload(Cancelled())); assertFalse(Downloader.keepsDownload(IOException("the download is damaged")))
    }

    @Test
    fun `the storage needed covers the rest of the ZIP and the unpacked map`() {
        assertEquals(2_500, Downloader.neededBytes(1_000, 0, overview = false, bare = false))
        assertEquals(1_500, Downloader.neededBytes(1_000, 1_000, overview = false, bare = false))
        assertEquals(2_100, Downloader.neededBytes(1_000, 600, overview = true, bare = false))
        assertEquals(400, Downloader.neededBytes(1_000, 600, overview = true, bare = true))
    }

    @Test
    fun `tiles the server doesn't have are skipped, wrong sizes refused`() {
        assertFalse(downloader().fetchTile("N00W030", tmp))
        tiles["N46E014"] = gz(ByteArray(1000))
        assertFailsWith<IOException> { downloader().fetchTile("N46E014", tmp) }
        assertTrue(tmp.list()!!.isEmpty(), "nothing stored, no temp file")
    }

    @Test
    fun `responses are size limited and names made safe`() {
        assertContentEquals(byteArrayOf(1, 2), Http.readLimited(byteArrayOf(1, 2).inputStream(), 2))
        assertFailsWith<IllegalStateException> { Http.readLimited(ByteArray(3).inputStream(), 2) }
        assertEquals("a_b_..__c.zip", Downloader.safeName("a b/..\\:c.zip"))
    }

    @Test
    fun `an archive that unpacks to far more than a map is refused`() {
        val maps = File(tmp, "maps").apply { mkdirs() }
        val zeros = ByteArray(Downloader.MIN_UNPACK_LIMIT.toInt() / 2 + 1)
        // Each entry stays below the limit, together they don't
        val e = assertFailsWith<IOException> { downloader().unpackMaps(mapZip("A.map" to zeros, "B.map" to zeros), maps) {} }
        assertTrue("far more" in e.message!!, e.message)
        assertEquals(listOf("A.map"), maps.list()!!.toList(), "no temp file left")
        assertEquals(listOf("A.map"), downloader().unpackMaps(mapZip("A.map" to zeros), maps) {})
    }

    @Test
    fun `the storage is watched while unpacking`() {
        val maps = File(tmp, "maps").apply { mkdirs() }
        var asked = 0
        val d = Downloader(check = {}, freeBytes = { if (asked++ == 0) Long.MAX_VALUE else Downloader.UNPACK_RESERVE - 1 })
        val e = assertFailsWith<NoStorage> { d.unpackMaps(mapZip("A.map" to ByteArray(17_000_000)), maps) {} }
        assertTrue("free storage" in e.message!!, e.message)
        // Too little from the start
        assertFailsWith<NoStorage> { Downloader(freeBytes = { Downloader.UNPACK_RESERVE }).unpackMaps(mapZip("A.map" to ByteArray(10)), maps) {} }
        assertTrue(maps.list()!!.isEmpty(), "no temp file left")
    }

    @Test
    fun `a damaged map is found by its checksum and replaces nothing`() {
        val maps = File(tmp, "maps").apply { mkdirs() }
        File(maps, "A.map").writeText("old")
        val data = Random(3).nextBytes(5000)
        val zip = File(tmp, "stored.zip")
        ZipOutputStream(zip.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("A.map").apply {
                method = ZipEntry.STORED; size = data.size.toLong(); crc = java.util.zip.CRC32().apply { update(data) }.value
            })
            z.write(data); z.closeEntry()
        }
        val bytes = zip.readBytes()
        bytes[2500] = (bytes[2500].toInt() xor 1).toByte()
        zip.writeBytes(bytes)
        assertEquals("the download is damaged", assertFailsWith<IOException> { downloader().unpackMaps(zip, maps) {} }.message)
        assertEquals("old", File(maps, "A.map").readText())
        assertEquals(listOf("A.map"), maps.list()!!.toList())
    }
}
