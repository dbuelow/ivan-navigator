package app.ivan.screen

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.ivan.core.nav.GpsSearch
import app.ivan.core.nav.GpsSearchView
import app.ivan.core.nav.SatelliteReport
import app.ivan.location.LocationHub
import app.ivan.location.NavService
import app.ivan.map.IvanMap
import app.ivan.modules.Modules
import app.ivan.ui.batteryState
import kotlinx.coroutines.delay

/** Without a new fix for longer than this, GPS is considered lost. */
private const val GPS_TIMEOUT_MS = 10_000L

/** Permission, location switch, GPS reception, battery and the clock – refreshed every second. */
@Stable
internal class GpsStatus(context: Context) {
    var hasPermission by mutableStateOf(locationGranted(context))
        internal set
    /** Location switched on in Android. */
    var locationOn by mutableStateOf(true)
        internal set
    /** The device has a GPS receiver. */
    var hasReceiver by mutableStateOf(true)
        internal set
    /** A fix arrived recently (taken from the hub at once, so a running GPS shows no "searching" flash). */
    var gpsOk by mutableStateOf(gpsReceiving(LocationHub.state.value != null, LocationHub.publishedAtMs, SystemClock.elapsedRealtime()))
        internal set
    /** No position, but there was one during this GPS session ("lost"); after a (re)start of GPS it is "searching". */
    var lost by mutableStateOf(false)
        internal set
    /** A position was just found after searching: the GPS card says so for a few seconds, then goes. */
    var justFound by mutableStateOf(false)
        internal set
    var nowMs by mutableLongStateOf(System.currentTimeMillis())
        internal set
    /** While there is no position: satellites found so far, signal, orbit data (calmed, see [GpsSearch]). */
    var search by mutableStateOf(GpsSearchView.SEARCHING)
        internal set
    /** Battery level (%) and charging. */
    var battery by mutableStateOf(batteryState(context))
        internal set
}

/** The latest satellite report, or none if it is older than a few seconds (receiver stopped reporting). */
internal fun satelliteReport(latest: Pair<Long, SatelliteReport>?, nowMs: Long): SatelliteReport =
    latest?.takeIf { nowMs - it.first < SATELLITES_STALE_MS }?.second ?: SatelliteReport.NONE

private const val SATELLITES_STALE_MS = 5_000L

/** Lost (not searching): the last position came during the current GPS session. */
internal fun gpsLost(hasFix: Boolean, publishedAtMs: Long, gpsStartedAtMs: Long): Boolean = hasFix && publishedAtMs >= gpsStartedAtMs

/** How long "position found" stays after a search. */
internal const val FOUND_SHOW_MS = 3_000L

/** GPS state at one moment: [ok] receiving, [lost] (not searching), [justFound] "position found" is shown. */
internal data class GpsState(val ok: Boolean, val lost: Boolean, val justFound: Boolean)

/**
 * The GPS state over time: receiving or not, lost or searching, and "position found" for [FOUND_SHOW_MS] when a
 * search ends. [initiallyOk]: GPS was already receiving when the screen was built (reopened, recreated) – then
 * nothing was found just now. [newSession] is true after an update in which GPS was (re)started.
 */
internal class GpsTracker(initiallyOk: Boolean) {
    private var ok = initiallyOk
    /** When the last search ended; null = no search ended while this screen exists. */
    private var foundAtMs: Long? = null
    private var sessionStartedAtMs: Long? = null
    var newSession = false
        private set

    fun update(hasFix: Boolean, publishedAtMs: Long, gpsStartedAtMs: Long, nowMs: Long): GpsState {
        newSession = sessionStartedAtMs != null && gpsStartedAtMs != sessionStartedAtMs
        sessionStartedAtMs = gpsStartedAtMs
        val receiving = gpsReceiving(hasFix, publishedAtMs, nowMs)
        if (receiving && !ok) foundAtMs = nowMs
        ok = receiving
        val found = foundAtMs
        return GpsState(
            ok = receiving,
            lost = !receiving && gpsLost(hasFix, publishedAtMs, gpsStartedAtMs),
            justFound = receiving && found != null && nowMs - found < FOUND_SHOW_MS,
        )
    }
}

/**
 * Keeps [gps] current from the hub: receiving / lost / "position found", and while there is no position the
 * satellite search display (once a second, [update] with `tick`). A position, or GPS started anew, starts the
 * next search from "searching …".
 */
internal class GpsRefresh(
    private val gps: GpsStatus,
    private val hasFix: () -> Boolean = { LocationHub.state.value != null },
    private val publishedAtMs: () -> Long = { LocationHub.publishedAtMs },
    private val gpsStartedAtMs: () -> Long = { LocationHub.gpsStartedAtMs },
    private val satellites: () -> Pair<Long, SatelliteReport>? = { LocationHub.satellites },
) {
    private val search = GpsSearch()
    private val tracker = GpsTracker(gps.gpsOk)

    fun update(elapsedMs: Long, tick: Boolean = false) {
        val st = tracker.update(hasFix(), publishedAtMs(), gpsStartedAtMs(), elapsedMs)
        gps.gpsOk = st.ok
        gps.lost = st.lost
        gps.justFound = st.justFound
        if (st.ok || tracker.newSession) search.reset()
        if (tick && !st.ok) gps.search = search.update(elapsedMs, satelliteReport(satellites(), elapsedMs))
    }
}

/**
 * GPS keeps running in the background for a followed or shown track (Ivan picks the shown track one rides on, also
 * with the screen off), a simulation, or a module that needs it. Otherwise it pauses (battery).
 */
internal fun keepGpsInBackground(tracksNeedGps: Boolean, simulating: Boolean, modulesNeedGps: Boolean): Boolean =
    tracksNeedGps || simulating || modulesNeedGps

/** A fix was published less than [GPS_TIMEOUT_MS] ago (elapsed realtime) – otherwise GPS counts as lost. */
internal fun gpsReceiving(hasFix: Boolean, publishedAtMs: Long, nowMs: Long): Boolean = hasFix && nowMs - publishedAtMs < GPS_TIMEOUT_MS

/** False only if the device says so: without a GPS receiver Android has no GPS provider. */
internal fun hasGps(manager: LocationManager?): Boolean = manager == null || LocationManager.GPS_PROVIDER in manager.allProviders

private fun locationGranted(c: Context) =
    ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

/**
 * Asks for the permissions, runs the GPS service while it is needed and keeps [GpsStatus] current.
 * In the background without tracks (and nothing else needing GPS) the service pauses (battery); back in front it runs
 * again. [tracksNeedGps]: a track is followed or shown (see [keepGpsInBackground]).
 */
@Composable
internal fun rememberGpsStatus(map: IvanMap, camera: MapCamera, tracksNeedGps: Boolean): GpsStatus {
    val context = LocalContext.current
    val activity = context as Activity
    val gps = remember { GpsStatus(context) }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        // The result only contains the requested permissions (e.g. only notifications) → re-check location
        gps.hasPermission = locationGranted(context)
    }
    LaunchedEffect(Unit) {
        val wanted = buildList {
            // Both together: some releases of Android 12 ignore a request for the precise location alone
            if (!gps.hasPermission) { add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION) }
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (wanted.isNotEmpty()) permissionLauncher.launch(wanted.toTypedArray())
    }
    LaunchedEffect(gps.hasPermission) { if (gps.hasPermission) NavService.start(context) }

    val simulating by LocationHub.simulating.collectAsState()
    val modulesNeedGps by Modules.keepsGpsRunning.collectAsState(false)
    val keepRunning by rememberUpdatedState(keepGpsInBackground(tracksNeedGps, simulating, modulesNeedGps))
    DisposableEffect(activity) {
        val lifecycle = (activity as ComponentActivity).lifecycle
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP ->
                    if (!keepRunning && !activity.isChangingConfigurations && !activity.isFinishing) NavService.stop(context)
                Lifecycle.Event.ON_START -> if (gps.hasPermission) NavService.start(context)
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val refresh = remember { GpsRefresh(gps) }
    // On every new position at once (no "lost" flash before the next tick)
    LaunchedEffect(Unit) { LocationHub.state.collect { refresh.update(SystemClock.elapsedRealtime()) } }

    // Once per second: clock, GPS state, auto-resume of follow mode
    LaunchedEffect(Unit) {
        var tick = 0
        val locationManager = context.getSystemService(LocationManager::class.java)
        while (true) {
            gps.nowMs = System.currentTimeMillis()
            // Location switched off in Android / permission granted later in the system settings
            gps.locationOn = locationManager?.isLocationEnabled != false
            gps.hasReceiver = hasGps(locationManager)
            if (!gps.hasPermission) gps.hasPermission = locationGranted(context)
            val elapsed = SystemClock.elapsedRealtime()
            val s = LocationHub.state.value
            // When it really arrived – a replayed fix carries the ride's time
            refresh.update(elapsed, tick = true)
            map.setGpsState(s?.fix?.accuracyM, s != null && !gps.gpsOk)
            camera.autoResume(s, gps.gpsOk, elapsed)
            if (tick++ % 60 == 0) gps.battery = batteryState(context)
            delay(1000)
        }
    }
    return gps
}
