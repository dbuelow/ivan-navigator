package app.ivan.screen

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import app.ivan.core.angleDiff
import app.ivan.core.nav.DisplayPose
import app.ivan.core.nav.NavState
import app.ivan.core.nav.PoseAnimation
import app.ivan.core.nav.differs
import app.ivan.location.CompassHeading
import app.ivan.location.LocationHub
import app.ivan.map.IvanMap
import app.ivan.settings.Settings
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot

/** Follow mode and auto-zoom resume this long after the last touch/manual zoom (like DMD2). */
private const val RESUME_AFTER_MS = 10_000L
/** Below this speed the GPS course is unusable – track-up uses the compass instead (if enabled). */
private const val STANDING_MPS = 2.0
/** The map is redrawn at most this often while moving (~30 fps is enough). */
private const val FRAME_NS = 30_000_000L

/** Hardware zoom keys (volume up/down): +1 / -1. Filled by the activity. */
internal val zoomKeys = MutableSharedFlow<Int>(extraBufferCapacity = 8)

/**
 * How the map follows the rider: follow mode, track-up/north-up, auto-zoom pause, current rotation.
 * Panning pauses follow mode; it resumes by itself while riding.
 */
@Stable
internal class MapCamera(context: Context, private val map: IvanMap) {
    var follow by mutableStateOf(true)
    var trackUp by mutableStateOf(true)
    /** Last touch on the map (elapsed realtime). */
    var lastTouch = 0L
    /** Auto-zoom is paused until then after a manual zoom (0 = not paused). */
    var zoomPausedUntil = 0L
    /** Counts manual zooms – wakes the camera while standing, so track-up places the position again. */
    var zoomTicks by mutableIntStateOf(0)
        private set
    /** Current map rotation, read only in the draw phase (no recomposition): off-track arrow, north needle. */
    val rotation = mutableFloatStateOf(0f)
    /** Smooth movement between fixes. */
    val animation = PoseAnimation()
    /** Pose currently shown. */
    val shown: DisplayPose? get() = animation.shown
    val compass = CompassHeading(context)
    /** The device compass turns the map right now (standing, track-up) – for the needle on the map. */
    var compassTurns by mutableStateOf(false)
    /** Last zoom with the device's keys – for the zoom level shown for a moment; null once it was shown. */
    var keyZoom by mutableStateOf<KeyZoom?>(null)

    fun zoomByKey(d: Int) {
        manualZoom(d)
        keyZoom = KeyZoom(map.zoomLevel, zoomTicks)
    }

    fun manualZoom(d: Int) {
        zoomPausedUntil = SystemClock.elapsedRealtime() + RESUME_AFTER_MS
        if (d > 0) map.zoomIn() else map.zoomOut()
        zoomTicks++
    }

    /** Back to following the position, auto-zoom on again. */
    fun resumeFollow() { follow = true; zoomPausedUntil = 0 }

    /** The rider looks somewhere else (zoom to a track …): pause following like a touch would. */
    fun lookElsewhere() { follow = false; lastTouch = SystemClock.elapsedRealtime() }

    fun northUp() { map.resetRotation(); rotation.floatValue = 0f }

    /**
     * Dock button: track-up ↔ north-up; if the map was turned by hand, north goes back up first.
     * Returns true if track-up was switched on but can't turn the map yet (no course, no compass).
     */
    fun toggleTrackUp(compassWhenStanding: Boolean): Boolean {
        if (!trackUp && abs(angleDiff(map.currentRotation.toDouble(), 0.0)) > 1.0) { northUp(); return false }
        trackUp = !trackUp
        if (!trackUp) { northUp(); return false }
        return shown?.headingDeg == null && !(compassWhenStanding && compass.available)
    }

    /** Called every second: riding again some time after the last touch → follow again. */
    fun autoResume(s: NavState?, gpsOk: Boolean, elapsed: Long) {
        if (!follow && resumesFollow(s?.speedMps, gpsOk, elapsed - lastTouch)) follow = true
    }
}

/** Zoom [level] reached with a key; [tick] differs for every press, also at the end of the zoom range. */
internal data class KeyZoom(val level: Int, val tick: Int)

/** Follow mode comes back by itself: riding (GPS fine, faster than walking) some time after the last touch. */
internal fun resumesFollow(speedMps: Double?, gpsOk: Boolean, sinceTouchMs: Long): Boolean =
    speedMps != null && gpsOk && speedMps > 1.4 && sinceTouchMs > RESUME_AFTER_MS

/**
 * What was last handed to the map – to skip redundant redraws. The map's zoom level counts too: in track-up the
 * center lies ahead of the position by a share of the screen, so after a manual zoom it has to be placed again.
 */
internal class AppliedCamera {
    private var pose: DisplayPose? = null
    private var follow: Boolean? = null
    private var trackUp: Boolean? = null
    private var zoom: Int? = null
    private var mapZoom: Int? = null

    /** True (and remembered as applied) if anything changed since the last call that returned true. */
    fun changed(pose: DisplayPose, follow: Boolean, trackUp: Boolean, zoom: Int?, mapZoom: Int): Boolean {
        val p = this.pose
        if (p != null && !pose.differs(p) && this.follow == follow && this.trackUp == trackUp && this.zoom == zoom && this.mapZoom == mapZoom) return false
        this.pose = pose; this.follow = follow; this.trackUp = trackUp; this.zoom = zoom; this.mapZoom = mapZoom
        return true
    }
}

/**
 * Touch, zoom keys, start position, compass and the smooth movement of the map with each fix. [paused]: the map is
 * covered (full-screen menu) – no frames, no compass; afterwards it jumps to the current pose instead of sliding there.
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
internal fun MapCameraEffects(camera: MapCamera, map: IvanMap, settings: Settings, paused: Boolean) {
    // Panning or turning the map by hand pauses follow mode (resumes automatically)
    DisposableEffect(map) {
        val slop = ViewConfiguration.get(map.view.context).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        map.view.setOnTouchListener { _, ev ->
            camera.lastTouch = SystemClock.elapsedRealtime()
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) { downX = ev.x; downY = ev.y }
            if (ev.actionMasked == MotionEvent.ACTION_MOVE && (ev.pointerCount > 1 || hypot(ev.x - downX, ev.y - downY) > slop)) camera.follow = false
            if (ev.actionMasked == MotionEvent.ACTION_MOVE || ev.actionMasked == MotionEvent.ACTION_UP) {
                camera.rotation.floatValue = map.currentRotation
            }
            false
        }
        onDispose { map.view.setOnTouchListener(null) }
    }
    LaunchedEffect(map) { zoomKeys.collect { camera.zoomByKey(it) } }

    // Start at the last map position (until the first fix) and always at the last zoom level –
    // also after a map reload, as auto-zoom is optional
    LaunchedEffect(map) {
        settings.lastPosition()?.let { (lat, lon, z) ->
            val pos = LocationHub.state.value?.display
            if (pos == null) map.centerOn(lat, lon, z) else map.centerOn(pos.lat, pos.lon, z)
        }
    }
    LaunchedEffect(map) {
        while (true) { delay(15_000); map.center.let { settings.saveLastPosition(it.latitude, it.longitude, map.zoomLevel) } }
    }

    // Track-up while standing (option): the GPS course only exists while moving → device compass
    val compass = camera.compass
    val compassOn = settings.compassWhenStanding && camera.trackUp && camera.follow && compass.available && !paused
    DisposableEffect(compassOn) {
        if (compassOn) compass.start()
        onDispose { compass.stop(); camera.compassTurns = false }
    }
    // After a replayed ride the shown pose is the ride's: start again from the next real fix – otherwise
    // the replay's last direction stays (arrow, turned map) until the rider moves
    val replaying by LocationHub.replayingRide.collectAsState()
    LaunchedEffect(replaying) { if (!replaying) camera.animation.forget() }

    // Smooth movement: one frame loop for all fixes. Each fix starts a new leg from where the map is towards the
    // pose expected at the next fix (no lag, no jumps); frames only read it – also at 10 Hz and in fast replays
    val follow = camera.follow
    val trackUp = camera.trackUp
    val applied = remember { AppliedCamera() }
    LaunchedEffect(follow, trackUp, compassOn, paused) {
        val animation = camera.animation
        if (paused) { animation.forget(); return@LaunchedEffect }
        var leg: NavState? = null
        var lastFrame = 0L
        while (true) {
            val s = LocationHub.state.value
            if (s == null) {
                // No fix yet: the compass can at least turn the map around its center
                coroutineScope {
                    val turning = if (compassOn) launch {
                        compass.heading.collect { h ->
                            camera.compassTurns = h != null
                            if (h != null && abs(angleDiff(map.currentRotation.toDouble(), -h)) > 0.3) {
                                map.rotateTo(-h.toFloat()); camera.rotation.floatValue = map.currentRotation
                            }
                        }
                    } else null
                    LocationHub.state.first { it != null }
                    turning?.cancel()
                }
                continue
            }
            val useCompass = compassOn && s.speedMps < STANDING_MPS
            // Auto-zoom (option) is paused after a manual zoom and resumes only while riding (not when standing and looking around);
            // checked every frame, not only on a new fix, so a rider starting to move later gets it back
            if (camera.zoomPausedUntil != 0L && SystemClock.elapsedRealtime() >= camera.zoomPausedUntil && s.speedMps > 1.4) camera.zoomPausedUntil = 0L
            if (s !== leg) {
                leg = s
                animation.newLeg(s.display, s.predicted, LocationHub.publishedAtNanos, LocationHub.arrivalIntervalMs)
                if (useCompass) compass.setLocation(s.fix.lat, s.fix.lon, s.altitudeM)
            }
            val t = withFrameNanos { it }
            if (t - lastFrame < FRAME_NS) continue
            lastFrame = t
            var pose = animation.at(t)
            val compassHeading = if (useCompass) compass.heading.value else null
            compassHeading?.let { pose = pose.copy(headingDeg = it) }
            camera.compassTurns = compassHeading != null
            val zoom = if (settings.autoZoom && camera.zoomPausedUntil == 0L) s.autoZoom else null
            // Redraw only on a real change – standing still, the engine keeps the pose identical
            if (applied.changed(pose, follow, trackUp, zoom, map.zoomLevel)) map.update(pose, follow, trackUp, zoom)
            camera.rotation.floatValue = map.currentRotation
            // Arrived: no frames until the next fix or a manual zoom (with the compass: keep turning)
            if (animation.arrived(t) && !useCompass) {
                val ticks = camera.zoomTicks
                merge(LocationHub.state.filter { it !== s }, snapshotFlow { camera.zoomTicks }.filter { it != ticks }).first()
            }
        }
    }
}
