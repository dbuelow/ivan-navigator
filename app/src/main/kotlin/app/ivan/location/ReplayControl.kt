package app.ivan.location

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Controls of a running ride replay: where it is, a jump to another point of the ride, and its speed.
 * The timeline is the ride time with pauses shortened to [RideReplay.MAX_WAIT_MS] (a day's log is mostly pauses).
 * [at] is the timeline position of each fix (ms, rising), [clock] its original time (epoch ms).
 */
class ReplayControl(private val at: LongArray, private val clock: LongArray, speed: Double) {
    init { require(at.size == clock.size) }

    val durationMs: Long get() = at.lastOrNull() ?: 0L

    private val _positionMs = MutableStateFlow(0L)
    /** Timeline position of the fix played last (updated about once per second of ride time). */
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    /** Playback speed (1 = real time); read with every fix, so a change takes effect at once. */
    @Volatile var speed: Double = speed
        set(value) { require(value > 0); field = value }

    internal val seekRequest = MutableStateFlow<Long?>(null)

    /** Jump to [ms] on the timeline – forwards or backwards. */
    fun seek(ms: Long) {
        val t = ms.coerceIn(0L, durationMs)
        _positionMs.value = t // the slider stays where it was let go
        seekRequest.value = t
    }

    /** Index of the first fix at or after [ms] (the last fix for the end). */
    fun fixAt(ms: Long): Int {
        if (at.isEmpty()) return 0
        var lo = 0; var hi = at.size - 1
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (at[mid] < ms) lo = mid + 1 else hi = mid }
        return lo
    }

    /** Original time of the ride at [ms] on the timeline (epoch ms). */
    fun clockAt(ms: Long): Long = clock.getOrElse(fixAt(ms)) { 0L }

    /** The fix with this index was played. */
    internal fun played(index: Int) {
        val t = at[index]
        if (kotlin.math.abs(t - _positionMs.value) >= PUBLISH_MS || index == at.size - 1) _positionMs.value = t
    }

    private companion object {
        /** Position updates for the slider: once per second of ride time is smooth enough. */
        const val PUBLISH_MS = 1_000L
    }
}
