package app.ivan.core.nav

import app.ivan.core.GeoPoint
import app.ivan.core.destination
import app.ivan.core.gpx.GpxParser
import app.ivan.core.gpx.Track
import app.ivan.core.gpx.TrackPoint
import app.ivan.core.isNight
import app.ivan.core.sunTimes
import java.time.Instant
import java.time.ZonedDateTime
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NavExtrasTest {

    // ---------- sun times ----------

    private fun utc(s: String) = ZonedDateTime.parse(s).toInstant().toEpochMilli()

    @Test
    fun `sunrise and sunset in Ljubljana`() {
        // Ljubljana 46.05 N 14.51 E: 21 Jun 2026 sunrise ≈ 03:11 UTC, sunset ≈ 18:57 UTC
        val s = sunTimes(46.05, 14.51, utc("2026-06-21T12:00:00Z"))
        assertEquals(utc("2026-06-21T03:11:00Z").toDouble(), s.sunriseMs!!.toDouble(), 5 * 60_000.0)
        assertEquals(utc("2026-06-21T18:57:00Z").toDouble(), s.sunsetMs!!.toDouble(), 5 * 60_000.0)
        // 21 Dec 2026 sunrise ≈ 06:41 UTC, sunset ≈ 15:21 UTC
        val w = sunTimes(46.05, 14.51, utc("2026-12-21T12:00:00Z"))
        assertEquals(utc("2026-12-21T06:41:00Z").toDouble(), w.sunriseMs!!.toDouble(), 5 * 60_000.0)
        assertEquals(utc("2026-12-21T15:21:00Z").toDouble(), w.sunsetMs!!.toDouble(), 5 * 60_000.0)
        assertTrue(isNight(46.05, 14.51, utc("2026-12-21T17:00:00Z")))
        assertFalse(isNight(46.05, 14.51, utc("2026-12-21T12:00:00Z")))
    }

    @Test
    fun `polar day and night`() {
        assertTrue(sunTimes(69.65, 18.96, utc("2026-06-21T12:00:00Z")).polarDay) // Tromsø
        assertTrue(sunTimes(69.65, 18.96, utc("2026-12-21T12:00:00Z")).polarNight)
        assertTrue(isNight(69.65, 18.96, utc("2026-12-21T12:00:00Z")))
    }

    @Test
    fun `night far from Greenwich uses the local day`() {
        // Sydney: 20:00 UTC = 07:00 local next morning → day; 12:00 UTC = 23:00 local → night
        assertFalse(isNight(-33.87, 151.21, utc("2026-12-03T20:00:00Z")))
        assertTrue(isNight(-33.87, 151.21, utc("2026-12-03T12:00:00Z")))
        // Alaska: 08:00 UTC = 23:00 local → night; 22:00 UTC = 13:00 local → day
        assertTrue(isNight(61.22, -149.90, utc("2026-12-03T08:00:00Z")))
        assertFalse(isNight(61.22, -149.90, utc("2026-12-03T22:00:00Z")))
    }

    // ---------- GPX segment gaps ----------

    @Test
    fun `segments are joined unless the gap is large`() {
        val gpx = GpxParser.parse(
            """
            <gpx><trk><name>T</name>
              <trkseg><trkpt lat="46.0" lon="14.0"/><trkpt lat="46.001" lon="14.0"/></trkseg>
              <trkseg><trkpt lat="46.0015" lon="14.0"/><trkpt lat="46.002" lon="14.0"/></trkseg>
              <trkseg><trkpt lat="46.05" lon="14.0"/><trkpt lat="46.051" lon="14.0"/></trkseg>
            </trk></gpx>
            """.trimIndent().byteInputStream(),
        )
        assertEquals(listOf("T", "T (2)"), gpx.tracks.map { it.name })
        assertEquals(4, gpx.tracks[0].points.size) // first two segments joined (55 m gap)
    }

    // ---------- curve card in long hairpins ----------

    @Test
    fun `curve stays shown until its middle is passed`() {
        val t = buildTrack(0.0 to 500.0, 270.0 to 60.0, 180.0 to 500.0, 90.0 to 60.0, 0.0 to 500.0, step = 10.0)
        val d = CurveDetector(t, false)
        val first = d.curves.first()
        assertEquals(first, d.nextCurve(first.startM + 5))
        assertEquals(d.curves[1], d.nextCurve(first.endM + 1))
    }

    // ---------- along-track index ----------

    @Test
    fun `fuel stations along the track with detour`() {
        val t = buildTrack(0.0 to 10_000.0)
        val near = t.poseAt(3000.0).let { destination(GeoPoint(it.lat, it.lon), 90.0, 800.0) }
        val far = t.poseAt(6000.0).let { destination(GeoPoint(it.lat, it.lon), 90.0, 5000.0) }
        val e = NavigationEngine().apply { setTrack(t, false, emptyList()) }
        e.setTrackData(t, listOf(FuelStation(near.lat, near.lon, "OMV"), FuelStation(far.lat, far.lon, "far")), null, null)
        val p = t.poseAt(1000.0)
        val s = e.update(GpsFix(p.lat, p.lon, 10.0, 0.0, 5.0, 0))
        val f = assertNotNull(s.nextFuel)
        assertEquals("OMV", f.item.name)
        assertEquals(2000.0, f.distanceM, 10.0)
        assertEquals(800.0, f.offsetM, 10.0)

        // Reversing keeps the map data (it doesn't depend on the direction): the station is now behind → ahead from the end
        e.setTrack(t, true, emptyList())
        val q = t.poseAt(5000.0)
        val r = assertNotNull(e.update(GpsFix(q.lat, q.lon, 10.0, 180.0, 5.0, 0)).nextFuel)
        assertEquals("OMV", r.item.name)
        assertEquals(2000.0, r.distanceM, 10.0)
    }

    // ---------- surface + obstacles ----------

    private fun way(t: Track, from: Double, to: Double, vararg tags: Pair<String, String>, offsetM: Double = 4.0): MapWay {
        val pts = generateSequence(from) { it + 25.0 }.takeWhile { it <= to }.map { d ->
            t.poseAt(d).let { destination(GeoPoint(it.lat, it.lon), 90.0, offsetM) }
        }.toList()
        return MapWay(pts.map { it.lat }.toDoubleArray(), pts.map { it.lon }.toDoubleArray(), tags.toMap())
    }

    @Test
    fun `a long map way segment is indexed along its line, cheaply and completely`() {
        // 2-point way along the whole track (3 km in one segment): every sample finds it
        val t = buildTrack(0.0 to 3000.0, step = 20.0)
        val a = destination(t.points.first().toGeoPoint(), 90.0, 4.0); val b = destination(t.points.last().toGeoPoint(), 90.0, 4.0)
        val s = TrackSurface(t, listOf(MapWay(doubleArrayOf(a.lat, b.lat), doubleArrayOf(a.lon, b.lon), mapOf("highway" to "track", "tracktype" to "grade2"))), emptyList())
        assertEquals(3.0, s.summaryKm[SurfaceClass.GRAVEL]!!, 0.03)
        // A 4° diagonal segment (damaged map): indexed in well under a second (bounding box: out of memory)
        val diag = Track("d", (0..200).map { TrackPoint(46.0 + it * 1e-4, 14.0 + it * 1e-4) })
        val long = MapWay(doubleArrayOf(44.0, 48.0), doubleArrayOf(12.0, 16.0), mapOf("highway" to "track", "tracktype" to "grade3"))
        val t0 = System.nanoTime()
        val d = TrackSurface(diag, listOf(long), emptyList())
        assertTrue((System.nanoTime() - t0) / 1e6 < 1000, "built in ${(System.nanoTime() - t0) / 1e6} ms")
        assertEquals(SurfaceClass.UNPAVED, d.surfaceAt(1000.0))
        assertEquals(0.0, d.summaryKm[SurfaceClass.UNKNOWN]!!, 0.03)
    }

    @Test
    fun `surface classes and obstacles along the track`() {
        val t = buildTrack(0.0 to 3000.0, step = 20.0)
        val ways = listOf(
            way(t, 0.0, 1000.0, "highway" to "tertiary"),
            way(t, 1000.0, 2000.0, "highway" to "track", "tracktype" to "grade2"),
            way(t, 2000.0, 2600.0, "highway" to "track", "tracktype" to "grade4"),
            // crossing road perpendicular at 500 m must not win
            MapWay(doubleArrayOf(t.poseAt(500.0).lat, t.poseAt(500.0).lat), doubleArrayOf(13.99, 14.01), mapOf("highway" to "path")),
        )
        val gate = t.poseAt(1500.0).let { destination(GeoPoint(it.lat, it.lon), 90.0, 5.0) }
        val ford = t.poseAt(2300.0)
        val nodes = listOf(MapNode(gate.lat, gate.lon, mapOf("barrier" to "gate")), MapNode(ford.lat, ford.lon, mapOf("ford" to "fd_yes")))
        val s = TrackSurface(t, ways, nodes)
        assertEquals(SurfaceClass.PAVED, s.surfaceAt(500.0))
        assertEquals(SurfaceClass.GRAVEL, s.surfaceAt(1500.0))
        assertEquals(SurfaceClass.UNPAVED, s.surfaceAt(2300.0))
        assertEquals(SurfaceClass.UNKNOWN, s.surfaceAt(2900.0))
        assertEquals(1.0, s.summaryKm[SurfaceClass.PAVED]!!, 0.06)
        assertEquals(0.4, s.summaryKm[SurfaceClass.UNKNOWN]!!, 0.06)
        val obs = s.obstacles.onTrack.map { it.item.kind }
        assertEquals(listOf(ObstacleKind.GATE, ObstacleKind.FORD), obs)
        assertEquals(800.0, s.obstacles.nextAhead(1500.0 + 1, false, 0.0)!!.distanceM, 30.0)
        // reversed: next obstacle behind in track direction
        assertEquals(ObstacleKind.GATE, s.obstacles.nextAhead(2000.0, true, 0.0)!!.item.kind)
    }

    @Test
    fun `way classification`() {
        assertEquals(SurfaceClass.PAVED, TrackSurface.classify(mapOf("highway" to "residential")))
        assertEquals(SurfaceClass.GRAVEL, TrackSurface.classify(mapOf("highway" to "unclassified", "surface" to "gravel")))
        assertEquals(SurfaceClass.UNPAVED, TrackSurface.classify(mapOf("highway" to "track")))
        assertEquals(SurfaceClass.TRAIL, TrackSurface.classify(mapOf("highway" to "path", "surface" to "asphalt")))
        assertNull(TrackSurface.classify(mapOf("waterway" to "river")))
    }

    // ---------- elevation ----------

    @Test
    fun `elevation profile counts climb with hysteresis`() {
        // 2 km up 200 m, then 1 km down 100 m, with ±1 m noise
        val base = buildTrack(0.0 to 3000.0, step = 25.0)
        val pts = base.points.mapIndexed { i, p ->
            val d = base.cumulativeMeters[i]
            val e = (if (d <= 2000) d / 10 else 200 - (d - 2000) / 10) + if (i % 2 == 0) 1.0 else -1.0
            TrackPoint(p.lat, p.lon, e)
        }
        val t = Track("e", pts)
        val prof = assertNotNull(ElevationProfile.fromGpx(t))
        assertEquals(200.0, prof.totalUpM, 15.0)
        assertEquals(100.0, prof.totalDownM, 15.0)
        val c = prof.climbAhead(1000.0, reversed = false)
        assertEquals(100.0, c.upM, 15.0); assertEquals(100.0, c.downM, 15.0)
        val r = prof.climbAhead(1000.0, reversed = true)
        assertEquals(0.0, r.upM, 10.0); assertEquals(100.0, r.downM, 15.0)
        assertTrue(prof.ahead(1000.0, false, 1000.0).size in 20..22)
        assertNull(ElevationProfile.fromGpx(base)) // no elevation in GPX
    }

    @Test
    fun `engine reports near end`() {
        val t = buildTrack(0.0 to 2000.0, step = 20.0)
        val e = NavigationEngine().apply { setTrack(t, false, emptyList()) }
        var s: NavState? = null
        for (i in 0..5) { val p = t.poseAt(1750.0 + i * 10); s = e.update(GpsFix(p.lat, p.lon, 10.0, 0.0, 5.0, i * 1000L)) }
        assertTrue(s!!.nearEnd)
    }

    // ---------- standing still ----------

    @Test
    fun `standing still holds the position against GPS jitter`() {
        val e = NavigationEngine()
        val base = GeoPoint(46.3055, 13.4171)
        val shown = (0 until 20).map { k ->
            // ±3 m jitter, speed noise below walking pace
            val p = destination(base, (k * 137.0) % 360, 3.0)
            e.update(GpsFix(p.lat, p.lon, 0.3, null, 8.0, k * 1000L)).display
        }
        assertEquals(1, shown.map { it.lat to it.lon }.distinct().size, "position moved while standing")

        // A real move (15 m) is shown at once
        val moved = destination(base, 90.0, 15.0)
        val d = e.update(GpsFix(moved.lat, moved.lon, 0.5, null, 8.0, 20_000L)).display
        assertEquals(moved.lat, d.lat, 1e-9); assertEquals(moved.lon, d.lon, 1e-9)

        // Riding: every fix is shown, nothing held
        var last: DisplayPose? = null
        for (k in 1..5) {
            val p = destination(moved, 90.0, 15.0 + k * 3.0)
            val s = e.update(GpsFix(p.lat, p.lon, 10.0, 90.0, 5.0, 20_000L + k * 1000L)).display
            assertTrue(last == null || s != last); last = s
        }
    }

    @Test
    fun `standing off the track at 5 Hz keeps the shown position (the off-track line starts there)`() {
        val t = buildTrack(0.0 to 2000.0, step = 20.0)
        val e = NavigationEngine().apply { setTrack(t, false, emptyList()) }
        // 300 m beside the track's middle, ±3 m jitter, a fix every 200 ms
        val base = destination(GeoPoint(t.poseAt(1000.0).lat, t.poseAt(1000.0).lon), 90.0, 300.0)
        val states = (0 until 50).map { k ->
            val p = destination(base, (k * 137.0) % 360, 3.0)
            e.update(GpsFix(p.lat, p.lon, 0.05, 24.0, 3.5, k * 200L))
        }
        assertTrue(states.last().match!!.offTrack)
        assertEquals(1, states.drop(1).map { it.display.lat to it.display.lon }.distinct().size, "shown position wandered")
    }
}
