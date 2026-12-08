package app.ivan.location

import app.ivan.core.gpx.Track
import app.ivan.core.nav.GpsFix
import app.ivan.core.nav.poseAt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Simulated ride along a track (testing without real GPS): one fix per second,
 * speed varies slightly so auto-zoom and track-up behave realistically.
 */
class TrackReplay(private val track: Track, private val baseSpeedKmh: Double, private val startMeters: Double = 0.0) : FixSource {

    override fun start(scope: CoroutineScope, onFix: (GpsFix) -> Unit, onFinished: () -> Unit): Job = scope.launch {
        var dist = startMeters
        var t = 0
        while (isActive && dist <= track.lengthMeters) {
            val speedKmh = baseSpeedKmh * (1.0 + 0.4 * kotlin.math.sin(t / 20.0))
            val pose = track.poseAt(dist)
            onFix(
                GpsFix(
                    lat = pose.lat, lon = pose.lon,
                    speedMps = speedKmh / 3.6, bearingDeg = pose.bearingDeg,
                    accuracyM = 5.0, timeMillis = System.currentTimeMillis(), simulated = true,
                    receivedAtMs = android.os.SystemClock.elapsedRealtime(),
                ),
            )
            delay(1000)
            dist += speedKmh / 3.6
            t++
        }
        onFinished()
    }
}
