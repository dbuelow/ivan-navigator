package app.ivan.core.nav

import app.ivan.core.angleDiff
import app.ivan.core.gpx.Track
import kotlin.math.abs

/** A shown track Ivan may pick, with its index for quick look-ups (built in the background: big tracks take a moment). */
class TrackCandidate(val key: String, val track: Track) {
    internal val index = TrackMatcher(track)
}

/**
 * Picks the shown track one rides on – there is no "Follow": showing a track is enough (the way DMD2 does it).
 * Every GPX file is treated the same, whether its tracks form a chain (ACT days), a network (TET) or are a single track.
 *
 * - **Pick up:** with no current track, a shown track becomes current after [pickFixes] fixes in a row within [nearM]
 *   whose heading runs along it – the heading also sets the direction.
 * - **Sticky:** the current track stays while one rides on it, also where another shown track runs alongside. Leaving it
 *   is the usual off-track case (warning and the line back). Another shown track takes over only after [switchFixes]
 *   fixes or [switchM] ridden on it – a wrong turn is warned about first, not swallowed. At the end of the current track
 *   ([endM] left when last on it) the pick-up rule applies: the next track takes over as fast as at the start.
 * - **Let go:** farther than [releaseM] from the current track, or when it is no longer shown, there is no current track.
 *
 * Decides about once per second ([spacingMs]) and only on fixes whose position is good enough ([maxAccuracyM]).
 */
class TrackSelector(
    private val nearM: Double = 30.0,
    private val pickFixes: Int = 5,
    private val switchFixes: Int = 20,
    private val switchM: Double = 300.0,
    private val endM: Double = 300.0,
    private val releaseM: Double = 1_000.0,
    private val maxAccuracyM: Double = 30.0,
    private val spacingMs: Long = 900,
    /** Most a heading may differ from the track's bearing (either way) to count as riding along it. */
    private val alongDeg: Double = 45.0,
) {
    /** What changed after a fix. */
    sealed interface Decision {
        /** Ride on [key] now, in [reversed] direction. */
        data class Pick(val key: String, val reversed: Boolean) : Decision
        /** No current track any more. */
        data object Release : Decision
    }

    @Volatile private var candidates: List<TrackCandidate> = emptyList()

    var currentKey: String? = null
        private set
    var currentReversed = false
        private set

    private var lastDecisionMs: Long? = null
    private var atEnd = false

    // The track that may take over: the same one (and direction) fix after fix
    private var challenger: String? = null
    private var challengerReversed = false
    private var challengerFixes = 0
    private var challengerAlong = 0.0
    private var challengerMeters = 0.0

    fun setCandidates(list: List<TrackCandidate>) { candidates = list }

    /** The current track set from outside (Reverse, a replay, the track of the last session). */
    fun setCurrent(key: String?, reversed: Boolean) {
        if (key != currentKey) atEnd = false
        currentKey = key; currentReversed = reversed
        resetChallenger()
    }

    /**
     * One fix. [match]: the navigation's match on the current track (null while it doesn't follow it yet).
     * Returns what changed, or null.
     */
    fun update(lat: Double, lon: Double, headingDeg: Double?, accuracyM: Double?, timeMs: Long, match: TrackMatch?): Decision? {
        lastDecisionMs?.let { if (timeMs - it in 0 until spacingMs) return null }
        lastDecisionMs = timeMs
        val list = candidates
        val current = currentKey
        if (current != null) {
            if (list.none { it.key == current }) return release()
            if (match == null) return null // the navigation switches over – wait for it
            if (!match.offTrack) {
                atEnd = match.remainingM < endM
                resetChallenger()
                return null
            }
            if (match.distanceToTrackM > releaseM) return release()
        }
        if (headingDeg == null || (accuracyM ?: 0.0) > maxAccuracyM) return null

        // The nearest other shown track one rides along
        var best: TrackCandidate? = null; var bestNear: TrackNear? = null; var bestReversed = false
        for (c in list) {
            if (c.key == current) continue
            val near = c.index.nearest(lat, lon, nearM) ?: continue
            val diff = abs(angleDiff(headingDeg, near.bearingDeg))
            val reversed = when {
                diff <= alongDeg -> false
                diff >= 180.0 - alongDeg -> true
                else -> continue
            }
            if (bestNear == null || near.distM < bestNear.distM) { best = c; bestNear = near; bestReversed = reversed }
        }
        if (best == null || bestNear == null) { resetChallenger(); return null }

        if (best.key == challenger && bestReversed == challengerReversed) {
            challengerFixes++
            challengerMeters += abs(bestNear.alongM - challengerAlong)
        } else {
            challenger = best.key; challengerReversed = bestReversed
            challengerFixes = 1; challengerMeters = 0.0
        }
        challengerAlong = bestNear.alongM

        val quick = current == null || atEnd
        val enough = challengerFixes >= pickFixes && (quick || challengerFixes >= switchFixes || challengerMeters >= switchM)
        if (!enough) return null
        setCurrent(best.key, bestReversed)
        return Decision.Pick(best.key, bestReversed)
    }

    /**
     * The shown tracks that pass within [radiusM] of the end of [key] in [reversed] direction ("continues on …") –
     * at a junction of a network, the next day of an ACT, or nothing at the very end.
     */
    fun continuing(key: String, reversed: Boolean, radiusM: Double = 300.0): List<String> {
        val list = candidates
        val track = list.firstOrNull { it.key == key }?.track ?: return emptyList()
        val end = if (reversed) track.points.first() else track.points.last()
        return list.filter { it.key != key && it.index.nearest(end.lat, end.lon, radiusM) != null }.map { it.key }
    }

    private fun release(): Decision {
        setCurrent(null, false)
        return Decision.Release
    }

    private fun resetChallenger() {
        challenger = null; challengerFixes = 0; challengerMeters = 0.0
    }
}
