package app.ivan.core.nav

import app.ivan.core.gpx.Track
import app.ivan.core.gpx.TrackPoint
import kotlin.math.max
import kotlin.math.min

/** Remaining climb/descent ahead in travel direction. */
data class ClimbAhead(val upM: Double, val downM: Double)

/**
 * Elevation along a track (from the GPX <ele> values or from a DEM), resampled every [STEP_M] m and
 * smoothed; ascent/descent are counted with a small hysteresis so GPS/DEM noise doesn't inflate them.
 */
class ElevationProfile private constructor(val lengthM: Double, val elevations: DoubleArray) {

    /** Cumulative ascent/descent (track direction) at each sample. */
    private val upCum = DoubleArray(elevations.size)
    private val downCum = DoubleArray(elevations.size)

    val totalUpM: Double get() = upCum.last()
    val totalDownM: Double get() = downCum.last()
    val minM: Double = elevations.min()
    val maxM: Double = elevations.max()

    init {
        var ref = elevations[0]
        for (i in 1 until elevations.size) {
            upCum[i] = upCum[i - 1]; downCum[i] = downCum[i - 1]
            val e = elevations[i]
            if (e - ref >= HYSTERESIS_M) { upCum[i] += e - ref; ref = e }
            else if (ref - e >= HYSTERESIS_M) { downCum[i] += ref - e; ref = e }
        }
    }

    fun elevationAt(alongM: Double): Double {
        val f = (alongM / STEP_M).coerceIn(0.0, (elevations.size - 1).toDouble())
        val i = f.toInt().coerceAtMost(elevations.size - 2).coerceAtLeast(0)
        if (elevations.size == 1) return elevations[0]
        return elevations[i] + (elevations[i + 1] - elevations[i]) * (f - i)
    }

    /** Remaining climb/descent from [alongM] to the end in travel direction. */
    fun climbAhead(alongM: Double, reversed: Boolean): ClimbAhead {
        val i = (alongM / STEP_M).toInt().coerceIn(0, elevations.size - 1)
        return if (!reversed) ClimbAhead(upCum.last() - upCum[i], downCum.last() - downCum[i])
        else ClimbAhead(downCum[i], upCum[i]) // riding backwards: former descents are climbs
    }

    /** Samples (distance ahead in m, elevation) for the next [rangeM] m in travel direction. */
    fun ahead(alongM: Double, reversed: Boolean, rangeM: Double): List<Pair<Double, Double>> {
        val out = ArrayList<Pair<Double, Double>>()
        var d = 0.0
        while (d <= rangeM) {
            val a = if (reversed) alongM - d else alongM + d
            if (a < 0 || a > lengthM) break
            out += d to elevationAt(a)
            d += STEP_M
        }
        return out
    }

    companion object {
        const val STEP_M = 50.0
        const val HYSTERESIS_M = 4.0
        private const val SMOOTH_M = 150.0

        /**
         * Builds the profile from per-point [elevations] of [track] (NaN = unknown). Returns null if fewer
         * than 80 % of the points have an elevation.
         */
        fun of(track: Track, elevations: DoubleArray): ElevationProfile? {
            // Not finite or implausible (broken file or DEM) counts as unknown – totals must stay finite
            val pointElevations = DoubleArray(elevations.size) { TrackPoint.plausibleElevation(elevations[it]) ?: Double.NaN }
            val known = pointElevations.count { !it.isNaN() }
            if (known < 0.8 * pointElevations.size || known < 2) return null
            val cum = track.cumulativeMeters
            val n = (track.lengthMeters / STEP_M).toInt() + 1
            val raw = DoubleArray(n)
            // Index of the last known elevation up to each point, and of the first known from it on (-1: none)
            val before = IntArray(cum.size); var last = -1
            for (i in cum.indices) { if (!pointElevations[i].isNaN()) last = i; before[i] = last }
            val after = IntArray(cum.size); last = -1
            for (i in cum.indices.reversed()) { if (!pointElevations[i].isNaN()) last = i; after[i] = last }
            var k = 0
            for (s in 0 until n) {
                val d = s * STEP_M
                while (k < cum.size - 2 && cum[k + 1] < d) k++
                raw[s] = interpolateKnown(pointElevations, cum, before[k], after[k + 1], d)
            }
            // moving average over ±SMOOTH_M/2
            val w = (SMOOTH_M / STEP_M / 2).toInt()
            val smooth = DoubleArray(n) { i ->
                var sum = 0.0; var c = 0
                for (j in max(0, i - w)..min(n - 1, i + w)) { sum += raw[j]; c++ }
                sum / c
            }
            return ElevationProfile(track.lengthMeters, smooth)
        }

        fun fromGpx(track: Track): ElevationProfile? =
            of(track, DoubleArray(track.points.size) { track.points[it].ele ?: Double.NaN })

        /** Elevation at [d] between the known points [a] and [b] (-1: none on that side). */
        private fun interpolateKnown(e: DoubleArray, cum: DoubleArray, a: Int, b: Int, d: Double): Double = when {
            a < 0 -> e[b]
            b < 0 || cum[b] == cum[a] -> e[a]
            else -> e[a] + (e[b] - e[a]) * ((d - cum[a]) / (cum[b] - cum[a])).coerceIn(0.0, 1.0)
        }
    }
}
