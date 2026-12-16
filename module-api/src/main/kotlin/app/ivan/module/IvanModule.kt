package app.ivan.module

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import app.ivan.core.gpx.Track
import app.ivan.core.nav.GpsFix
import app.ivan.core.nav.NavState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.mapsforge.core.graphics.Canvas
import org.mapsforge.core.graphics.GraphicFactory
import java.io.File

/**
 * A feature beyond navigation, switched on and off in Menu → Modules (all off by default).
 * Switched off, none of its code runs: no GPS fixes, nothing on the map, nothing in the menu.
 *
 * A module can only appear in fixed places – a card on the menu start page, a marker in the status
 * line, a layer on the map, the text of the GPS notification – and its own page in Menu → Modules.
 * It never changes the core's pages. Everything it may use from Ivan is in this package and [ModuleHost].
 */
abstract class IvanModule {
    /** Stable key (stored setting) – never change it. */
    abstract val id: String
    abstract val title: String
    /** What it does, short – on its tile in Menu → Modules (two lines at most). */
    abstract val description: String
    /** Longer text on the module's page while it is off (what it does, what it records); default [description]. */
    open val details: String get() = description
    abstract val icon: ImageVector
    /** Debug module (testing, field tests): listed in its own section, not needed for riding. */
    open val debug: Boolean get() = false

    /** Switched on by the user (not at an app start) – called right before [onEnable]. Main thread. */
    open fun onSwitchedOn(host: ModuleHost) {}

    /** Switched on – also at every app start while it is on. Main thread. */
    open fun onEnable(host: ModuleHost) {}

    /** Switched off: finish whatever is running (keep the user's data). Main thread. */
    open fun onDisable() {}

    /** Asked before switching off if that ends something (e.g. a running recording); null = no question. */
    open fun disableWarning(): String? = null

    /** Every GPS fix while it is on, also with the screen off. Main thread – keep it short. */
    open fun onFix(fix: GpsFix) {}

    /** Result of the navigation engine for every fix (after [onFix]). Main thread – keep it short. */
    open fun onNavigation(state: NavState) {}

    /**
     * The track the navigation follows (null = none) – on every change and once when the module is
     * switched on. Comes in order with the fixes; any thread – keep it short.
     */
    open fun onTrack(track: Track?, reversed: Boolean) {}

    /** True: Ivan measures how smoothly the screen is drawn while it is visible and calls [onFrames]. */
    open val wantsFrameStats: Boolean get() = false

    /** Drawing statistics, about once a minute while Ivan is visible. Main thread. */
    open fun onFrames(stats: FrameStats) {}

    /** Drawn on the map above the tracks and below the followed track; null = nothing. */
    open val mapOverlay: MapOverlay? get() = null

    /** Short marker in the status line at the top (e.g. "● REC"); null = none. */
    open val statusChip: StateFlow<StatusChip?> get() = ModuleDefaults.noChip

    /** Text of the GPS notification while it matters (e.g. "Recording ride · 42.3 km"); null = default. */
    open val notificationText: StateFlow<String?> get() = ModuleDefaults.noText

    /** True while GPS must keep running with Ivan in the background (otherwise it pauses without a track). */
    open val keepsGpsRunning: StateFlow<Boolean> get() = ModuleDefaults.off

    /** Short state on its tile while it is on (e.g. "recording"); null = just "On". */
    open val status: StateFlow<String?> get() = ModuleDefaults.noText

    /** Optional card on the menu start page – for actions needed while riding (large, few). */
    @Composable
    open fun MenuCard(host: ModuleHost) {}

    /**
     * True: it has its own page ([Page]) – a tap on its tile opens it (also while off: then Ivan shows [details]
     * and "Switch on"). False: the tile only switches it.
     */
    open val hasPage: Boolean get() = true

    /** The module's page in Menu → Modules while it is on (below the page header with its title and switch). */
    @Composable
    open fun Page(host: ModuleHost) {}
}

/** What Ivan offers a module. */
interface ModuleHost {
    /** Application context. */
    val context: Context

    /** Debug build (e.g. simulated rides may be used for testing). */
    val debugBuild: Boolean

    /** Make sure GPS reception is running (e.g. a module just started something that needs positions). */
    fun startGps()

    /** Redraw the map, e.g. after a [MapOverlay] changed without a new GPS fix. */
    fun redrawMap()

    /** Takes a GPX file into Ivan's track list; returns its title. Blocking – call it off the main thread. */
    fun addTrack(file: File): String

    /**
     * Plays a recorded ride instead of GPS (testing): fixes with their original time gaps divided by
     * [speed], track changes as they happened. Ends at the end of the steps, with [stopReplay] or with
     * "Stop simulation" on the map; then the track followed before is followed again and GPS returns.
     */
    fun replay(steps: List<ReplayStep>, speed: Double)

    fun stopReplay()

    /** True while a [replay] runs. */
    val replaying: StateFlow<Boolean>
}

/** One step of a replayed ride. */
sealed interface ReplayStep {
    /** A GPS fix, [waitMs] of ride time after the previous one. */
    class Fix(val fix: GpsFix, val waitMs: Long) : ReplayStep

    /**
     * Follow the track with this [fingerprint] (`RideLogFormat.fingerprint`, null = stop following). Ivan
     * looks for it in its track list; if it isn't there, [gpx] is added to the list first.
     */
    class Follow(val fingerprint: String?, val gpx: File?, val reversed: Boolean) : ReplayStep
}

/** How smoothly the screen was drawn in a period: frame counts and durations (ms). */
data class FrameStats(
    val periodMs: Long,
    val frames: Int,
    /** Longer than 33 ms (below 30 fps). */
    val slow: Int,
    /** Longer than 700 ms (visible freeze). */
    val frozen: Int,
    val p50Ms: Int,
    val p90Ms: Int,
    val maxMs: Int,
)

/** Marker in the status line. */
data class StatusChip(val text: String, val color: Color)

/** Draws on the map; runs on the map's render thread. */
fun interface MapOverlay {
    fun draw(canvas: Canvas, frame: MapFrame)
}

/**
 * Where the map is drawn: positions are normalized Web-Mercator coordinates (0..1, see [mercatorX]);
 * screen pixel = coordinate × [worldSize] − origin. Reused between frames – don't keep it.
 */
class MapFrame(
    /** Creates paints and paths. */
    val graphics: GraphicFactory,
    /** Screen density (dp → px). */
    val density: Float,
) {
    var zoom = 0; private set
    var worldSize = 0.0; private set
    var originX = 0.0; private set
    var originY = 0.0; private set
    var width = 0f; private set
    var height = 0f; private set

    fun x(mercX: Double) = (mercX * worldSize - originX).toFloat()
    fun y(mercY: Double) = (mercY * worldSize - originY).toFloat()

    /** Visible area in Mercator coordinates, widened by [marginPx]. */
    fun minX(marginPx: Float) = (originX - marginPx) / worldSize
    fun minY(marginPx: Float) = (originY - marginPx) / worldSize
    fun maxX(marginPx: Float) = (originX + width + marginPx) / worldSize
    fun maxY(marginPx: Float) = (originY + height + marginPx) / worldSize

    /** Called by the map before each frame. */
    fun set(zoom: Int, worldSize: Double, originX: Double, originY: Double, width: Float, height: Float) {
        this.zoom = zoom; this.worldSize = worldSize; this.originX = originX; this.originY = originY
        this.width = width; this.height = height
    }

    companion object {
        fun mercatorX(lon: Double) = (lon + 180.0) / 360.0
        fun mercatorY(lat: Double): Double {
            val r = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
            return 0.5 - kotlin.math.ln(kotlin.math.tan(Math.PI / 4 + r / 2)) / (2 * Math.PI)
        }
    }
}

object ModuleDefaults {
    val noChip: StateFlow<StatusChip?> = MutableStateFlow(null)
    val noText: StateFlow<String?> = MutableStateFlow(null)
    val off: StateFlow<Boolean> = MutableStateFlow(false)
}
