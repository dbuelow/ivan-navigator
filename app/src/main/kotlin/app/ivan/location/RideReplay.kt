package app.ivan.location

import android.os.SystemClock
import app.ivan.module.ReplayStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Where NavService gets positions from instead of GPS (testing). */
fun interface FixSource {
    fun start(scope: CoroutineScope, onFix: (app.ivan.core.nav.GpsFix) -> Unit, onFinished: () -> Unit): Job
}

/**
 * Plays a recorded ride (ride log): the fixes with their original time gaps divided by [speed] – long
 * pauses shortened to [MAX_WAIT_MS] – and the track changes as they happened. The gaps are kept on a clock (not
 * slept one after the other), so a busy main thread doesn't slow the replay down – a 10 Hz ride at 20× is 200
 * fixes a second ([follow] returns once Ivan
 * follows the track, or gave up). Fixes keep their original spacing in time, so the navigation sees the
 * ride as it was; they are marked simulated (not recorded, "SIM" on the speed card).
 */
class RideReplay(
    private val steps: List<ReplayStep>,
    private val speed: Double,
    private val follow: suspend (ReplayStep.Follow) -> Unit,
) : FixSource {

    override fun start(scope: CoroutineScope, onFix: (app.ivan.core.nav.GpsFix) -> Unit, onFinished: () -> Unit): Job = scope.launch {
        LocationHub.setReplayingRide(true)
        // The ride starts somewhere else – and afterwards GPS continues from here: no state carried over
        Navigation.reset()
        try {
            val first = steps.firstNotNullOfOrNull { (it as? ReplayStep.Fix)?.fix }
            val rxShift = SystemClock.elapsedRealtime() - (first?.receivedAtMs ?: 0L)
            val tShift = System.currentTimeMillis() - (first?.timeMillis ?: 0L)
            // When the next fix is due (elapsed realtime)
            var due = SystemClock.elapsedRealtime()
            for (s in steps) when (s) {
                is ReplayStep.Follow -> { follow(s); due = SystemClock.elapsedRealtime() }
                is ReplayStep.Fix -> {
                    due += (s.waitMs / speed).toLong().coerceIn(0L, MAX_WAIT_MS)
                    val now = SystemClock.elapsedRealtime()
                    if (due > now) delay(due - now)
                    else {
                        // Behind: catch up without waiting – far behind (device too slow), go on slower instead
                        coroutineContext.ensureActive()
                        if (now - due > MAX_BEHIND_MS) due = now
                    }
                    val f = s.fix
                    onFix(f.copy(timeMillis = f.timeMillis + tShift, receivedAtMs = f.receivedAtMs + rxShift, simulated = true))
                }
            }
        } finally {
            Navigation.reset()
            LocationHub.setReplayingRide(false)
        }
        onFinished()
    }

    companion object {
        const val MAX_WAIT_MS = 3_000L
        /** Further behind than this, the replay doesn't catch up (no long bursts of fixes). */
        const val MAX_BEHIND_MS = 500L
    }
}
