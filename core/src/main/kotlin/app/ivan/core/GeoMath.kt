package app.ivan.core

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

private const val R = 6_371_008.8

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
    val d = distanceMeters / R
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
