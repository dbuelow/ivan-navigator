package app.ivan.core.nav

/**
 * Smooth movement of the shown position between fixes (frame times in ns, any monotonic clock).
 *
 * Every fix starts a new leg: from where the map is at the fix's arrival to the pose predicted for the next fix,
 * reached when that fix is due. Frames only read the pose – a new fix neither restarts nor cuts anything, so the
 * map moves evenly at 1 Hz, at 10 Hz and with a ride replayed at 20× (fixes faster than frames).
 */
class PoseAnimation {
    private var from: DisplayPose? = null
    private var to: DisplayPose? = null
    private var startNs = 0L
    private var durationNs = 1.0
    private var restart = false

    /** Pose shown last (null before the first fix and after [forget]). */
    var shown: DisplayPose? = null
        private set

    /**
     * A fix arrived at [arrivalNs]; the next one is due [intervalMs] later. Starts from the pose of the running leg
     * at that moment – or from [current] (the fix's own pose) for the first fix and after [forget].
     */
    fun newLeg(current: DisplayPose, predicted: DisplayPose, arrivalNs: Long, intervalMs: Long) {
        from = if (restart || to == null) current else poseAt(arrivalNs)
        restart = false
        to = predicted
        startNs = arrivalNs
        durationNs = intervalMs.coerceIn(MIN_LEG_MS, MAX_LEG_MS) * 1_000_000.0
    }

    /** Pose for the frame at [frameNs]. */
    fun at(frameNs: Long): DisplayPose = poseAt(frameNs).also { shown = it }

    /** The leg has reached the predicted pose – nothing moves until the next fix. */
    fun arrived(frameNs: Long): Boolean = frameNs - startNs >= durationNs

    /** Start again from the next fix's own pose (a replayed ride ended: its pose and heading are not the rider's). */
    fun forget() {
        shown = null
        restart = true
    }

    private fun poseAt(ns: Long): DisplayPose {
        val a = from ?: error("no leg yet")
        return interpolate(a, to!!, ((ns - startNs) / durationNs).coerceIn(0.0, 1.0))
    }

    companion object {
        /** Shortest leg: replays faster than the screen still move instead of jumping. */
        const val MIN_LEG_MS = 40L
        /** Longest leg: after a gap the map doesn't creep along for seconds. */
        const val MAX_LEG_MS = 1_000L
    }
}
