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
 * track, how smoothly the screen was drawn, battery and temperature – for analysis after a field test,
 * and replays logged rides. Switched on, it records while GPS runs (also with the screen off); its list page
 * offers the logged rides to replay, share, save or delete.
 */
object RideLogModule : IvanModule() {
    override val id = "ridelog"
    override val title = "Ride log"
    override val description = "Records field tests – GPS, track matching, battery – and replays them"
    override val icon = IvanIcons.Log
    override val debug = true

    private val chip = MutableStateFlow<StatusChip?>(null)
    // Visible while it records: it costs a little battery and storage
    override val statusChip: StateFlow<StatusChip?> = chip

    private val _recording = MutableStateFlow(false)
    /** True while rides are recorded (= the module is on). */
    val recording: StateFlow<Boolean> = _recording

    private var host: ModuleHost? = null
    /** A replayed ride is not a ride: nothing of it goes into the log. */
    private val replaying get() = host?.replaying?.value == true
    // The followed track comes with onTrack right after onEnable (also when switched on while riding)
    override fun onEnable(host: ModuleHost) {
        this.host = host
        RideLog.installDemo(host.context)
        RideLog.start(host.context)
        _recording.value = true
        chip.value = StatusChip("LOG", Color(0xFF9FB4BD))
    }

    override fun onDisable() {
        RideLog.stop()
        _recording.value = false
        chip.value = null
    }

    /** Last fix of a replay (elapsed realtime) – drawing statistics of a period with replay frames are dropped. */
    private var replayFixAt = 0L

    override fun onNavigation(state: NavState) {
        if (replaying) replayFixAt = SystemClock.elapsedRealtime() else RideLog.onNavigation(state)
    }

    override fun onTrack(track: Track?, reversed: Boolean) {
        if (!replaying) RideLog.onTrack(track, reversed)
    }

    /** Replay speed chosen on the list page (1×, 5×, 20×). */
    internal var replaySpeed = 1

    override val wantsFrameStats = true

    // Drawing a replay (up to 20× faster) says nothing about how smoothly a ride is drawn
    override fun onFrames(stats: FrameStats) {
        val replayInPeriod = SystemClock.elapsedRealtime() - replayFixAt <= stats.periodMs
        if (!replaying && !replayInPeriod) RideLog.onFrames(stats)
    }

    @Composable
    override fun Inline(host: ModuleHost, openDetail: () -> Unit) = RideLogInline(openDetail)

    override val detailTitle = "Logs & replay"

    @Composable
    override fun Detail(host: ModuleHost) = RideLogPage(host)
}

/** Own provider class – one FileProvider class can only be declared once in the app. */
class RideLogFileProvider : FileProvider()
