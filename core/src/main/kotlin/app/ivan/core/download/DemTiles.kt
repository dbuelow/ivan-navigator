package app.ivan.core.download

import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

/**
 * Elevation tiles (1° × 1°, SRTM "hgt" naming like N46E013) from the open terrain tiles on AWS
 * (Mapzen "skadi" set: SRTM 1", gaps filled from other open DEMs). Gzipped, 1–15 MB per tile.
 */
object DemTiles {
    const val BASE_URL = "https://s3.amazonaws.com/elevation-tiles-prod/skadi/"

    /** Valid uncompressed sizes: 1 arc second (3601²) or 3 arc seconds (1201²), 16 bit per sample. */
    val HGT_SIZES = setOf(3601L * 3601 * 2, 1201L * 1201 * 2)

    /** Name of the tile containing the point, e.g. N46E013, S34W071. */
    fun nameFor(lat: Double, lon: Double): String {
        val la = floor(lat).toInt(); val lo = floor(lon).toInt()
        // Locale.ROOT: with e.g. Arabic as device language "%02d" would write Arabic-Indic digits
        return (if (la >= 0) "N" else "S") + "%02d".format(Locale.ROOT, abs(la)) + (if (lo >= 0) "E" else "W") + "%03d".format(Locale.ROOT, abs(lo))
    }

    /** All tiles touching the bounding box – the server has the whole world (checked 2026-12-23, 71° N and beyond as well). */
    fun tilesFor(minLat: Double, minLon: Double, maxLat: Double, maxLon: Double): List<String> {
        val out = ArrayList<String>()
        for (la in floor(minLat).toInt().coerceAtLeast(-90)..(floor(maxLat).toInt().coerceAtMost(89))) {
            for (lo in floor(minLon).toInt().coerceAtLeast(-180)..floor(maxLon).toInt().coerceAtMost(179)) {
                out += nameFor(la + 0.5, lo + 0.5)
            }
        }
        return out
    }

    /**
     * About how much a tile takes: 9 MB; from 60° N or S on, where a tile is narrower and the source coarser, 4 MB
     * (60 tiles over Scandinavia, 2026-12-23: 2.5 MB on average).
     */
    fun estimatedBytes(name: String): Long = if (name.substring(1, 3).toInt() >= 60) 4_000_000L else 9_000_000L

    fun url(name: String) = "$BASE_URL${name.substring(0, 3)}/$name.hgt.gz"
}
