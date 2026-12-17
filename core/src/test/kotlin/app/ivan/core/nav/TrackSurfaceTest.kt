package app.ivan.core.nav

import app.ivan.core.GeoPoint
import app.ivan.core.destination
import app.ivan.core.gpx.Track
import app.ivan.core.gpx.TrackPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Surface classes, obstacles and the way grid in every direction (Review 18: branch coverage). */
class TrackSurfaceTest {

    private fun way(t: Track, from: Double, to: Double, vararg tags: Pair<String, String>, offsetM: Double = 4.0, sideDeg: Double = 90.0): MapWay {
        val pts = generateSequence(from) { it + 25.0 }.takeWhile { it <= to }.map { d ->
            t.poseAt(d).let { destination(GeoPoint(it.lat, it.lon), sideDeg, offsetM) }
        }.toList()
        return MapWay(pts.map { it.lat }.toDoubleArray(), pts.map { it.lon }.toDoubleArray(), tags.toMap())
    }

    private fun node(t: Track, along: Double, side: Double, vararg tags: Pair<String, String>) =
        t.poseAt(along).let { destination(GeoPoint(it.lat, it.lon), 90.0, side) }.let { MapNode(it.lat, it.lon, tags.toMap()) }

    @Test
    fun `every surface class rule`() {
        fun c(vararg tags: Pair<String, String>) = TrackSurface.classify(tags.toMap())
        assertEquals(SurfaceClass.PAVED, c("highway" to "track", "surface" to "asphalt"))
        assertEquals(SurfaceClass.TRAIL, c("highway" to "footway", "surface" to "paving_stones"))
        assertEquals(SurfaceClass.TRAIL, c("highway" to "bridleway", "surface" to "dirt"))
        assertEquals(SurfaceClass.GRAVEL, c("highway" to "track", "surface" to "fine_gravel"))
        assertEquals(SurfaceClass.UNPAVED, c("highway" to "residential", "surface" to "ground"))
        assertEquals(SurfaceClass.PAVED, c("highway" to "track", "tracktype" to "grade1"))
        assertEquals(SurfaceClass.GRAVEL, c("highway" to "track", "tracktype" to "grade2"))
        for (g in listOf("grade3", "grade4", "grade5", "nonsense")) assertEquals(SurfaceClass.UNPAVED, c("highway" to "track", "tracktype" to g), g)
        assertEquals(SurfaceClass.PAVED, c("highway" to "secondary", "surface" to "unknown_value"))
        assertNull(c("highway" to "construction"))
        assertNull(c("surface" to "asphalt"))
    }

    @Test
    fun `gates, barriers and fords are labelled, de-duplicated and only on the track`() {
        val t = buildTrack(0.0 to 3000.0, step = 20.0)
        val nodes = listOf(
            node(t, 300.0, 3.0, "barrier" to "lift_gate"),
            node(t, 310.0, 2.0, "barrier" to "swing_gate"),     // 10 m from the first gate: the same one
            node(t, 600.0, 2.0, "barrier" to "cattle_grid"),
            node(t, 900.0, 2.0, "barrier" to "kissing_gate"),
            node(t, 1200.0, 2.0, "barrier" to "fence"),        // not an obstacle for a rider
            node(t, 1500.0, 2.0, "ford" to "no"),
            node(t, 1800.0, 60.0, "barrier" to "gate"),        // 60 m beside the track
            node(t, 2100.0, 1.0, "ford" to "yes"),
            node(t, 2200.0, 1.0, "amenity" to "fuel"),         // neither barrier nor ford
        )
        val fordWay = way(t, 2400.0, 2450.0, "waterway" to "stream", "ford" to "yes", offsetM = 0.0, sideDeg = 0.0)
        val noFord = way(t, 2700.0, 2750.0, "waterway" to "stream", "ford" to "no", offsetM = 0.0, sideDeg = 0.0)
        val river = way(t, 2800.0, 2850.0, "waterway" to "river", offsetM = 0.0, sideDeg = 0.0) // no road, no ford
        val s = TrackSurface(t, listOf(fordWay, noFord, river), nodes)
        assertEquals(
            listOf(ObstacleKind.GATE to "Lift gate", ObstacleKind.GATE to "Cattle grid", ObstacleKind.BARRIER to "Kissing gate",
                ObstacleKind.FORD to "Ford", ObstacleKind.FORD to "Ford"),
            s.obstacles.onTrack.map { it.item.kind to it.item.label },
        )
    }

    @Test
    fun `ways are found in every direction, parallel ones only, the nearest wins`() {
        for (bearing in listOf(0.0, 90.0, 180.0, 270.0, 45.0, 135.0, 225.0, 315.0, 10.0, 260.0)) {
            val t = buildTrack(bearing to 1500.0, start = GeoPoint(46.001, 14.001), step = 20.0)
            val side = (bearing + 90) % 360
            val ways = listOf(
                way(t, 0.0, 1500.0, "highway" to "track", "tracktype" to "grade2", offsetM = 8.0, sideDeg = side),
                way(t, 500.0, 1000.0, "highway" to "tertiary", offsetM = 3.0, sideDeg = side),
            )
            val s = TrackSurface(t, ways, emptyList())
            assertEquals(SurfaceClass.GRAVEL, s.surfaceAt(200.0), "bearing $bearing")
            assertEquals(SurfaceClass.PAVED, s.surfaceAt(750.0), "bearing $bearing: the nearer way")
            assertEquals(SurfaceClass.GRAVEL, s.surfaceAt(1300.0), "bearing $bearing")
        }
    }

    @Test
    fun `a way drawn the other way round counts, a zero-length segment does not break anything`() {
        val t = buildTrack(0.0 to 1000.0, step = 20.0)
        val back = way(t, 0.0, 1000.0, "highway" to "track", "tracktype" to "grade1").let { w ->
            MapWay(w.lats.reversedArray(), w.lons.reversedArray(), w.tags)
        }
        val dot = t.poseAt(500.0).let { MapWay(doubleArrayOf(it.lat, it.lat), doubleArrayOf(it.lon, it.lon), mapOf("highway" to "path")) }
        val s = TrackSurface(t, listOf(dot, back), emptyList())
        assertEquals(SurfaceClass.PAVED, s.surfaceAt(500.0))
        assertEquals(SurfaceClass.PAVED, s.surfaceAt(-10.0), "before the start: the first run")
        assertEquals(SurfaceClass.PAVED, s.surfaceAt(5_000.0), "after the end: the last run")
        assertEquals(1.0, s.summaryKm[SurfaceClass.PAVED]!!, 0.03)
    }

    @Test
    fun `segments exactly through grid corners are indexed in every cell they touch`() {
        // Cells are 0.002° (surface) and 0.005° (matcher); these diagonals cross cell corners exactly (checked in IEEE doubles)
        for ((a, b) in listOf((46.0 to 14.0) to (46.004 to 14.004), (46.004 to 14.004) to (46.0 to 14.0))) {
            val t = Track("d", (0..40).map { TrackPoint(a.first + (b.first - a.first) * it / 40, a.second + (b.second - a.second) * it / 40) })
            val w = MapWay(doubleArrayOf(a.first, b.first), doubleArrayOf(a.second, b.second), mapOf("highway" to "track", "tracktype" to "grade3"))
            assertEquals(0.0, TrackSurface(t, listOf(w), emptyList()).summaryKm[SurfaceClass.UNKNOWN]!!, 0.03)
        }
        for ((a, b) in listOf((46.0 to 14.0) to (46.01 to 14.01), (46.01 to 14.01) to (46.0 to 14.0))) {
            val m = TrackMatcher(Track("m", listOf(TrackPoint(a.first, a.second), TrackPoint(b.first, b.second))))
            // Beside the corner cells: found through the cells the segment touches at the corner
            for (f in listOf(0.25, 0.5, 0.75)) {
                val q = GeoPoint(a.first + (b.first - a.first) * f, a.second + (b.second - a.second) * f)
                assertEquals(0.0, m.projectNear(q.lat, q.lon, 30.0)!!.first, 1.0)
            }
        }
    }

    @Test
    fun `no surface data for an empty map`() {
        val s = TrackSurface(buildTrack(0.0 to 500.0), emptyList(), emptyList())
        assertEquals(SurfaceClass.UNKNOWN, s.surfaceAt(250.0))
        assertEquals(listOf<Obstacle>(), s.obstacles.onTrack.map { it.item })
    }

    @Test
    fun `ways exactly along a parallel or a meridian, in both directions`() {
        for ((dLat, dLon) in listOf(0.0 to 1.0, 0.0 to -1.0, 1.0 to 0.0, -1.0 to 0.0)) {
            val pts = (0..100).map { TrackPoint(46.0011 + dLat * it * 1e-4, 14.0011 + dLon * it * 1e-4) }
            val t = Track("t", pts)
            val w = MapWay(pts.map { it.lat + dLon * 2e-5 }.toDoubleArray(), pts.map { it.lon + dLat * 2e-5 }.toDoubleArray(), mapOf("highway" to "track", "tracktype" to "grade2"))
            val s = TrackSurface(t, listOf(w), emptyList())
            assertEquals(0.0, s.summaryKm[SurfaceClass.UNKNOWN]!!, 0.03, "$dLat/$dLon")
            val m = TrackMatcher(t)
            val q = t.poseAt(300.0)
            assertEquals(300.0, m.update(q.lat, q.lon, null, 0.0, 1.0, 5.0, true).alongM, 1.0, "$dLat/$dLon")
        }
    }
}
