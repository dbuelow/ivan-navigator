package app.ivan.core.nav

import app.ivan.core.GeoPoint
import app.ivan.core.angleDiff
import app.ivan.core.bearingDegrees
import app.ivan.core.gpx.Track
import kotlin.math.abs

enum class CurveSeverity { EASY, MEDIUM, HARD }

/**
 * A curve of the track in travel direction.
 * @param startM / [endM] distance along the track in travel direction (0 = start of travel)
 * @param angleDeg signed total heading change: negative = left, positive = right
 * @param shape heading changes per [CurveDetector.STEP_M] through the curve (for drawing the curve icon)
 */
data class Curve(val startM: Double, val endM: Double, val angleDeg: Double, val shape: List<Double>) {
    val isLeft: Boolean get() = angleDeg < 0
    val severity: CurveSeverity
        get() = when {
            abs(angleDeg) >= 110 -> CurveSeverity.HARD
            abs(angleDeg) >= 60 -> CurveSeverity.MEDIUM
            else -> CurveSeverity.EASY
        }
}

/**
 * Finds curves from the track geometry alone (no routing) – similar to DMD2's
 * "Next Curve Geometry" for off-road trails.
 *
 * The track is resampled every [STEP_M] m; the heading over [SPAN_M] m before and after each sample
 * gives the local turn rate, which filters GPX zig-zag noise. Consecutive samples turning in the same
 * direction form a curve; it ends where the track goes straight or turns back (S-bend: two curves). Curves with less than [MIN_ANGLE_DEG] total turn are ignored.
 */
class CurveDetector(track: Track, reversed: Boolean) {

    val curves: List<Curve>

    private val length = track.lengthMeters

    init {
        val samples = (0..(length / STEP_M).toInt()).map { i ->
            val d = if (reversed) length - i * STEP_M else i * STEP_M
            track.poseAt(d).let { GeoPoint(it.lat, it.lon) }
        }
        // Heading at each sample over ±SPAN_M (bearing from sample-k to sample+k)
        val k = (SPAN_M / STEP_M).toInt()
        val heading = DoubleArray(samples.size) { i ->
            val a = samples[(i - k).coerceAtLeast(0)]; val b = samples[(i + k).coerceAtMost(samples.size - 1)]
            if (a == b) Double.NaN else bearingDegrees(a, b)
        }
        // Turn per step (degrees), smoothed heading differences
        val turn = DoubleArray(samples.size) { i ->
            if (i == 0 || heading[i].isNaN() || heading[i - 1].isNaN()) 0.0 else angleDiff(heading[i - 1], heading[i])
        }

        val found = mutableListOf<Curve>()
        var i = 0
        while (i < turn.size) {
            if (abs(turn[i]) < MIN_TURN_PER_STEP) { i++; continue }
            val sign = if (turn[i] < 0) -1 else 1
            val start = i
            // Through short straight parts to the last sample that still turns this way
            var end = i + 1
            while (i < turn.size && i - end <= MAX_QUIET_STEPS) {
                if (turn[i] * sign >= MIN_TURN_PER_STEP) end = i + 1
                else if (turn[i] * sign <= -MIN_TURN_PER_STEP) break // turns back: S-bend
                i++
            }
            // The next curve can begin right behind this one (S-bend)
            i = end
            val shape = turn.slice(start until end)
            val total = shape.sum()
            if (abs(total) >= MIN_ANGLE_DEG) {
                // The turn of sample i reflects the geometry ±SPAN_M around it → shift start back
                found += Curve(
                    startM = ((start - k) * STEP_M).coerceAtLeast(0.0),
                    endM = ((end + k) * STEP_M).coerceAtMost(length),
                    angleDeg = total,
                    shape = shape,
                )
            }
        }
        curves = found
    }

    /**
     * Curve to show at [doneM] (distance along the track in travel direction): the current curve until
     * its middle is passed (long hairpins stay visible), then the next one.
     */
    fun nextCurve(doneM: Double): Curve? {
        // binary search for the first curve whose middle lies ahead
        var lo = 0; var hi = curves.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if ((curves[mid].startM + curves[mid].endM) / 2 <= doneM) lo = mid + 1 else hi = mid
        }
        return curves.getOrNull(lo)
    }

    companion object {
        const val STEP_M = 10.0
        const val SPAN_M = 20.0
        const val MIN_TURN_PER_STEP = 3.0
        const val MAX_QUIET_STEPS = 2
        const val MIN_ANGLE_DEG = 35.0
    }
}
