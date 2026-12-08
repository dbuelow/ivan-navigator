package app.ivan.ridelog

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.core.content.FileProvider
import app.ivan.core.gpx.Track
import app.ivan.core.nav.NavState
import app.ivan.module.FrameStats
import app.ivan.module.IvanModule
import app.ivan.module.ModuleHost
import app.ivan.module.StatusChip
import app.ivan.ui.IvanIcons
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Debug module "Ride log": records what happens during a ride – GPS quality, how Ivan matched the
 * track, how smoothly the screen was drawn, battery and temperature – for analysis after a field test.
 * Logs while it is switched on and GPS runs (also with the screen off).
 */
object RideLogModule : IvanModule() {
    override val id = "ridelog"
    override val title = "Ride log"
    override val description = "Logs GPS, track matching, screen smoothness and battery while riding – for analysing field tests"
    override val icon = IvanIcons.Log
    override val debug = true

    private val chip = MutableStateFlow<StatusChip?>(null)
    // Visible while it logs: it costs a little battery and storage
    override val statusChip: StateFlow<StatusChip?> = chip

    private var host: ModuleHost? = null
    /** A replayed ride is not a ride: nothing of it goes into the log. */
    private val replaying get() = host?.replaying?.value == true

    override fun onEnable(host: ModuleHost) {
        this.host = host
        RideLog.start(host.context)
        chip.value = StatusChip("LOG", Color(0xFF9FB4BD))
    }

    override fun onDisable() {
        RideLog.stop()
        chip.value = null
    }

    /** Last fix of a replay (elapsed realtime) – drawing statistics of a period with replay frames are dropped. */
    private var replayFixAt = 0L

    override fun onNavigation(state: NavState) {
        if (replaying) replayFixAt = SystemClock.elapsedRealtime() else RideLog.onNavigation(state)
    }

    override fun onTrack(track: Track?, reversed: Boolean) { if (!replaying) RideLog.onTrack(track, reversed) }

    /** Replay speed chosen on the page (1×, 5×, 20×). */
    internal var replaySpeed = 1

    override val wantsFrameStats = true

    // Drawing a replay (up to 20× faster) says nothing about how smoothly a ride is drawn
    override fun onFrames(stats: FrameStats) {
        val replayInPeriod = SystemClock.elapsedRealtime() - replayFixAt <= stats.periodMs
        if (!replaying && !replayInPeriod) RideLog.onFrames(stats)
    }

    @Composable
    override fun Page(host: ModuleHost) = RideLogPage(host)
}

/** Own provider class – one FileProvider class can only be declared once in the app. */
class RideLogFileProvider : FileProvider()
