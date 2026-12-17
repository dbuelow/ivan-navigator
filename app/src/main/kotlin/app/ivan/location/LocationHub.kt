package app.ivan.location

import app.ivan.core.nav.NavState
import app.ivan.core.nav.SatelliteReport
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/** Central place where the navigation state is published (by NavService) and read (by the UI). */
object LocationHub {
    private val _state = MutableStateFlow<NavState?>(null)
    val state: StateFlow<NavState?> = _state.asStateFlow()

    /** When GPS was last started (elapsed realtime): a position from before that is not "lost", it is a new search. */
    @Volatile var gpsStartedAtMs = 0L
        private set
    internal fun gpsStarted() { gpsStartedAtMs = android.os.SystemClock.elapsedRealtime() }

    /** Latest satellite status of the receiver and when it came (elapsed realtime); null while GPS is off. */
    @Volatile var satellites: Pair<Long, SatelliteReport>? = null
        private set
    internal fun publishSatellites(report: SatelliteReport?) {
        satellites = report?.let { android.os.SystemClock.elapsedRealtime() to it }
    }

    private val _simulating = MutableStateFlow(false)
    val simulating: StateFlow<Boolean> = _simulating.asStateFlow()

    private val _replayingRide = MutableStateFlow(false)
    /** A recorded ride is being replayed (a kind of simulation). */
    val replayingRide: StateFlow<Boolean> = _replayingRide.asStateFlow()

    private val _replayControl = MutableStateFlow<ReplayControl?>(null)
    /** Controls of the ride replay that runs (slider on the map). */
    val replayControl: StateFlow<ReplayControl?> = _replayControl.asStateFlow()

    private val _quit = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** "Quit" from the notification – the activity closes itself. */
    val quit: SharedFlow<Unit> = _quit.asSharedFlow()

    /**
     * When the newest state arrived and how long after the one before (elapsed realtime, ms) – the real time,
     * also for replayed rides whose fixes carry the ride's original (shifted, compressed) time stamps.
     */
    @Volatile var publishedAtMs = 0L
        private set
    /** When the newest state arrived on the frame clock's time base ([System.nanoTime]) – start of the map's movement. */
    @Volatile var publishedAtNanos = 0L
        private set
    /**
     * Usual real time between two states (median of the last gaps): 1000 ms at 1 Hz, 100 ms at 10 Hz,
     * 50 ms for a 1 Hz ride replayed at 20× – how long the map takes to reach the next predicted pose.
     */
    val arrivalIntervalMs: Long get() = rate.intervalMs
    private val rate = ArrivalRate()

    @Synchronized
    internal fun publish(state: NavState) {
        val nanos = System.nanoTime()
        rate.arrived(nanos)
        publishedAtNanos = nanos
        publishedAtMs = android.os.SystemClock.elapsedRealtime()
        _state.value = state
    }

    /** A replay starts or ends: the rate changes at once – don't carry the old one over. */
    @Synchronized
    private fun forgetRate() = rate.reset()
    internal fun requestQuit() { _quit.tryEmit(Unit) }
    internal fun setSimulating(on: Boolean) { _simulating.value = on }
    private val replays = java.util.concurrent.atomic.AtomicInteger()
    /** Counted: a cancelled replay may finish after the next one started. */
    internal fun setReplayingRide(on: Boolean, control: ReplayControl? = null) {
        forgetRate()
        _replayingRide.value = (if (on) replays.incrementAndGet() else replays.decrementAndGet()) > 0
        if (on) _replayControl.value = control else _replayControl.compareAndSet(control, null)
    }
}

/** Usual time between arrivals: median of the last [GAPS] gaps; pauses over [MAX_GAP_MS] are no rate. Not thread-safe. */
internal class ArrivalRate {
    private val gaps = ArrayDeque<Long>()
    private var lastNanos = 0L
    @Volatile var intervalMs = DEFAULT_MS
        private set

    fun arrived(nanos: Long) {
        if (lastNanos != 0L) {
            val gap = (nanos - lastNanos) / 1_000_000L
            // Pauses (GPS lost, replay waiting) are no rate
            if (gap <= MAX_GAP_MS) {
                gaps.addLast(gap)
                while (gaps.size > GAPS) gaps.removeFirst()
                intervalMs = gaps.sorted()[gaps.size / 2]
            }
        }
        lastNanos = nanos
    }

    fun reset() {
        gaps.clear()
        lastNanos = 0L
        intervalMs = DEFAULT_MS
    }

    companion object {
        const val DEFAULT_MS = 1000L
        const val GAPS = 9
        const val MAX_GAP_MS = 2_000L
    }
}
