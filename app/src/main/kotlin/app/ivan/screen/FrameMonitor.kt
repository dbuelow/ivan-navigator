package app.ivan.screen

import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import app.ivan.module.FrameStats
import app.ivan.modules.Modules

/**
 * Measures how long each frame of the window takes (Android's frame metrics, on a background thread)
 * and hands a summary to the modules about once a minute. Only runs while a module asks for it
 * (e.g. the ride log) and Ivan is visible.
 */
internal class FrameMonitor(private val window: Window) {
    private var thread: HandlerThread? = null
    private val main = Handler(Looper.getMainLooper())
    private val histogram = FrameHistogram()
    private var periodStart = 0L

    private val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
        histogram.add(metrics.getMetric(FrameMetrics.TOTAL_DURATION) / 1_000_000)
        val now = SystemClock.elapsedRealtime()
        if (now - periodStart >= PERIOD_MS) {
            val stats = histogram.summary(now - periodStart)
            reset(now)
            main.post { Modules.onFrames(stats) }
        }
    }

    fun start() {
        if (thread != null) return
        val t = HandlerThread("frame-metrics").apply { start() }
        thread = t
        reset(SystemClock.elapsedRealtime())
        window.addOnFrameMetricsAvailableListener(listener, Handler(t.looper))
    }

    fun stop() {
        val t = thread ?: return
        runCatching { window.removeOnFrameMetricsAvailableListener(listener) }
        t.quitSafely()
        thread = null
    }

    private fun reset(now: Long) { histogram.clear(); periodStart = now }

    private companion object {
        const val PERIOD_MS = 60_000L
    }
}

/** Frame durations of one period in ms, 0..999 (longer ones count as 999). */
internal class FrameHistogram {
    private val counts = IntArray(1000)
    var frames = 0
        private set

    fun add(ms: Long) {
        counts[ms.coerceIn(0, 999).toInt()]++
        frames++
    }

    fun clear() { counts.fill(0); frames = 0 }

    fun summary(periodMs: Long): FrameStats {
        fun percentile(p: Double): Int {
            val target = (frames * p).toInt().coerceAtLeast(1)
            var sum = 0
            for (ms in counts.indices) { sum += counts[ms]; if (sum >= target) return ms }
            return 999
        }
        val slow = (34..999).sumOf { counts[it] }
        val frozen = (700..999).sumOf { counts[it] }
        val max = counts.indices.lastOrNull { counts[it] > 0 } ?: 0
        return FrameStats(periodMs, frames, slow, frozen, if (frames == 0) 0 else percentile(0.5), if (frames == 0) 0 else percentile(0.9), max)
    }
}
