package app.ivan.core.nav

import app.ivan.core.METERS_PER_DEGREE
import app.ivan.core.gpx.TrackPoint
import kotlin.math.cos
import kotlin.math.hypot

/**
 * Douglas-Peucker simplification: returns the indices of the points to keep so that no removed
 * point is farther than [toleranceM] from the simplified line. First and last point are always kept.
 * Used to draw long tracks fast at low zoom levels.
 */
fun simplifyIndices(points: List<TrackPoint>, toleranceM: Double): IntArray {
    val n = points.size
    if (n <= 2 || toleranceM <= 0.0) return IntArray(n) { it }
    val lat0 = points[n / 2].lat
    val kx = METERS_PER_DEGREE * cos(Math.toRadians(lat0))
    val xs = DoubleArray(n) { points[it].lon * kx }
    val ys = DoubleArray(n) { points[it].lat * METERS_PER_DEGREE }
    val keep = BooleanArray(n)
    keep[0] = true; keep[n - 1] = true
    val stack = ArrayDeque<IntArray>()
    stack.addLast(intArrayOf(0, n - 1))
    while (stack.isNotEmpty()) {
        val (a, b) = stack.removeLast().let { it[0] to it[1] }
        var maxD = -1.0; var idx = -1
        val dx = xs[b] - xs[a]; val dy = ys[b] - ys[a]
        val len2 = dx * dx + dy * dy
        for (i in a + 1 until b) {
            val t = if (len2 == 0.0) 0.0 else (((xs[i] - xs[a]) * dx + (ys[i] - ys[a]) * dy) / len2).coerceIn(0.0, 1.0)
            val d = hypot(xs[i] - (xs[a] + t * dx), ys[i] - (ys[a] + t * dy))
            if (d > maxD) { maxD = d; idx = i }
        }
        if (idx >= 0 && maxD > toleranceM) {
            keep[idx] = true
            stack.addLast(intArrayOf(a, idx)); stack.addLast(intArrayOf(idx, b))
        }
    }
    return (0 until n).filter { keep[it] }.toIntArray()
}
