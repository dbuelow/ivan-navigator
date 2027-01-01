package app.ivan.ridelog

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.core.content.FileProvider
import app.ivan.core.gpx.Track
import app.ivan.core.nav.NavState
import app.ivan.core.nav.SatelliteReport
import app.ivan.module.FrameStats
import app.ivan.module.IvanModule
import app.ivan.module.ModuleHost
import app.ivan.module.StatusChip
import app.ivan.module.ui.IvanColors
import app.ivan.module.ui.IvanIcons
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Debug module "Ride log": records what happens during a ride – GPS quality, engine data, how Ivan matched the
 * track, how smoothly the screen was drawn, battery and temperature – for analysis after a field test,
 * and replays logged rides. Switched on, it offers replay only; after "Start" under its row it logs while GPS runs (also
 * with the screen off) until "Stop"; its list page offers the logged rides to replay, share, save or delete.
 */
object RideLogModule : IvanModule() {
    override val id = "ridelog"
    override val title = "Ride log"
    override val description = "Records field tests – GPS, track matching, engine data – and replays them"
    override val icon = IvanIcons.Log
    override val debug = true

    private val chip = MutableStateFlow<StatusChip?>(null)
    // Visible while it records: it costs a little battery and storage
    override val statusChip: StateFlow<StatusChip?> = chip

    private val _recording = MutableStateFlow(false)
    /** True while rides are logged (module on and started). */
    val recording: StateFlow<Boolean> = _recording

    private val _failed = MutableStateFlow(false)
    /** Started, but the log can't be written at the moment (storage full). */
    val failed: StateFlow<Boolean> = _failed

    private var host: ModuleHost? = null
    /** A replayed ride is not a ride: nothing of it goes into the log. */
    private val replaying get() = host?.replaying?.value == true
    /** The followed track – written into the log when logging is started while one is followed. */
    @Volatile private var followed: Pair<Track?, Boolean> = null to false

    private fun setting(context: Context) = RecordSetting(context.getSharedPreferences(DemoRide.PREFS, Context.MODE_PRIVATE))

    override fun onSwitchedOn(host: ModuleHost) = setting(host.context).switchedOn()

    // The followed track comes with onTrack right after onEnable (also when switched on while riding)
    override fun onEnable(host: ModuleHost) {
        this.host = host
        RideLog.installDemo(host.context)
        if (setting(host.context).on) startRecording(host.context)
    }

    // Off means off: a replay running ends too, GPS and the track ridden before come back
    override fun onDisable() {
        if (replaying) host?.stopReplay()
        stopRecording()
    }

    /** Start/Stop under the module's row. */
    internal fun setRecording(context: Context, on: Boolean) {
        setting(context).on = on
        if (on == _recording.value) return
        if (on) {
            startRecording(context)
            // Riding already: the log starts with the track followed now
            val (t, reversed) = followed
            if (t != null && !replaying) RideLog.onTrack(t, reversed)
        } else stopRecording()
    }

    private fun startRecording(context: Context) {
        RideLog.onFailedChange = ::showState
        RideLog.start(context)
        values?.cancel()
        values = host?.let { h -> scope.launch { logValues(h) } }
        _recording.value = true
        showState()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var values: Job? = null

    /** What other modules measure (engine data): every change, and once without values when that ends. */
    internal suspend fun logValues(host: ModuleHost) {
        val running = mutableSetOf<String>()
        host.logValues.collect { (id, v) ->
            val known = if (v.isEmpty()) running.remove(id) else { running += id; true }
            if (known && !replaying) RideLog.onValues(id, v)
        }
    }

    private fun stopRecording() {
        values?.cancel(); values = null
        RideLog.stop()
        _recording.value = false
        showState()
    }

    /** Also called from the log thread. */
    @Synchronized
    private fun showState() {
        _failed.value = _recording.value && RideLog.failed
        chip.value = if (!_recording.value) null else if (_failed.value) StatusChip("NOT LOGGING", IvanColors.Warn) else StatusChip("LOG", LogColor)
    }

    /** Last fix of a replay (elapsed realtime) – drawing statistics of a period with replay frames are dropped. */
    private var replayFixAt = 0L

    override fun onNavigation(state: NavState) {
        if (replaying) replayFixAt = SystemClock.elapsedRealtime() else RideLog.onNavigation(state)
    }

    override fun onSatellites(report: SatelliteReport) {
        if (!replaying) RideLog.onSatellites(report)
    }

    override fun onTrack(track: Track?, reversed: Boolean) {
        followed = track to reversed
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
