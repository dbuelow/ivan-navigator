package app.ivan.core

import kotlin.math.tan
import kotlin.math.ln
import kotlin.math.hypot
import kotlin.math.exp
import kotlin.math.atan
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Length of one degree of latitude – with [approxMeters] exact enough for a few kilometers. */
const val METERS_PER_DEGREE = 111_320.0

/** Fast distance for near points (flat earth around the first one): per point, segment or frame. */
fun approxMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double =
    hypot((lat2 - lat1) * METERS_PER_DEGREE, (lon2 - lon1) * METERS_PER_DEGREE * cos(Math.toRadians(lat1)))

/** Normalized Web-Mercator coordinates (0..1), as the map is drawn: x to the east, y to the south. */
object Mercator {
    /** Latitude where the square world map ends. */
    private const val MAX_LAT = 85.0511

    fun x(lon: Double): Double = (lon + 180.0) / 360.0

    fun y(lat: Double): Double {
        val r = Math.toRadians(lat.coerceIn(-MAX_LAT, MAX_LAT))
        return 0.5 - ln(tan(PI / 4 + r / 2)) / (2 * PI)
    }

    fun lon(x: Double): Double = x * 360.0 - 180.0
    fun lat(y: Double): Double = Math.toDegrees(2 * atan(exp((0.5 - y) * 2 * PI)) - PI / 2)
}

/** Initial bearing from a to b in degrees (0 = north, 90 = east), range [0, 360). */
fun bearingDegrees(a: GeoPoint, b: GeoPoint): Double {
    val la1 = Math.toRadians(a.lat); val la2 = Math.toRadians(b.lat)
    val dLon = Math.toRadians(b.lon - a.lon)
    val y = sin(dLon) * cos(la2)
    val x = cos(la1) * sin(la2) - sin(la1) * cos(la2) * cos(dLon)
    return normalizeDegrees(Math.toDegrees(atan2(y, x)))
}

/** Point [distanceMeters] away from [start] in direction [bearingDeg]. */
fun destination(start: GeoPoint, bearingDeg: Double, distanceMeters: Double): GeoPoint {
    val d = distanceMeters / EARTH_RADIUS_M
    val b = Math.toRadians(bearingDeg)
    val la1 = Math.toRadians(start.lat); val lo1 = Math.toRadians(start.lon)
    val la2 = asin(sin(la1) * cos(d) + cos(la1) * sin(d) * cos(b))
    val lo2 = lo1 + atan2(sin(b) * sin(d) * cos(la1), cos(d) - sin(la1) * sin(la2))
    return GeoPoint(Math.toDegrees(la2), normalizeLon(Math.toDegrees(lo2)))
}

fun normalizeDegrees(deg: Double): Double = ((deg % 360.0) + 360.0) % 360.0

/** Smallest angle difference from [from] to [to] in degrees, range (-180, 180]. */
fun angleDiff(from: Double, to: Double): Double {
    val d = normalizeDegrees(to - from)
    return if (d > 180.0) d - 360.0 else d
}

internal fun normalizeLon(lon: Double): Double = ((lon + 540.0) % 360.0) - 180.0
