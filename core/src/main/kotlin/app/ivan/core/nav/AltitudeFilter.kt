package app.ivan.core.nav

import app.ivan.core.GeoPoint
import app.ivan.core.distanceMeters
import kotlin.math.abs

/**
 * Keeps implausible GPS altitudes from the rider (status line) and from recordings. Device independent, it only
 * looks at the fixes:
 * - right after the GPS (re)starts the receiver's altitude is often far off (X72, 2026-12-18: 4040 m for 17 s at sea
 *   level, while the position was good) – none is given for the first [SETTLE_MS];
 * - a reported vertical accuracy worse than [MAX_VACC_M] (where the device reports one) gives none;
 * - an altitude that differs from the last good one more than the road allows ([JUMP_M] plus [SLOPE] of the distance
 *   ridden since) is not taken – after a pause at the same place it must still be the same height;
 * - unless it stays steady (within [STEADY_M]) for [REANCHOR_MS]: then the earlier height was the wrong one.
 *
 * Time is the receive time ([GpsFix.receivedAtMs]); a gap of [START_GAP_MS] counts as a new GPS start.
 */
class AltitudeFilter {
    private class Good(val altM: Double, val at: GeoPoint)

    private var lastFixAt: Long? = null
    private var startedAt = 0L
    private var good: Good? = null
    /** Altitudes not taken since this time, within [rejMin]..[rejMax]. */
    private var rejectedSince: Long? = null
    private var rejMin = 0.0
    private var rejMax = 0.0

    /** The fix's altitude if plausible, else null. Call for every fix in order. */
    fun update(fix: GpsFix): Double? {
        val now = fix.receivedAtMs
        val last = lastFixAt
        lastFixAt = now
        if (last == null || now - last >= START_GAP_MS || now < last) { startedAt = now; rejectedSince = null }
        val alt = fix.altitudeM ?: return null
        if ((fix.verticalAccuracyM ?: 0.0) > MAX_VACC_M || now - startedAt < SETTLE_MS) return null
        val g = good
        if (g == null || abs(alt - g.altM) <= JUMP_M + SLOPE * distanceMeters(g.at, GeoPoint(fix.lat, fix.lon))) return take(alt, fix)
        val since = rejectedSince
        if (since == null || maxOf(rejMax, alt) - minOf(rejMin, alt) > STEADY_M) {
            rejectedSince = now; rejMin = alt; rejMax = alt
            return null
        }
        rejMin = minOf(rejMin, alt); rejMax = maxOf(rejMax, alt)
        return if (now - since >= REANCHOR_MS) take(alt, fix) else null
    }

    private fun take(alt: Double, fix: GpsFix): Double {
        good = Good(alt, GeoPoint(fix.lat, fix.lon))
        rejectedSince = null
        return alt
    }

    companion object {
        const val START_GAP_MS = 10_000L
        const val SETTLE_MS = 20_000L
        const val MAX_VACC_M = 50.0
        const val JUMP_M = 50.0
        const val SLOPE = 0.5
        const val STEADY_M = 30.0
        const val REANCHOR_MS = 60_000L
    }
}
