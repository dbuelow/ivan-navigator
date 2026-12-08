package app.ivan.core

import java.io.DataInputStream
import kotlin.math.floor

/**
 * Geoid height (sea level above the WGS84 ellipsoid) from a 1° world grid, bilinear – accurate to
 * about a metre. GPS receivers report heights above the ellipsoid; sea-level height = GPS height − [heightM].
 *
 * The grid (181 × 361 values in decimetres, north to south, west to east) was sampled from Android's
 * own altitude model (`AltitudeConverter`, based on EGM2008). Used where Android doesn't convert itself
 * (before Android 14).
 */
object Geoid {
    private const val ROWS = 181
    private const val COLS = 361

    /** Absolute: the release build renames and moves this class, a relative path would not be found. */
    const val RESOURCE = "/app/ivan/core/geoid-1deg.bin"

    private val grid: ShortArray? by lazy {
        runCatching {
            val input = Geoid::class.java.getResourceAsStream(RESOURCE) ?: error("geoid grid missing")
            DataInputStream(input.buffered()).use { d -> ShortArray(ROWS * COLS) { d.readShort() } }
        }.getOrNull()
    }

    /** False if the grid could not be loaded – then [heightM] is 0 (heights stay ellipsoidal, nothing breaks). */
    val available: Boolean get() = grid != null

    fun heightM(lat: Double, lon: Double): Double {
        val grid = grid ?: return 0.0
        val y = (90.0 - lat.coerceIn(-90.0, 90.0))          // 0 = north pole row
        val x = (normalizeLon(lon) + 180.0).coerceIn(0.0, 360.0)
        val r0 = floor(y).toInt().coerceAtMost(ROWS - 2); val c0 = floor(x).toInt().coerceAtMost(COLS - 2)
        val fy = y - r0; val fx = x - c0
        fun g(r: Int, c: Int) = grid[r * COLS + c] / 10.0
        val top = g(r0, c0) * (1 - fx) + g(r0, c0 + 1) * fx
        val bottom = g(r0 + 1, c0) * (1 - fx) + g(r0 + 1, c0 + 1) * fx
        return top * (1 - fy) + bottom * fy
    }
}
