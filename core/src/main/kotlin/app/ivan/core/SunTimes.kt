package app.ivan.core

import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

/** Sunrise/sunset in UTC epoch milliseconds; null when the sun doesn't rise/set that day (polar day/night). */
data class SunTimes(val sunriseMs: Long?, val sunsetMs: Long?, val polarDay: Boolean, val polarNight: Boolean)

/**
 * Sunrise/sunset (NOAA algorithm, accuracy ~1–2 min) for the UTC day containing [epochMs].
 * [zenithDeg] 90.833 = official sunrise (upper limb, refraction); 96 = civil twilight.
 */
fun sunTimes(lat: Double, lon: Double, epochMs: Long, zenithDeg: Double = 90.833): SunTimes {
    if (!lat.isFinite() || !lon.isFinite()) return SunTimes(null, null, polarDay = false, polarNight = false)
    val dayMs = 86_400_000L
    val julianDay = floor(epochMs / dayMs.toDouble()) + 2440587.5 // 00:00 UTC of that day
    val t = (julianDay + 0.5 - 2451545.0) / 36525.0
    val l0 = norm(280.46646 + t * (36000.76983 + t * 0.0003032))
    val m = 357.52911 + t * (35999.05029 - 0.0001537 * t)
    val e = 0.016708634 - t * (0.000042037 + 0.0000001267 * t)
    val mr = rad(m)
    val c = sin(mr) * (1.914602 - t * (0.004817 + 0.000014 * t)) + sin(2 * mr) * (0.019993 - 0.000101 * t) + sin(3 * mr) * 0.000289
    val trueLong = l0 + c
    val omega = 125.04 - 1934.136 * t
    val lambda = trueLong - 0.00569 - 0.00478 * sin(rad(omega))
    val eps0 = 23.0 + (26.0 + (21.448 - t * (46.815 + t * (0.00059 - t * 0.001813))) / 60.0) / 60.0
    val eps = eps0 + 0.00256 * cos(rad(omega))
    val decl = asin(sin(rad(eps)) * sin(rad(lambda)))
    val y = tan(rad(eps / 2)).let { it * it }
    val l0r = rad(l0)
    val eqTime = 4 * Math.toDegrees(
        y * sin(2 * l0r) - 2 * e * sin(mr) + 4 * e * y * sin(mr) * cos(2 * l0r) - 0.5 * y * y * sin(4 * l0r) - 1.25 * e * e * sin(2 * mr),
    ) // minutes
    val cosH = (cos(rad(zenithDeg)) - sin(rad(lat)) * sin(decl)) / (cos(rad(lat)) * cos(decl))
    val dayStart = (floor(epochMs / dayMs.toDouble()) * dayMs).toLong()
    if (cosH.isNaN()) return SunTimes(null, null, polarDay = false, polarNight = false)
    if (cosH < -1) return SunTimes(null, null, polarDay = true, polarNight = false)
    if (cosH > 1) return SunTimes(null, null, polarDay = false, polarNight = true)
    val ha = Math.toDegrees(acos(cosH))
    val noonMin = 720 - 4 * lon - eqTime
    val rise = dayStart + ((noonMin - 4 * ha) * 60_000).toLong()
    val set = dayStart + ((noonMin + 4 * ha) * 60_000).toLong()
    return SunTimes(rise, set, polarDay = false, polarNight = false)
}

/** True between sunset and sunrise at the position (using civil twilight would be slightly later/earlier). */
fun isNight(lat: Double, lon: Double, epochMs: Long): Boolean {
    // Sun times of the local solar day (UTC day shifted by the longitude) – correct far east/west too
    val s = sunTimes(lat, lon, epochMs + (lon * 240_000).toLong())
    if (s.polarDay) return false
    if (s.polarNight) return true
    val rise = s.sunriseMs ?: return false
    val set = s.sunsetMs ?: return false
    return epochMs < rise || epochMs > set
}

private fun rad(d: Double) = Math.toRadians(d)
private fun norm(d: Double) = ((d % 360) + 360) % 360
