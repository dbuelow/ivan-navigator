package app.ivan.core.nav

import app.ivan.core.METERS_PER_DEGREE
import app.ivan.core.angleDiff
import app.ivan.core.gpx.Track
import app.ivan.core.normalizeDegrees
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Result of matching a position to the track. */
data class TrackMatch(
    /** Distance to the track in meters. */
    val distanceToTrackM: Double,
    /** Distance along the track of the nearest track point (in track direction, independent of [reversed]). */
    val alongM: Double,
    /** Remaining distance to the end in travel direction. */
    val remainingM: Double,
    /** Distance already covered in travel direction. */
    val doneM: Double,
    /** Track bearing at the matched point in travel direction (degrees). */
    val trackBearingDeg: Double,
    /** Bearing from the position to the nearest track point (degrees) – guidance back to the track. */
    val bearingToTrackDeg: Double,
    /** Off-track state with hysteresis (for the warning display). */
    val offTrack: Boolean,
    /** Nearest point on the track. */
    val nearestLat: Double,
    val nearestLon: Double,
)

/** Nearest point of a track: distance to it, distance along the track, and the track's bearing there (track direction). */
data class TrackNear(val distM: Double, val alongM: Double, val bearingDeg: Double)

/**
 * Matches GPS positions to a track – robust against crossings, out-and-back spurs (there and back
 * on the same way) and loops, which are common on TET/ACT.
 *
 * Approach:
 * - Projection onto line segments (not points – point spacing of up to ~800 m occurs), in a local
 *   planar frame around the GPS position (accurate for tracks of any extent, e.g. TET Norway 58°–71°).
 * - Progress based: candidates are scored by distance, heading agreement and closeness to the
 *   expected position along the track. This keeps the match from jumping to the wrong part of
 *   the track at crossings and on sections ridden twice.
 * - Global search over the whole track (spatial index) when progress is lost.
 * - Off-track with hysteresis against false alarms, aware of GPS accuracy:
 *   enter when farther than max([offTrackEnterM], 1.5 × accuracy) for [offTrackEnterFixes] fixes,
 *   or immediately when farther than [movingAwayM] and the distance keeps growing (riding away);
 *   or immediately when clearly far away (beyond [clearlyAwayM] and 3 × accuracy – e.g. following a track
 *   from home); leave below [offTrackExitM]; other fixes worse than [maxUsableAccuracyM] don't change the state.
 *   The off-track rules count fixes about a second apart: with a faster receiver only every ~1 s fix decides.
 */
class TrackMatcher(
    private val track: Track,
    reversed: Boolean = false,
    private val offTrackEnterM: Double = 50.0,
    private val offTrackExitM: Double = 30.0,
    private val offTrackEnterFixes: Int = 5,
    private val movingAwayM: Double = 30.0,
    private val maxUsableAccuracyM: Double = 100.0,
    private val clearlyAwayM: Double = 1_000.0,
) {
    var reversed: Boolean = reversed
        set(value) { if (field != value) { field = value; reset() } }

    private val n = track.points.size
    private val cum = track.cumulativeMeters
    private val lats = DoubleArray(n) { track.points[it].lat }
    private val lons = DoubleArray(n) { track.points[it].lon }

    // Spatial grid in degrees: cell → segment indices
    private val cellDeg = 0.005 // ≈ 550 m north-south
    private val grid: Map<Long, IntArray> = buildGrid()

    private var lastAlong: Double? = null
    private var offTrack = false
    private var farCount = 0
    private val recentDistances = ArrayDeque<Double>()

    fun reset() {
        lastAlong = null
        offTrack = false
        farCount = 0
        recentDistances.clear()
    }

    /** How often the global search ran (tests). */
    internal var globalSearches = 0
        private set

    /**
     * @param headingDeg smoothed heading or null (standing/unknown)
     * @param speedMps current speed (for the expected progress), null = unknown
     * @param dtSeconds time since the previous fix
     * @param accuracyM horizontal GPS accuracy (68 %), null = unknown
     * @param decide this fix counts for the off-track state (about one per second, see [NavigationEngine])
     */
    fun update(
        lat: Double, lon: Double, headingDeg: Double?, speedMps: Double?,
        dtSeconds: Double = 1.0, accuracyM: Double? = null, decide: Boolean = true,
    ): TrackMatch {
        val frame = Frame(lat, lon)
        val dir = if (reversed) -1.0 else 1.0
        val dt = dtSeconds.coerceIn(0.02, 600.0)

        val last = lastAlong
        val expected = last?.let { it + dir * (speedMps ?: 0.0) * dt }

        var best: Candidate? = null
        if (last != null) {
            // Local search: window around the expected position along the track
            val reach = 300.0 + (speedMps ?: 10.0) * dt * 3
            val from = min(last - 300.0 * dir, last + reach * dir)
            val to = max(last - 300.0 * dir, last + reach * dir)
            // Between deciding fixes the local result is kept however far away (see the global search below)
            best = bestCandidate(segmentsInRange(from, to), frame, headingDeg, expected, maxDist = if (decide) 5_000.0 else Double.MAX_VALUE)
        }
        // Progress lost (start, far away, shortcut) → global search. Far from a long track it scans every segment:
        // only on the fixes that decide (about one a second, also with 5–10 Hz) – the others continue locally
        if (best == null || (decide && best.dist > offTrackEnterM * 2)) {
            globalSearches++
            // Fresh start: on a loop (start = end) the start is as near as the end – riding begins at the start
            val fresh = last == null
            val global = bestCandidate(segmentsNear(lat, lon, frame), frame, headingDeg, null, preferStart = fresh)
                ?: bestCandidate(0 until n - 1, frame, headingDeg, null, maxDist = Double.MAX_VALUE, preferStart = fresh)!!
            if (best == null || global.cost < best.cost) best = global
        }

        lastAlong = best.along
        if (decide) updateOffTrack(best.dist, accuracyM)

        val segBearing = bearingOfSegment(best.seg)
        val travelBearing = if (reversed) normalizeDegrees(segBearing + 180) else segBearing
        val length = track.lengthMeters
        return TrackMatch(
            distanceToTrackM = best.dist,
            alongM = best.along,
            remainingM = if (reversed) best.along else length - best.along,
            doneM = if (reversed) length - best.along else best.along,
            trackBearingDeg = travelBearing,
            bearingToTrackDeg = normalizeDegrees(Math.toDegrees(atan2(best.x, best.y))),
            offTrack = offTrack,
            nearestLat = frame.lat(best.y),
            nearestLon = frame.lon(best.x),
        )
    }

    /**
     * Nearest point of the track within [maxM] as (distance, along), or null – for projecting many
     * items (fuel stations, obstacles, waypoints) at once: searches only the grid cells in range, no
     * full scan, and leaves the matching state untouched.
     */
    fun projectNear(lat: Double, lon: Double, maxM: Double): Pair<Double, Double>? =
        nearestWithin(lat, lon, maxM)?.let { it.dist to it.along }

    /**
     * Nearest point of the track within [maxM] with the track's bearing there (in track direction) – for picking the
     * track one rides on ([TrackSelector]). Like [projectNear] it leaves the matching state untouched.
     */
    fun nearest(lat: Double, lon: Double, maxM: Double): TrackNear? =
        nearestWithin(lat, lon, maxM)?.let { TrackNear(it.dist, it.along, bearingOfSegment(it.seg)) }

    private fun nearestWithin(lat: Double, lon: Double, maxM: Double): Candidate? {
        val box = track.boundingBox
        val padLat = maxM / METERS_PER_DEGREE
        val padLon = maxM / (METERS_PER_DEGREE * cos(Math.toRadians(lat)).coerceAtLeast(0.01))
        if (lat < box.minLat - padLat || lat > box.maxLat + padLat || lon < box.minLon - padLon || lon > box.maxLon + padLon) return null
        val cy = floor(lat / cellDeg).toLong(); val cx = floor(lon / cellDeg).toLong()
        val ry = (maxM / (cellDeg * METERS_PER_DEGREE)).toLong() + 1
        val rx = (maxM / (cellDeg * METERS_PER_DEGREE * cos(Math.toRadians(lat)).coerceAtLeast(0.01))).toLong() + 1
        val segs = HashSet<Int>()
        for (gx in cx - rx..cx + rx) for (gy in cy - ry..cy + ry) grid[cellKey(gx, gy)]?.forEach { segs += it }
        return bestCandidate(segs, Frame(lat, lon), null, null, maxDist = maxM)
    }

    /** Local planar frame (meters) centered on the GPS position. */
    private class Frame(val lat0: Double, val lon0: Double) {
        val kx = METERS_PER_DEGREE * cos(Math.toRadians(lat0))
        fun x(lon: Double) = (lon - lon0) * kx
        fun y(lat: Double) = (lat - lat0) * METERS_PER_DEGREE
        fun lat(y: Double) = lat0 + y / METERS_PER_DEGREE
        fun lon(x: Double) = lon0 + x / kx
    }

    private data class Candidate(val seg: Int, val dist: Double, val along: Double, val x: Double, val y: Double, val cost: Double)

    private fun bestCandidate(
        segments: Iterable<Int>, f: Frame, heading: Double?, expected: Double?,
        maxDist: Double = 5_000.0, preferStart: Boolean = false,
    ): Candidate? {
        val length = track.lengthMeters
        var best: Candidate? = null
        for (i in segments) {
            val ax = f.x(lons[i]); val ay = f.y(lats[i]); val bx = f.x(lons[i + 1]); val by = f.y(lats[i + 1])
            val dx = bx - ax; val dy = by - ay
            val len2 = dx * dx + dy * dy
            // GPS position is the origin of the frame
            val t = if (len2 == 0.0) 0.0 else ((-ax * dx - ay * dy) / len2).coerceIn(0.0, 1.0)
            val qx = ax + t * dx; val qy = ay + t * dy
            val dist = hypot(qx, qy)
            if (dist > maxDist) continue
            val along = cum[i] + t * (cum[i + 1] - cum[i])

            var cost = dist
            if (heading != null && len2 > 0.0) {
                // Segment direction opposite to own movement → expensive (return leg of a spur)
                val segBearing = normalizeDegrees(Math.toDegrees(atan2(dx, dy)) + if (reversed) 180.0 else 0.0)
                val diff = abs(angleDiff(heading, segBearing))
                if (diff > 100) cost += 60.0 else if (diff > 60) cost += 15.0
            }
            if (expected != null) {
                // Continuity: far from the expected position along the track → more expensive
                cost += 0.10 * abs(along - expected)
            }
            // Up to 25 m for the end: decides only between parts about equally near (start and end of a loop)
            if (preferStart && length > 0.0) cost += START_BIAS_M * (if (reversed) length - along else along) / length
            if (best == null || cost < best.cost) best = Candidate(i, dist, along, qx, qy, cost)
        }
        return best
    }

    private fun updateOffTrack(dist: Double, accuracy: Double?) {
        val acc = accuracy ?: 0.0
        // Clearly far away – no need to wait for confirmation, even with a poor fix
        if (!offTrack && dist > max(clearlyAwayM, 3 * acc)) { offTrack = true; farCount = 0 }
        if (acc > maxUsableAccuracyM) return // too imprecise to decide anything
        recentDistances.addLast(dist)
        while (recentDistances.size > 4) recentDistances.removeFirst()

        if (offTrack) {
            if (dist < max(offTrackExitM, acc)) { offTrack = false; farCount = 0 }
            return
        }
        val enter = max(offTrackEnterM, 1.5 * acc)
        farCount = if (dist > enter) farCount + 1 else 0
        if (farCount >= offTrackEnterFixes) offTrack = true

        // Riding away from the track: distance grew by ≥ 2 m on each of the last 3 fixes
        val d = recentDistances
        val growing = d.size == 4 && (1..3).all { d[it] - d[it - 1] >= 2.0 }
        if (growing && dist > max(movingAwayM, 1.5 * acc) && acc <= 25.0) offTrack = true
    }

    private fun bearingOfSegment(i: Int): Double {
        // For zero-length segments use the next real segment
        var a = i; var b = i + 1
        while (b < n - 1 && lats[a] == lats[b] && lons[a] == lons[b]) b++
        while (a > 0 && lats[a] == lats[b] && lons[a] == lons[b]) a--
        val f = Frame(lats[a], lons[a])
        return normalizeDegrees(Math.toDegrees(atan2(f.x(lons[b]), f.y(lats[b]))))
    }

    /** Segments touching the along-track range [from, to]. */
    private fun segmentsInRange(from: Double, to: Double): IntRange {
        val lo = lowerSegment(from.coerceIn(0.0, cum.last()))
        val hi = lowerSegment(to.coerceIn(0.0, cum.last()))
        return lo..min(hi, n - 2)
    }

    private fun lowerSegment(d: Double): Int {
        var lo = 0; var hi = n - 1
        while (hi - lo > 1) {
            val mid = (lo + hi) ushr 1
            if (cum[mid] <= d) lo = mid else hi = mid
        }
        return min(lo, n - 2)
    }

    /**
     * The segments around the position that can hold the best candidate: all as near as the nearest one plus what
     * direction and start cost at most ([MAX_EXTRA_COST_M]). Empty if there is none within 8 cells.
     */
    private fun segmentsNear(lat: Double, lon: Double, f: Frame): Set<Int> {
        var r = 1L
        while (r <= 8) {
            val found = segmentsInCells(lat, lon, r, r)
            if (found.isNotEmpty()) {
                // A segment in a corner of the square can be farther than one just outside its edge
                val reach = found.minOf { distanceTo(it, f) } + MAX_EXTRA_COST_M
                val rx = cellsLon(reach, lat); val ry = cellsLat(reach)
                return if (rx <= r && ry <= r) found else segmentsInCells(lat, lon, rx, ry)
            }
            r *= 2
        }
        return emptySet()
    }

    private fun segmentsInCells(lat: Double, lon: Double, rx: Long, ry: Long): Set<Int> {
        val cy = floor(lat / cellDeg).toLong(); val cx = floor(lon / cellDeg).toLong()
        val result = HashSet<Int>()
        for (gx in cx - rx..cx + rx) for (gy in cy - ry..cy + ry) grid[cellKey(gx, gy)]?.forEach { result += it }
        return result
    }

    /** Cells to look into on each side for everything within [m] meters. */
    private fun cellsLat(m: Double) = (m / (cellDeg * METERS_PER_DEGREE)).toLong() + 1
    private fun cellsLon(m: Double, lat: Double) =
        (m / (cellDeg * METERS_PER_DEGREE * cos(Math.toRadians(lat)).coerceAtLeast(0.01))).toLong() + 1

    /** Distance from the position (origin of [f]) to segment [i]. */
    private fun distanceTo(i: Int, f: Frame): Double {
        val ax = f.x(lons[i]); val ay = f.y(lats[i])
        val dx = f.x(lons[i + 1]) - ax; val dy = f.y(lats[i + 1]) - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0.0) 0.0 else ((-ax * dx - ay * dy) / len2).coerceIn(0.0, 1.0)
        return hypot(ax + t * dx, ay + t * dy)
    }

    /**
     * Each segment goes into the cells its line passes through (grid traversal), not into all cells of its
     * bounding box: the cost grows with the segment's length, not its area – a long diagonal segment (e.g. to a
     * glitched point far away) would otherwise cover millions of cells.
     */
    private fun buildGrid(): Map<Long, IntArray> {
        val m = HashMap<Long, MutableList<Int>>()
        for (i in 0 until n - 1) {
            forEachCellOnLine(lons[i] / cellDeg, lats[i] / cellDeg, lons[i + 1] / cellDeg, lats[i + 1] / cellDeg) { gx, gy ->
                val cell = m.getOrPut(cellKey(gx, gy)) { ArrayList(2) }
                if (cell.lastOrNull() != i) cell.add(i)
            }
        }
        return m.mapValues { it.value.toIntArray() }
    }

    private companion object {
        /** Most a fresh match pays for lying at the end of the track (see [bestCandidate]). */
        const val START_BIAS_M = 25.0
        /** Most that is added to a distance without an expected position: riding against the segment and [START_BIAS_M]. */
        const val MAX_EXTRA_COST_M = 60.0 + START_BIAS_M
    }
}
