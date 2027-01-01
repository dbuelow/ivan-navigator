package app.ivan.settings

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.edit
import app.ivan.module.ui.IvanAccent
import java.io.File
import kotlin.reflect.KProperty

enum class NightMode { OFF, ON, AUTO }

/** Where the panel with speed, curve … sits: a column at the left or right, or a band across the top or bottom. */
enum class PanelSide(val label: String) {
    LEFT("Left"), RIGHT("Right"), TOP("Top"), BOTTOM("Bottom");

    val isColumn get() = this == LEFT || this == RIGHT
}

/**
 * User settings, persisted in SharedPreferences and observable from Compose. All switches default to off, except the
 * blocks that guide along a track ([showCurve], [showDistance], [showPoints]).
 */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("ui", Context.MODE_PRIVATE)

    init {
        // The overview map is gone (0.3.4): drop its switch and the tile cache it may have left behind
        if (prefs.contains("overviewMap")) {
            prefs.edit { remove("overviewMap") }
            listOfNotNull(context.cacheDir, context.externalCacheDir).forEach { File(it, "overviewcache").deleteRecursively() }
        }
    }

    /** Size of everything on the map (roads, symbols, labels), like DMD2 "Map Scale". Needs a map reload. */
    var mapScale by pref(prefs.getFloat("mapScale", 1.0f)) { putFloat("mapScale", it) }
    /** Text size of map labels on top of [mapScale]. Needs a map reload. */
    var labelScale by pref(prefs.getFloat("labelScale", 1.0f)) { putFloat("labelScale", it) }
    var highContrast by pref(prefs.getBoolean("highContrast", false)) { putBoolean("highContrast", it) }
    var nightMode by pref(NightMode.entries.getOrElse(prefs.getInt("nightMode", if (prefs.getBoolean("night", false)) 1 else 0)) { NightMode.OFF }) { putInt("nightMode", it.ordinal) }
    /** Hide POI symbols on the map (fuel, camping, food, water, emergency). Needs a map reload. */
    var hidePois by pref(prefs.getBoolean("hidePois", false)) { putBoolean("hidePois", it) }
    /** Accent color of the menu, the panel and the map buttons (ice blue or trail lime). */
    var accent by pref(IvanAccent.entries.getOrElse(prefs.getInt("accent", 0)) { IvanAccent.ICE }) { putInt("accent", it.ordinal) }
    var colorBySurface by pref(prefs.getBoolean("colorBySurface", false)) { putBoolean("colorBySurface", it) }
    /** Follow mode zooms by speed (closer when slow, wider when fast). Off: the zoom stays where the rider put it. */
    var autoZoom by pref(prefs.getBoolean("autoZoom", false)) { putBoolean("autoZoom", it) }
    /** Track-up while standing: turn the map with the device compass (the GPS course needs movement). */
    var compassWhenStanding by pref(prefs.getBoolean("compassWhenStanding", false)) { putBoolean("compassWhenStanding", it) }
    /** A needle on the map while the device compass turns it ([compassWhenStanding]). */
    var showCompass by pref(prefs.getBoolean("showCompass", false)) { putBoolean("showCompass", it) }
    /** The zoom level for a moment after zooming with the device's keys. */
    var showZoomLevel by pref(prefs.getBoolean("showZoomLevel", false)) { putBoolean("showZoomLevel", it) }
    /** The safety notice of the first start was confirmed. */
    var safetyNoticeSeen by pref(prefs.getBoolean("safetyNoticeSeen", false)) { putBoolean("safetyNoticeSeen", it) }
    var showSpeed by pref(prefs.getBoolean("showSpeed", false)) { putBoolean("showSpeed", it) }
    /** Clock, battery and GPS altitude (the system status bar is hidden). */
    var showStatusLine by pref(prefs.getBoolean("showStatusLine", false)) { putBoolean("showStatusLine", it) }
    /** On a track: next curve, distance left, points ahead (gates, fuel, waypoints, climb). */
    var showCurve by pref(prefs.getBoolean("showCurve", true)) { putBoolean("showCurve", it) }
    var showDistance by pref(prefs.getBoolean("showDistance", true)) { putBoolean("showDistance", it) }
    var showPoints by pref(prefs.getBoolean("showPoints", true)) { putBoolean("showPoints", it) }
    /** The panel shows more detail and the map moves beside it (until 0.4.2: the split view). */
    var panelExtended by pref(prefs.getBoolean("panelExtended", prefs.getBoolean("splitView", false))) { putBoolean("panelExtended", it) }
    private var panelLandscape by pref(side("panelLandscape", PanelSide.LEFT)) { putString("panelLandscape", it.name) }
    private var panelPortrait by pref(side("panelPortrait", PanelSide.TOP)) { putString("panelPortrait", it.name) }
    private fun side(key: String, default: PanelSide) = PanelSide.entries.firstOrNull { it.name == prefs.getString(key, null) } ?: default

    /** Where the panel sits; landscape and portrait keep their own place. */
    fun panelSide(landscape: Boolean): PanelSide = if (landscape) panelLandscape else panelPortrait
    fun setPanelSide(landscape: Boolean, side: PanelSide) { if (landscape) panelLandscape = side else panelPortrait = side }
    /** Elevation profile of the way ahead. */
    var elevationCard by pref(prefs.getBoolean("elevationCard", false)) { putBoolean("elevationCard", it) }
    /** Folder with elevation data (*.hgt) for hillshading and elevation profiles. Needs a map reload. */
    var demFolder by pref(prefs.getString("demFolder", null)?.let(Uri::parse)) { putString("demFolder", it?.toString()) }

    // Last map position (restored at start until the first GPS fix)
    fun saveLastPosition(lat: Double, lon: Double, zoom: Int) {
        prefs.edit { putFloat("lastLat", lat.toFloat()).putFloat("lastLon", lon.toFloat()).putInt("lastZoom", zoom) }
    }

    fun lastPosition(): Triple<Double, Double, Int>? =
        if (!prefs.contains("lastLat")) null
        else Triple(prefs.getFloat("lastLat", 0f).toDouble(), prefs.getFloat("lastLon", 0f).toDouble(), prefs.getInt("lastZoom", 13))

    /** Compose-observable property that writes through to SharedPreferences. */
    private class Pref<T>(private val state: MutableState<T>, private val prefs: SharedPreferences, private val save: SharedPreferences.Editor.(T) -> Unit) {
        operator fun getValue(thisRef: Any?, property: KProperty<*>): T = state.value
        operator fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            state.value = value
            prefs.edit { save(value) }
        }
    }

    private fun <T> pref(initial: T, save: SharedPreferences.Editor.(T) -> Unit) = Pref(mutableStateOf(initial), prefs, save)
}
