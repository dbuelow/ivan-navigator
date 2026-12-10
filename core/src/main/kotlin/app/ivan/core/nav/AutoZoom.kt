package app.ivan.core.nav

/**
 * Zoom level by speed, with hysteresis to avoid flapping at band boundaries.
 * Off-road: rather close in, junctions must be recognizable.
 */
class AutoZoom(private val hysteresisKmh: Double = 5.0) {

    private data class Band(val maxKmh: Double, val zoom: Int)

    private val bands = listOf(
        Band(25.0, 17),
        Band(45.0, 16),
        Band(75.0, 15),
        Band(Double.MAX_VALUE, 14),
    )

    var zoom: Int = bands.first().zoom
        private set

    fun update(speedKmh: Double): Int {
        if (!speedKmh.isFinite()) return zoom // no band fits – keep the zoom (fixes are cleaned before, see GpsFix.sanitized)
        val target = bands.first { speedKmh < it.maxKmh }.zoom
        if (target == zoom) return zoom
        val idx = bands.indexOfFirst { it.zoom == zoom }
        val lower = if (idx > 0) bands[idx - 1].maxKmh else 0.0
        val upper = bands[idx].maxKmh
        // Only switch when the speed is clearly outside the current band
        if (speedKmh >= upper + hysteresisKmh || speedKmh < lower - hysteresisKmh) zoom = target
        return zoom
    }
}
