package app.ivan.core.nav

import app.ivan.core.angleDiff
import app.ivan.core.gpx.Track
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min

/** A map way (e.g. read from the offline map) with OSM-like tags. */
class MapWay(val lats: DoubleArray, val lons: DoubleArray, val tags: Map<String, String>)

/** A map point (POI) with OSM-like tags. */
class MapNode(val lat: Double, val lon: Double, val tags: Map<String, String>)

/** Rough riding surface classes for an off-road motorcycle. */
enum class SurfaceClass { PAVED, GRAVEL, UNPAVED, TRAIL, UNKNOWN }

enum class ObstacleKind { GATE, BARRIER, FORD }

data class Obstacle(val kind: ObstacleKind, val lat: Double, val lon: Double, val label: String)

/** A run of the same surface along the track ([startM]..[endM] in track direction). */
data class SurfaceRun(val startM: Double, val endM: Double, val surface: SurfaceClass)

/**
 * Riding surface and obstacles along a track, derived from offline map data (like OsmAnd's
 * "road attributes" for a route): every [STEP_M] m the track is matched to the nearest roughly
 * parallel map way; gates/barriers and fords close to the track become obstacles.
 */
class TrackSurface(track: Track, ways: List<MapWay>, nodes: List<MapNode>) {

    val runs: List<SurfaceRun>
    /** Kilometers per surface class. */
    val summaryKm: Map<SurfaceClass, Double>
    val obstacles: AlongTrackIndex<Obstacle>

    private val length = track.lengthMeters

    init {
        val grid = SegmentGrid(ways.filter { classify(it.tags) != null || it.tags["ford"] != null })
        val classes = ArrayList<SurfaceClass>()
        var d = 0.0
        while (d <= length) {
            val a = track.poseAt((d - 10).coerceAtLeast(0.0)); val b = track.poseAt((d + 10).coerceAtMost(length))
            val p = track.poseAt(d)
            val bearing = localBearing(a.lat, a.lon, b.lat, b.lon)
            classes += grid.nearestParallel(p.lat, p.lon, bearing, MATCH_M)?.let { classify(it.tags) } ?: SurfaceClass.UNKNOWN
            d += STEP_M
        }
        val r = mutableListOf<SurfaceRun>()
        classes.forEachIndexed { i, c ->
            val start = i * STEP_M; val end = min(length, (i + 1) * STEP_M)
            if (r.isNotEmpty() && r.last().surface == c) r[r.size - 1] = r.last().copy(endM = end) else r += SurfaceRun(start, end, c)
        }
        runs = r
        summaryKm = SurfaceClass.entries.associateWith { c -> r.filter { it.surface == c }.sumOf { it.endM - it.startM } / 1000.0 }

        // Obstacles: gates/barriers (points) and fords (points or ford ways crossing/along the track)
        val obs = mutableListOf<Obstacle>()
        for (n in nodes) obstacleOf(n.tags)?.let { (k, label) -> obs += Obstacle(k, n.lat, n.lon, label) }
        for (w in ways) if (w.tags["ford"] != null && w.tags["ford"] != "no") {
            val i = w.lats.size / 2
            obs += Obstacle(ObstacleKind.FORD, w.lats[i], w.lons[i], "Ford")
        }
        // Project first (keeps only those on the track), then de-duplicate the few that remain
        val near = AlongTrackIndex(track, obs, OBSTACLE_M, { it.lat }, { it.lon }).onTrack.map { it.item }
        obstacles = AlongTrackIndex(track, dedupe(near), OBSTACLE_M, { it.lat }, { it.lon })
    }

    /** Surface at [alongM] (track direction). */
    fun surfaceAt(alongM: Double): SurfaceClass {
        var lo = 0; var hi = runs.size - 1
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (runs[mid].endM < alongM) lo = mid + 1 else hi = mid }
        return runs.getOrNull(lo)?.surface ?: SurfaceClass.UNKNOWN
    }

    companion object {
        const val STEP_M = 20.0
        const val MATCH_M = 15.0
        const val OBSTACLE_M = 15.0

        private val PAVED_SURFACE = setOf("asphalt", "paved", "concrete", "smooth_paved", "rough_paved", "paving_stones", "sett", "cobblestone")
        private val GRAVEL_SURFACE = setOf("gravel", "compacted", "fine_gravel", "pebblestone")
        private val UNPAVED_SURFACE = setOf("unpaved", "raw", "ground", "dirt", "earth", "grass", "mud", "sand", "rock", "rough")
        private val ROADS = setOf(
            "motorway", "motorway_link", "trunk", "trunk_link", "primary", "primary_link", "secondary", "secondary_link",
            "tertiary", "tertiary_link", "unclassified", "residential", "living_street", "service", "road",
        )
        private val TRAILS = setOf("path", "footway", "bridleway", "cycleway", "steps", "via_ferrata", "pedestrian")

        /** Surface class of a way, null if it is not a way one could ride on. */
        fun classify(tags: Map<String, String>): SurfaceClass? {
            val hw = tags["highway"] ?: return null
            val surface = tags["surface"]
            return when {
                surface in PAVED_SURFACE -> if (hw in TRAILS) SurfaceClass.TRAIL else SurfaceClass.PAVED
                hw in TRAILS -> SurfaceClass.TRAIL
                surface in GRAVEL_SURFACE -> SurfaceClass.GRAVEL
                surface in UNPAVED_SURFACE -> SurfaceClass.UNPAVED
                hw == "track" -> when (tags["tracktype"]) {
                    "grade1" -> SurfaceClass.PAVED
                    "grade2" -> SurfaceClass.GRAVEL
                    "grade3", "grade4", "grade5" -> SurfaceClass.UNPAVED
                    else -> SurfaceClass.UNPAVED
                }
                hw in ROADS -> SurfaceClass.PAVED // roads without surface tag are almost always paved
                else -> null
            }
        }

        private val GATES = setOf("gate", "lift_gate", "swing_gate", "chain", "cattle_grid")
        private val BLOCKING = setOf("block", "bollard", "log", "kissing_gate", "stile", "turnstile", "cycle_barrier", "border_control", "toll_booth")

        private fun obstacleOf(tags: Map<String, String>): Pair<ObstacleKind, String>? {
            val b = tags["barrier"]
            if (b != null) return when (b) {
                in GATES -> ObstacleKind.GATE to b.replace('_', ' ').replaceFirstChar { it.uppercase() }
                in BLOCKING -> ObstacleKind.BARRIER to b.replace('_', ' ').replaceFirstChar { it.uppercase() }
                else -> null
            }
            val f = tags["ford"]
            if (f != null && f != "no") return ObstacleKind.FORD to "Ford"
            return null
        }

        private fun dedupe(obs: List<Obstacle>): List<Obstacle> {
            val out = mutableListOf<Obstacle>()
            for (o in obs) if (out.none { it.kind == o.kind && approxM(it.lat, it.lon, o.lat, o.lon) < 25 }) out += o
            return out
        }

        private fun approxM(la1: Double, lo1: Double, la2: Double, lo2: Double): Double =
            hypot((la2 - la1) * 111_320.0, (lo2 - lo1) * 111_320.0 * cos(Math.toRadians(la1)))

        private fun localBearing(la1: Double, lo1: Double, la2: Double, lo2: Double): Double =
            (Math.toDegrees(atan2((lo2 - lo1) * cos(Math.toRadians(la1)), la2 - la1)) + 360) % 360
    }

    /** Grid of way segments for nearest-parallel queries. */
    private class SegmentGrid(private val ways: List<MapWay>) {
        private val cell = 0.002 // ≈ 220 m
        private val grid = HashMap<Long, MutableList<Long>>() // value = way index shl 32 | segment index

        init {
            // Only the cells along each segment, not its whole bounding box: a long segment (damaged map) costs
            // cells in proportion to its length, not its area
            ways.forEachIndexed { wi, w ->
                for (i in 0 until w.lats.size - 1) {
                    val v = (wi.toLong() shl 32) or i.toLong()
                    forEachCellOnLine(w.lons[i] / cell, w.lats[i] / cell, w.lons[i + 1] / cell, w.lats[i + 1] / cell) { gx, gy ->
                        val list = grid.getOrPut(key(gx, gy)) { ArrayList(2) }
                        if (list.lastOrNull() != v) list += v
                    }
                }
            }
        }

        /** Nearest way within [maxM] whose direction differs by ≤ 35° (either way round) from [bearing]. */
        fun nearestParallel(lat: Double, lon: Double, bearing: Double, maxM: Double): MapWay? {
            val kx = 111_320.0 * cos(Math.toRadians(lat)); val ky = 111_320.0
            val gy = floor(lat / cell).toLong(); val gx = floor(lon / cell).toLong()
            var best: MapWay? = null; var bestD = maxM
            for (x in gx - 1..gx + 1) for (y in gy - 1..gy + 1) {
                val list = grid[key(x, y)] ?: continue
                for (v in list) {
                    val w = ways[(v ushr 32).toInt()]; val i = (v and 0xffffffffL).toInt()
                    val ax = (w.lons[i] - lon) * kx; val ay = (w.lats[i] - lat) * ky
                    val bx = (w.lons[i + 1] - lon) * kx; val by = (w.lats[i + 1] - lat) * ky
                    val dx = bx - ax; val dy = by - ay; val len2 = dx * dx + dy * dy
                    if (len2 == 0.0) continue
                    val t = ((-ax * dx - ay * dy) / len2).coerceIn(0.0, 1.0)
                    val dist = hypot(ax + t * dx, ay + t * dy)
                    if (dist >= bestD) continue
                    val segBearing = (Math.toDegrees(atan2(dx, dy)) + 360) % 360
                    val diff = abs(angleDiff(bearing, segBearing)).let { min(it, 180 - it) }
                    if (diff <= 35) { best = w; bestD = dist }
                }
            }
            return best
        }

        private fun key(gx: Long, gy: Long) = (gx shl 32) xor (gy and 0xffffffffL)
    }
}
