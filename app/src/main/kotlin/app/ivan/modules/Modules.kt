package app.ivan.modules

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import app.ivan.BuildConfig
import app.ivan.core.gpx.Track
import app.ivan.core.nav.GpsFix
import app.ivan.core.nav.NavState
import app.ivan.core.nav.SatelliteReport
import app.ivan.core.ridelog.RideLogFormat
import app.ivan.gpx.GpxRepository
import app.ivan.location.LocationHub
import app.ivan.location.NavService
import app.ivan.location.Navigation
import app.ivan.location.RideReplay
import app.ivan.module.FrameStats
import app.ivan.module.IvanModule
import app.ivan.module.ModuleHost
import app.ivan.module.ReplayStep
import app.ivan.module.StatusChip
import app.ivan.autostart.AutostartModule
import app.ivan.engine.EngineModule
import app.ivan.recording.RecordingModule
import app.ivan.ridelog.RideLogModule
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import androidx.core.content.edit

/**
 * The feature modules built into Ivan and which of them are switched on (Menu → Modules, all off by
 * default). The core only talks to modules through here: GPS fixes, map overlays, status markers,
 * notification text, background GPS. A failing module is logged – it never stops navigation.
 */
object Modules : ModuleRegistry(listOf(RecordingModule, EngineModule, AutostartModule, RideLogModule)) {
    lateinit var host: AppHost
        private set

    /** At app start: switch on what was on. */
    fun init(app: Application) {
        host = AppHost(app)
        start(app.getSharedPreferences("modules", Context.MODE_PRIVATE), host)
    }
}

/** Which of [all] are switched on (stored in [prefs]) and the calls to them – [Modules] in the app, own instances in tests. */
@OptIn(ExperimentalCoroutinesApi::class)
open class ModuleRegistry(
    /** All modules, in the order of the module list. */
    val all: List<IvanModule>,
) {
    private lateinit var prefs: SharedPreferences
    private lateinit var moduleHost: ModuleHost

    private val _enabled = MutableStateFlow<List<IvanModule>>(emptyList())
    /** Switched-on modules (in [all] order). */
    val enabled: StateFlow<List<IvanModule>> = _enabled.asStateFlow()

    /** Switch on what was on. */
    fun start(prefs: SharedPreferences, host: ModuleHost) {
        this.prefs = prefs
        moduleHost = host
        _enabled.value = all.filter { prefs.getBoolean(it.id, false) }
        for (m in _enabled.value) guarded(m, "enable") { m.onEnable(host) }
    }

    fun setEnabled(module: IvanModule, on: Boolean) {
        if (on == (module in _enabled.value)) return
        prefs.edit { putBoolean(module.id, on) }
        if (on) {
            synchronized(this) {
                _enabled.value = all.filter { it === module || it in _enabled.value }
                guarded(module, "switchedOn") { module.onSwitchedOn(moduleHost) }
                guarded(module, "enable") { module.onEnable(moduleHost) }
                guarded(module, "onVisible") { module.onVisible(visible) }
                val (track, reversed) = followed
                guarded(module, "onTrack") { module.onTrack(track, reversed) }
            }
        } else {
            guarded(module, "disable") { module.onDisable() }
            _enabled.value = _enabled.value - module
        }
        moduleHost.redrawMap()
    }

    fun byId(id: String?): IvanModule? = all.firstOrNull { it.id == id }

    /** Ivan is on the screen – remembered for modules switched on later. */
    private var visible = false

    fun onVisible(visible: Boolean) {
        this.visible = visible
        for (m in _enabled.value) guarded(m, "onVisible") { m.onVisible(visible) }
    }

    fun onFix(fix: GpsFix) {
        for (m in _enabled.value) guarded(m, "onFix") { m.onFix(fix) }
    }

    fun onNavigation(state: NavState) {
        for (m in _enabled.value) guarded(m, "onNavigation") { m.onNavigation(state) }
    }

    fun onSatellites(report: SatelliteReport) {
        for (m in _enabled.value) guarded(m, "onSatellites") { m.onSatellites(report) }
    }

    /** Track the navigation follows – remembered for modules switched on later. */
    private var followed: Pair<Track?, Boolean> = null to false

    /** Called by the navigation inside its lock, so it is in order with the fixes. */
    @Synchronized
    fun onTrack(track: Track?, reversed: Boolean) {
        followed = track to reversed
        for (m in _enabled.value) guarded(m, "onTrack") { m.onTrack(track, reversed) }
    }

    fun onFrames(stats: FrameStats) {
        for (m in _enabled.value) if (m.wantsFrameStats) guarded(m, "onFrames") { m.onFrames(stats) }
    }

    /** True while a switched-on module wants drawing statistics. */
    val wantFrameStats: Flow<Boolean> = _enabled.map { list -> list.any { it.wantsFrameStats } }

    /** Status line markers of the switched-on modules. */
    val statusChips: Flow<List<StatusChip>> = _enabled.flatMapLatest { list ->
        if (list.isEmpty()) flowOf(emptyList()) else combine(list.map { it.statusChip }) { it.filterNotNull() }
    }

    /** Values of the switched-on modules in the panel. */
    val mapLine: Flow<List<StatusChip>> = _enabled.flatMapLatest { list ->
        if (list.isEmpty()) flowOf(emptyList()) else combine(list.map { it.mapLine }) { it.asList().flatten() }
    }

    /** What the switched-on modules measure, for the ride log; no values from those switched off, so a log sees that they ended. */
    val logValues: Flow<Pair<String, Map<String, Double>>> = _enabled.flatMapLatest { list ->
        merge(*all.mapNotNull { m -> m.logValues?.let { v -> if (m in list) v.map { m.id to it } else flowOf(m.id to emptyMap()) } }.toTypedArray())
    }

    /** Notification text: the first module that has one (null = default text). */
    val notificationText: Flow<String?> = _enabled.flatMapLatest { list ->
        if (list.isEmpty()) flowOf(null) else combine(list.map { it.notificationText }) { t -> t.firstOrNull { it != null } }
    }

    /** True while a module needs GPS with Ivan in the background. */
    val keepsGpsRunning: Flow<Boolean> = _enabled.flatMapLatest { list ->
        if (list.isEmpty()) flowOf(false) else combine(list.map { it.keepsGpsRunning }) { b -> b.any { it } }
    }

    private inline fun guarded(m: IvanModule, what: String, block: () -> Unit) {
        try { block() } catch (e: Exception) { Log.e(TAG, "module ${m.id}: $what failed", e) }
    }

    private companion object {
        const val TAG = "Modules"
    }
}

/** What Ivan offers the modules. */
class AppHost(private val app: Application) : ModuleHost {
    override val context: Context get() = app
    override val debugBuild = BuildConfig.DEBUG

    /** Set by the screen while the map exists. */
    @Volatile var mapRedraw: (() -> Unit)? = null

    private val _tracksChanged = MutableStateFlow(0)
    /** Counts tracks added by modules – the screen reloads its track list. */
    val tracksChanged: StateFlow<Int> = _tracksChanged.asStateFlow()

    override fun startGps() {
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            NavService.start(app)
        }
    }

    override fun redrawMap() { mapRedraw?.invoke() }

    override fun addTrack(file: File): String {
        val entry = GpxRepository(app).importFile(file)
        _tracksChanged.update { it + 1 }
        return entry.title
    }

    /** A replayed ride wants this track followed – the screen does it (it owns the track list). */
    class FollowRequest(val step: ReplayStep.Follow) {
        /** Set by the screen: the track is neither in the list nor in the log – the replay goes on without it. */
        @Volatile var missing = false
    }

    private val _followRequest = MutableStateFlow<FollowRequest?>(null)
    val followRequest: StateFlow<FollowRequest?> = _followRequest.asStateFlow()

    override val replaying: StateFlow<Boolean> get() = LocationHub.replayingRide

    override val logValues: Flow<Pair<String, Map<String, Double>>> get() = Modules.logValues

    override fun replay(steps: List<ReplayStep>, speed: Double) {
        NavService.replay(app, RideReplay(steps, speed) { step -> follow(step) })
    }

    override fun stopReplay() = NavService.stopSimulation(app)

    /** Asks the screen to follow the track and waits until the navigation follows it (max. 10 s). */
    internal suspend fun follow(step: ReplayStep.Follow) {
        fun done(): Boolean {
            val (track, reversed) = Navigation.followed
            return if (step.fingerprint == null) track == null
            else track != null && reversed == step.reversed && RideLogFormat.fingerprint(track) == step.fingerprint
        }
        if (done()) return
        val request = FollowRequest(step)
        _followRequest.value = request
        withTimeoutOrNull(10_000) { while (!done() && !request.missing) delay(100) }
            ?: Log.w("Modules", "replay: track ${step.fingerprint} not followed – is Ivan in the background?")
    }

    /** Called by the screen when a replay has ended. */
    fun replayEnded() { _followRequest.value = null }
}
