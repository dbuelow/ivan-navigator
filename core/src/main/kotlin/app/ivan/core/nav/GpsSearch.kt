package app.ivan.core.nav

/**
 * One satellite status report of the receiver (Android's GnssStatus), reduced to what the search display needs.
 * [found]: satellites with a signal. [ready]: of those, the ones whose orbit data (ephemeris) the device says it
 * has – 0 on devices that don't report it. [bestCn0]: mean signal of the (up to) 4 strongest, dB-Hz.
 * For the ride log: [used] of them in the position, [usedCn0] their mean signal.
 */
data class SatelliteReport(val found: Int, val ready: Int, val bestCn0: Double, val used: Int = 0, val usedCn0: Double = 0.0) {
    companion object {
        val NONE = SatelliteReport(0, 0, 0.0)

        /** Builds a report from per-satellite signal strengths, orbit-data and used-in-the-position flags (same order). */
        fun of(cn0DbHz: List<Double>, hasOrbitData: List<Boolean>, usedInFix: List<Boolean> = emptyList()): SatelliteReport {
            val heard = cn0DbHz.indices.filter { cn0DbHz[it] > 0.0 }
            val top = heard.map { cn0DbHz[it] }.sortedDescending().take(TOP)
            val used = heard.filter { usedInFix.getOrElse(it) { false } }.map { cn0DbHz[it] }
            return SatelliteReport(
                found = heard.size,
                ready = heard.count { hasOrbitData.getOrElse(it) { false } },
                bestCn0 = if (top.isEmpty()) 0.0 else top.average(),
                used = used.size,
                usedCn0 = if (used.isEmpty()) 0.0 else used.average(),
            )
        }

        private const val TOP = 4
    }
}

/**
 * What the GPS card shows while there is no position. [found] 0 = only "searching …". [ready] null: the device does
 * not report orbit data – show [found] and the signal [bars] (1–4) instead. [weak]: hint "clear view of the sky?".
 */
data class GpsSearchView(val found: Int, val ready: Int?, val bars: Int, val weak: Boolean) {
    companion object {
        val SEARCHING = GpsSearchView(0, null, 0, false)
    }
}

/**
 * Turns the receiver's satellite reports (about one a second) into a calm display while searching:
 * - counts and signal are taken over the last [windowMs] (highest count, mean signal), so ±1 satellites don't jump;
 * - signal bars and the weak hint have a margin around each threshold, the hint stays at least [weakHoldMs];
 * - "x of 4 ready" only grows during one search; it is used once a device's orbit-data flags have told satellites
 *   apart (some found, not all) in [TRUST_REPORTS] reports – a driver that marks every satellite as ready says
 *   nothing, then count and signal; one odd report does not switch the display;
 * - the display changes at most every [minChangeMs]; it falls back to plain "searching …" only after [emptyMs]
 *   without any satellite.
 * Everything comes from what the device reports at runtime – nothing is specific to one device.
 * Call [reset] when a position arrives, so the next search starts fresh.
 */
class GpsSearch(
    private val windowMs: Long = 5_000,
    private val minChangeMs: Long = 2_500,
    private val emptyMs: Long = 10_000,
    private val weakHoldMs: Long = 10_000,
) {
    private val samples = ArrayDeque<Pair<Long, SatelliteReport>>()
    /** Reports in which the device's orbit-data flags told satellites apart (kept across searches). */
    private var distinguishing = 0
    private val reportsOrbitData get() = distinguishing >= TRUST_REPORTS
    private var readyMax = 0
    private var bars = 0
    private var weak = false
    private var weakSinceMs = 0L
    private var lastFoundMs: Long? = null
    private var shown: GpsSearchView = GpsSearchView.SEARCHING
    private var shownAtMs: Long? = null

    fun update(nowMs: Long, report: SatelliteReport): GpsSearchView {
        samples.addLast(nowMs to report)
        while (samples.isNotEmpty() && nowMs - samples.first().first > windowMs) samples.removeFirst()
        val withSignal = samples.map { it.second }.filter { it.found > 0 }
        if (report.found > 0) lastFoundMs = nowMs
        // Trusted only once it tells satellites apart: some drivers mark every satellite as ready without knowing
        if (report.ready in 1 until report.found && !reportsOrbitData) distinguishing++
        // Counted only from reports whose flags are trusted (not from before, when they meant nothing)
        if (reportsOrbitData) readyMax = maxOf(readyMax, report.ready)

        val candidate = if (withSignal.isEmpty()) {
            // Briefly nothing heard (antenna shadow): keep what is shown, fall back to "searching …" only later
            val last = lastFoundMs
            if (last == null || nowMs - last > emptyMs) { bars = 0; weak = false; GpsSearchView.SEARCHING } else shown
        } else {
            val found = withSignal.maxOf { it.found }
            val cn0 = withSignal.map { it.bestCn0 }.average()
            bars = nextBars(bars, cn0)
            weak = nextWeak(weak, cn0, nowMs)
            GpsSearchView(found, if (reportsOrbitData) minOf(readyMax, NEEDED) else null, bars, weak)
        }
        val since = shownAtMs
        if (candidate != shown && (since == null || nowMs - since >= minChangeMs)) {
            shown = candidate
            shownAtMs = nowMs
        }
        return shown
    }

    /** A position arrived: the next search starts from "searching …" (the orbit-data capability is kept). */
    fun reset() {
        samples.clear()
        readyMax = 0
        bars = 0
        weak = false
        lastFoundMs = null
        shown = GpsSearchView.SEARCHING
        shownAtMs = null
    }

    private fun nextBars(current: Int, cn0: Double): Int {
        val target = barsFor(cn0)
        return when {
            current == 0 -> target
            // Up or down only with a margin beyond the threshold
            target > current -> maxOf(current, barsFor(cn0 - MARGIN_DB))
            target < current -> minOf(current, barsFor(cn0 + MARGIN_DB))
            else -> current
        }
    }

    private fun nextWeak(current: Boolean, cn0: Double, nowMs: Long): Boolean = when {
        !current && cn0 < WEAK_ON_DB -> { weakSinceMs = nowMs; true }
        current && cn0 > WEAK_OFF_DB && nowMs - weakSinceMs >= weakHoldMs -> false
        else -> current
    }

    companion object {
        /** Satellites a position needs at least (3 for the place, 1 for the clock). */
        const val NEEDED = 4
        /** Reports with some satellites ready, not all, before the orbit-data flags are believed. */
        const val TRUST_REPORTS = 3
        private const val MARGIN_DB = 1.0
        private const val WEAK_ON_DB = 28.0
        private const val WEAK_OFF_DB = 32.0

        /** Signal bars for a mean signal of the strongest satellites: general GNSS levels, the same on every device. */
        fun barsFor(cn0: Double): Int = when {
            cn0 >= 40.0 -> 4
            cn0 >= 35.0 -> 3
            cn0 >= 30.0 -> 2
            else -> 1
        }
    }
}
