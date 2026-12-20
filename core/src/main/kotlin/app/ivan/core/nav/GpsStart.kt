package app.ivan.core.nav

/**
 * When the GPS (re)started, from the receive times of its fixes ([GpsFix.receivedAtMs]) – device independent: the
 * first fix, a gap of [START_GAP_MS] or a clock going back is a new start. Right after a start the receiver can be far
 * off (X72, 2026-12-18: 4040 m altitude and a position 2 km away for 16 s, with a claimed accuracy of 2–4 m), so for
 * [SETTLE_MS] its fixes are [settling].
 */
class GpsStart {
    private var lastFixAt: Long? = null
    private var startedAt = 0L

    /** Time since the start, as of the last fix. */
    var sinceStartMs = 0L
        private set

    /** The last fix came within [SETTLE_MS] of a start. */
    val settling: Boolean get() = sinceStartMs < SETTLE_MS

    /** Call for every fix in order; true if it starts the GPS anew. */
    fun update(receivedAtMs: Long): Boolean {
        val last = lastFixAt
        lastFixAt = receivedAtMs
        val start = last == null || receivedAtMs - last >= START_GAP_MS || receivedAtMs < last
        if (start) startedAt = receivedAtMs
        sinceStartMs = receivedAtMs - startedAt
        return start
    }

    companion object {
        const val START_GAP_MS = 10_000L
        const val SETTLE_MS = 20_000L
    }
}
