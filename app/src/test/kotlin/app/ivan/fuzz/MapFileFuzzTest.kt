package app.ivan.fuzz

import org.mapsforge.core.model.Tile
import org.mapsforge.core.util.MercatorProjection
import org.mapsforge.map.reader.MapFile
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.fail
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * Map files come from the rider ("Add map", USB copy) – a broken one must be skipped, not crash Ivan. Opening
 * (MapStorage) catches everything; reading tiles happens in Mapsforge's render threads and in the track data
 * loader. This flips bytes in a real map (header and tile data) and reads tiles: which errors come out of
 * Mapsforge, and does anything hang? Needs a local map in testdata/maps (not in the repository).
 */
class MapFileFuzzTest {
    private val iterations = System.getProperty("fuzz.iterations")?.toIntOrNull() ?: 200
    private val pool = Executors.newSingleThreadExecutor { Thread(it).apply { isDaemon = true } }

    @Test
    fun `corrupted map files are rejected or read, report what escapes from tile reading`() {
        val source = File(System.getProperty("ivan.testdata") ?: "testdata", "maps").listFiles { f -> f.name.endsWith(".map") }
            ?.minByOrNull { it.length() }
        assumeTrue(source != null, "no map in testdata/maps")
        val work = File.createTempFile("fuzz", ".map").apply { deleteOnExit() }
        source!!.copyTo(work, overwrite = true)
        val center = MapFile(work, null).let { m -> try { m.boundingBox().centerPoint } finally { m.close() } }
        val lat = center.latitude; val lon = center.longitude
        val escaped = HashMap<String, Int>(); val examples = HashMap<String, String>()
        var rejected = 0; var hangs = 0
        try {
            for (i in 0 until iterations) {
                val r = Random(i.toLong())
                val changes = corrupt(work, r)
                try {
                    val map = runCatching { MapFile(work, null) }.getOrElse { rejected++; null } ?: continue
                    try {
                        val outcome = runCatching { withTimeout(10_000) { readAround(map, lat, lon, r) } }
                        outcome.exceptionOrNull()?.let { e ->
                            if (e.message?.startsWith("hangs") == true) hangs++
                            val k = e::class.java.name
                            escaped[k] = (escaped[k] ?: 0) + 1
                            examples.putIfAbsent(k, "iteration $i: ${e.message?.take(100)} at ${e.stackTrace.firstOrNull()}")
                        }
                    } finally {
                        map.close()
                    }
                } finally {
                    restore(work, changes)
                }
            }
        } finally {
            work.delete()
        }
        println("map fuzz: $iterations corrupted maps, $rejected rejected when opened, escaped from tile reading: $escaped, hangs: $hangs")
        examples.values.forEach { println("  $it") }
        if (hangs > 0 || escaped.keys.any { !it.endsWith("Exception") }) fail("hangs: $hangs, escaped: $escaped\n${examples.values.joinToString("\n")}")
    }

    /** Reads map, POI and label data at the zoom levels Ivan renders, around the map's center. */
    private fun readAround(map: MapFile, lat: Double, lon: Double, r: Random) {
        for (zoom in listOf(8, 11, 14, 16)) {
            val size = MercatorProjection.getMapSize(zoom.toByte(), 256)
            val tx = (MercatorProjection.longitudeToPixelX(lon, size) / 256).toInt()
            val ty = (MercatorProjection.latitudeToPixelY(lat, size) / 256).toInt()
            for (dx in -2..2) for (dy in -2..2) {
                val t = Tile(tx + dx + r.nextInt(-3, 4), ty + dy + r.nextInt(-3, 4), zoom.toByte(), 256)
                map.readMapData(t); map.readPoiData(t)
            }
        }
    }

    /** Overwrites a few bytes – in the header (first 64 KB) or anywhere – and returns the originals. */
    private fun corrupt(f: File, r: Random): List<Pair<Long, ByteArray>> = RandomAccessFile(f, "rw").use { raf ->
        List(1 + r.nextInt(6)) {
            val pos = if (r.nextBoolean()) r.nextLong(minOf(65_536L, raf.length())) else r.nextLong(raf.length())
            val len = 1 + r.nextInt(8)
            val old = ByteArray(len); raf.seek(pos); raf.read(old)
            raf.seek(pos); raf.write(ByteArray(len) { if (r.nextInt(3) == 0) 0xFF.toByte() else r.nextInt(256).toByte() })
            pos to old
        }
    }

    private fun restore(f: File, changes: List<Pair<Long, ByteArray>>) = RandomAccessFile(f, "rw").use { raf ->
        for ((pos, old) in changes.asReversed()) { raf.seek(pos); raf.write(old) }
    }

    private fun <T> withTimeout(ms: Long, block: () -> T): T {
        val f = pool.submit<T> { block() }
        try { return f.get(ms, TimeUnit.MILLISECONDS) } catch (e: TimeoutException) {
            f.cancel(true); throw IllegalStateException("hangs (> $ms ms)")
        } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e }
    }
}
