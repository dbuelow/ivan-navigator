package app.ivan.module

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import app.ivan.core.gpx.Track
import app.ivan.core.nav.GpsFix
import app.ivan.core.nav.NavState
import app.ivan.core.nav.SatelliteReport
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.mapsforge.core.graphics.Canvas
import org.mapsforge.core.graphics.GraphicFactory
import java.io.File

/**
 * A feature beyond navigation, switched on and off in Menu → Modules (all off by default).
 * Switched off, none of its code runs: no GPS fixes, nothing on the map, nothing in the menu.
 *
 * A module can only appear in fixed places – a card on the menu start page, a marker in the status
 * line, a layer on the map, the text of the GPS notification – and in Menu → Modules: its row there (the row
 * is its switch), what it shows under the row while on ([Inline]) and an optional list page ([Detail]).
 * Beyond its switches in Menu → Display ([DisplaySettings]) it never changes the core's pages. Everything it may use from Ivan is in this package and [ModuleHost].
 */
abstract class IvanModule {
    /** Stable key (stored setting) – never change it. */
    abstract val id: String
    abstract val title: String
    /** What it does, short – one line under its title in Menu → Modules. */
    abstract val description: String
    abstract val icon: ImageVector
    /** Debug module (testing, field tests): listed in the "Developer" section (collapsed), not needed for riding. */
    open val debug: Boolean get() = false

    /** Switched on by the user (not at an app start) – called right before [onEnable]. Main thread. */
    open fun onSwitchedOn(host: ModuleHost) {}

    /** Switched on – also at every app start while it is on. Main thread. */
    open fun onEnable(host: ModuleHost) {}

    /** Switched off: finish whatever is running (keep the user's data). Main thread. */
    open fun onDisable() {}

    /** Ivan came on the screen or left it – and once after [onEnable]. Main thread. */
    open fun onVisible(visible: Boolean) {}

    /** Asked before switching off if that ends something (e.g. a running recording); null = no question. */
    open fun disableWarning(): String? = null

    /** Every GPS fix while it is on, also with the screen off. Main thread – keep it short. */
    open fun onFix(fix: GpsFix) {}

    /** Result of the navigation engine for every fix (after [onFix]). Main thread – keep it short. */
    open fun onNavigation(state: NavState) {}

    /** Satellite status of the receiver, about once a second while GPS runs – also before the first fix. Main thread. */
    open fun onSatellites(report: SatelliteReport) {}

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

    /** Short marker beside the clock in the panel (e.g. "● REC"); null = none. */
    open val statusChip: StateFlow<StatusChip?> get() = ModuleDefaults.noChip

    /** Values in the panel (e.g. "82 °C"); empty = nothing. */
    open val mapLine: StateFlow<List<StatusChip>> get() = ModuleDefaults.noLine

    /**
     * What it measures, for the ride log (name → value, empty = nothing at the moment); null = nothing ever. Collected only
     * while a ride is logged – a module may measure more then.
     */
    open val logValues: Flow<Map<String, Double>>? get() = null

    /** Text of the GPS notification while it matters (e.g. "Recording ride · 42.3 km"); null = default. */
    open val notificationText: StateFlow<String?> get() = ModuleDefaults.noText

    /** True while GPS must keep running with Ivan in the background (otherwise it pauses without a track). */
    open val keepsGpsRunning: StateFlow<Boolean> get() = ModuleDefaults.off

    /** Optional card on the menu start page – for actions needed while riding (large, few). */
    @Composable
    open fun MenuCard(host: ModuleHost) {}

    /**
     * Shown under its row in Menu → Modules while it is on: what it needs then (start/stop, a permission, a link to
     * [Detail]) – short, the feature already works once it is on. [openDetail] opens [Detail].
     */
    @Composable
    open fun Inline(host: ModuleHost, openDetail: () -> Unit) {}

    /** Title of its section in Menu → Display ([DisplaySettings]); null = it has none. */
    open val displayTitle: String? get() = null

    /** What of it shows on the map: rows with switches, in Menu → Display while the module is on. */
    @Composable
    open fun DisplaySettings(host: ModuleHost) {}

    /** Title of its own page ([Detail], e.g. "Recordings"); null = it has none. */
    open val detailTitle: String? get() = null

    /** Its own page while it is on, opened from [Inline] – for lists (below the page header with [detailTitle]). */
    @Composable
    open fun Detail(host: ModuleHost) {}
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

    /** [IvanModule.logValues] of the switched-on modules, each with the module's id. */
    val logValues: Flow<Pair<String, Map<String, Double>>> get() = emptyFlow()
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

/**
 * A marker beside the clock, or a value in the panel. The compact panel shows [text], the extended one [value] with its
 * [name] above it where a module gives them. [warning]: the rider has to see it – never left out for lack of room.
 */
data class StatusChip(val text: String, val color: Color, val name: String? = null, val value: String? = null, val warning: Boolean = false)

/** Draws on the map; runs on the map's render thread. */
fun interface MapOverlay {
    fun draw(canvas: Canvas, frame: MapFrame)
}

/**
 * Where the map is drawn: positions are normalized Web-Mercator coordinates (0..1, see [app.ivan.core.Mercator]);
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
}

object ModuleDefaults {
    val noChip: StateFlow<StatusChip?> = MutableStateFlow(null)
    val noLine: StateFlow<List<StatusChip>> = MutableStateFlow(emptyList())
    val noText: StateFlow<String?> = MutableStateFlow(null)
    val off: StateFlow<Boolean> = MutableStateFlow(false)
}
