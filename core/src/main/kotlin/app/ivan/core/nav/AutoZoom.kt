package app.ivan.core.nav

/**
 * Zoom level by speed, with hysteresis to avoid flapping at band boundaries.
 * Off-road: rather close in, junctions must be recognizable.
 *
 * Calm on the road (ride 2026-12-18: 118 changes in 52 minutes, a quarter of them back within 20 s): zooming out
 * waits [zoomOutAfterMs] of the higher speed (a short burst does not count), zooming in waits [zoomInAfterMs] of the
 * lower one – braking for a corner or a junction keeps the overview, a slow stretch zooms in.
 */
class AutoZoom(
    private val hysteresisKmh: Double = 5.0,
    private val zoomInAfterMs: Long = 15_000,
    private val zoomOutAfterMs: Long = 2_000,
) {

    private data class Band(val maxKmh: Double, val zoom: Int)

    private val bands = listOf(
        Band(25.0, 17),
        Band(45.0, 16),
        Band(75.0, 15),
        Band(Double.MAX_VALUE, 14),
    )

    var zoom: Int = bands.first().zoom
        private set

    /** Since when the speed has asked for another zoom, and whether in (closer) or out. */
    private var pendingSince: Long? = null
    private var pendingIn = false

    /** [nowMs]: monotonic time of the fix (receive time). */
    fun update(speedKmh: Double, nowMs: Long): Int {
        if (!speedKmh.isFinite()) return zoom // no band fits – keep the zoom (fixes are cleaned before, see GpsFix.sanitized)
        val target = bands.first { speedKmh < it.maxKmh }.zoom
        val idx = bands.indexOfFirst { it.zoom == zoom }
        val lower = if (idx > 0) bands[idx - 1].maxKmh else 0.0
        val upper = bands[idx].maxKmh
        // Only when the speed is clearly outside the current band
        if (target == zoom || (speedKmh < upper + hysteresisKmh && speedKmh >= lower - hysteresisKmh)) {
            pendingSince = null
            return zoom
        }
        val zoomIn = target > zoom
        var since = pendingSince
        if (since == null || zoomIn != pendingIn || nowMs < since) { since = nowMs; pendingSince = nowMs; pendingIn = zoomIn }
        if (nowMs - since >= if (zoomIn) zoomInAfterMs else zoomOutAfterMs) {
            zoom = target
            pendingSince = null
        }
        return zoom
    }
}
