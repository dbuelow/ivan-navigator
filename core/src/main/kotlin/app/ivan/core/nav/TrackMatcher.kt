package app.ivan.core.nav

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

    /**
     * @param headingDeg smoothed heading or null (standing/unknown)
     * @param speedMps current speed (for the expected progress), null = unknown
     * @param dtSeconds time since the previous fix
     * @param accuracyM horizontal GPS accuracy (68 %), null = unknown
     * @param decide this fix counts for the off-track state (about one per second, see [NavigationEngine])
     */
    /** How often the global search ran (tests). */
    internal var globalSearches = 0
        private set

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
            val global = bestCandidate(segmentsNear(lat, lon), frame, headingDeg, null)
                ?: bestCandidate(0 until n - 1, frame, headingDeg, null, maxDist = Double.MAX_VALUE)!!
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
    fun projectNear(lat: Double, lon: Double, maxM: Double): Pair<Double, Double>? {
        val cy = floor(lat / cellDeg).toLong(); val cx = floor(lon / cellDeg).toLong()
        val ry = (maxM / (cellDeg * M_PER_DEG)).toLong() + 1
        val rx = (maxM / (cellDeg * M_PER_DEG * cos(Math.toRadians(lat)).coerceAtLeast(0.01))).toLong() + 1
        val segs = HashSet<Int>()
        for (gx in cx - rx..cx + rx) for (gy in cy - ry..cy + ry) grid[key(gx, gy)]?.forEach { segs += it }
        val c = bestCandidate(segs, Frame(lat, lon), null, null, maxDist = maxM) ?: return null
        return c.dist to c.along
    }

    /** Local planar frame (meters) centered on the GPS position. */
    private class Frame(val lat0: Double, val lon0: Double) {
        val kx = M_PER_DEG * cos(Math.toRadians(lat0))
        fun x(lon: Double) = (lon - lon0) * kx
        fun y(lat: Double) = (lat - lat0) * M_PER_DEG
        fun lat(y: Double) = lat0 + y / M_PER_DEG
        fun lon(x: Double) = lon0 + x / kx
    }

    private data class Candidate(val seg: Int, val dist: Double, val along: Double, val x: Double, val y: Double, val cost: Double)

    private fun bestCandidate(
        segments: Iterable<Int>, f: Frame, heading: Double?, expected: Double?,
        maxDist: Double = 5_000.0,
    ): Candidate? {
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

    /** Segments nearby (own cell + neighbours, growing radius if needed). */
    private fun segmentsNear(lat: Double, lon: Double): Set<Int> {
        val cy = floor(lat / cellDeg).toLong(); val cx = floor(lon / cellDeg).toLong()
        val result = HashSet<Int>()
        var r = 1
        while (result.isEmpty() && r <= 8) {
            for (gx in cx - r..cx + r) for (gy in cy - r..cy + r) grid[key(gx, gy)]?.forEach { result += it }
            r *= 2
        }
        return result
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
                val cell = m.getOrPut(key(gx, gy)) { ArrayList(2) }
                if (cell.lastOrNull() != i) cell.add(i)
            }
        }
        return m.mapValues { it.value.toIntArray() }
    }

    private fun key(gx: Long, gy: Long) = (gx shl 32) xor (gy and 0xffffffffL)

    private companion object {
        const val M_PER_DEG = 111_320.0

        /**
         * Calls [cell] for every grid cell (unit cells, coordinates in cell units) the line from (x0, y0) to
         * (x1, y1) passes through, in order (Amanatides & Woo). Where the line passes exactly through a corner,
         * both neighbouring cells are visited, so no touched cell is skipped.
         */
        inline fun forEachCellOnLine(x0: Double, y0: Double, x1: Double, y1: Double, cell: (Long, Long) -> Unit) {
            var gx = floor(x0).toLong(); var gy = floor(y0).toLong()
            val ex = floor(x1).toLong(); val ey = floor(y1).toLong()
            val dx = x1 - x0; val dy = y1 - y0
            val sx = if (dx > 0) 1L else -1L; val sy = if (dy > 0) 1L else -1L
            val tdx = if (dx != 0.0) 1.0 / abs(dx) else Double.POSITIVE_INFINITY
            val tdy = if (dy != 0.0) 1.0 / abs(dy) else Double.POSITIVE_INFINITY
            var tx = if (dx > 0) (gx + 1 - x0) * tdx else if (dx < 0) (x0 - gx) * tdx else Double.POSITIVE_INFINITY
            var ty = if (dy > 0) (gy + 1 - y0) * tdy else if (dy < 0) (y0 - gy) * tdy else Double.POSITIVE_INFINITY
            // Bounded by the cells between start and end, whatever rounding does
            var steps = abs(ex - gx) + abs(ey - gy)
            cell(gx, gy)
            while (steps > 0 && (gx != ex || gy != ey)) {
                when {
                    tx < ty -> { gx += sx; tx += tdx }
                    ty < tx -> { gy += sy; ty += tdy }
                    else -> { cell(gx + sx, gy); gx += sx; gy += sy; tx += tdx; ty += tdy; steps-- } // corner
                }
                steps--
                cell(gx, gy)
            }
            if (gx != ex || gy != ey) cell(ex, ey)
        }
    }
}
