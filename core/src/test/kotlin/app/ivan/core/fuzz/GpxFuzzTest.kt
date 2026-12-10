package app.ivan.core.fuzz

import app.ivan.core.gpx.GpxFile
import app.ivan.core.gpx.GpxParseException
import app.ivan.core.gpx.GpxParser
import app.ivan.core.gpx.Track
import app.ivan.core.nav.ElevationProfile
import app.ivan.core.nav.GpsFix
import app.ivan.core.nav.NavigationEngine
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.test.Test
import kotlin.test.fail

/**
 * GPX files come from anywhere: a broken or hostile file may be rejected, but must neither hang nor crash the
 * parser – and whatever the parser accepts must not break the navigation that runs on it (matching, curves,
 * elevation) or show nonsense numbers. Iterations: `-Dfuzz.iterations=…` (default small, for every build).
 */
class GpxFuzzTest {
    private val iterations = System.getProperty("fuzz.iterations")?.toIntOrNull() ?: 300
    private val pool = Executors.newSingleThreadExecutor { Thread(it).apply { isDaemon = true } }

    @Test
    fun `mutated GPX files are rejected or navigated, never hang or crash`() {
        val seeds = listOf(seedGpx(points = 120, withEle = true, segments = 2), seedGpx(points = 40, withEle = false, segments = 1, route = true))
        val failures = mutableListOf<String>()
        for (iteration in 0 until iterations) {
            val m = Mutator(iteration.toLong())
            val input = m.mutate(seeds[iteration % seeds.size])
            val result = runCatching { withTimeout(5_000) { check(input) } }
            result.exceptionOrNull()?.let { e ->
                failures += "iteration $iteration: ${e::class.simpleName}: ${e.message?.take(160)}"
                if (failures.size == 1) java.io.File("build/fuzz-gpx-failure.gpx").also { it.parentFile.mkdirs() }.writeBytes(input)
            }
        }
        if (failures.isNotEmpty()) fail("${failures.size} of $iterations inputs failed:\n" + failures.take(15).joinToString("\n"))
    }

    private fun check(input: ByteArray) {
        val gpx: GpxFile = try {
            GpxParser.parse(input.inputStream(), "fuzz")
        } catch (e: GpxParseException) {
            return // rejected: fine
        }
        for (t in gpx.tracks.take(3)) navigate(t, gpx)
    }

    /** What NavService does with a followed track: prepare, then fixes along and beside it. */
    private fun navigate(t: Track, gpx: GpxFile) {
        val e = NavigationEngine()
        e.setTrack(t, false, gpx.waypoints)
        ElevationProfile.fromGpx(t)?.let { p ->
            e.setTrackData(t, emptyList(), null, p)
            check(p.totalUpM.isFinite() && p.totalDownM.isFinite() && p.maxM.isFinite()) { "elevation not finite: ${p.totalUpM} ${p.maxM}" }
        }
        val step = maxOf(1, t.points.size / 25)
        var time = 1_000_000L
        for ((n, i) in (t.points.indices step step).withIndex()) {
            val p = t.points[i]
            val off = if (n % 7 == 6) 0.01 else 0.0 // now and then ~1 km beside the track
            val s = e.update(GpsFix(p.lat + off, p.lon, 10.0, null, 5.0, time, receivedAtMs = time))
            time += 1000
            check(s.display.lat.isFinite() && s.display.lon.isFinite()) { "display pose not finite" }
            s.match?.let { check(it.alongM.isFinite() && it.remainingM.isFinite() && it.distanceToTrackM.isFinite()) { "match not finite: $it" } }
            s.climb?.let { check(it.upM.isFinite() && it.downM.isFinite()) { "climb not finite: $it" } }
            s.nextCurve?.let { check(it.distanceM.isFinite()) { "curve distance not finite" } }
        }
        e.setTrack(t, true, gpx.waypoints) // reverse
        e.update(GpsFix(t.points.last().lat, t.points.last().lon, 10.0, 180.0, 5.0, time, receivedAtMs = time))
    }

    private fun <T> withTimeout(ms: Long, block: () -> T): T {
        val f = pool.submit<T> { block() }
        try { return f.get(ms, TimeUnit.MILLISECONDS) } catch (e: TimeoutException) {
            f.cancel(true); throw IllegalStateException("hangs (> $ms ms)")
        } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e }
    }

    private fun seedGpx(points: Int, withEle: Boolean, segments: Int, route: Boolean = false): ByteArray = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\" creator=\"fuzz\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        append("<metadata><name>Fuzz ride</name></metadata>\n")
        append("<wpt lat=\"46.0100\" lon=\"14.0050\"><name>FUEL Petrol</name><desc>open 7–22</desc></wpt>\n")
        append("<wpt lat=\"46.0300\" lon=\"14.0100\"><name>GATE</name></wpt>\n")
        val tag = if (route) "rte" else "trk"
        val pt = if (route) "rtept" else "trkpt"
        append("<$tag><name>Stage 1 – Ščit</name>")
        for (s in 0 until segments) {
            if (!route) append("<trkseg>")
            for (i in 0 until points) {
                val k = s * points + i
                val lat = 46.0 + k * 0.0003 + (if (k % 9 < 4) 0.0001 else 0.0)
                val lon = 14.0 + k * 0.0002 * (if (k % 30 < 15) 1 else -1)
                append("<$pt lat=\"%.6f\" lon=\"%.6f\">".format(java.util.Locale.ROOT, lat, lon))
                if (withEle) append("<ele>%.1f</ele>".format(java.util.Locale.ROOT, 400 + 80 * kotlin.math.sin(k / 10.0)))
                append("<time>2026-07-12T10:%02d:%02dZ</time></$pt>".format(k / 60 % 60, k % 60))
            }
            if (!route) append("</trkseg>")
        }
        append("</$tag>\n</gpx>\n")
    }.toByteArray()
}
