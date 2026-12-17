package app.ivan.map

import android.content.Context
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.util.Log
import android.view.View
import app.ivan.core.GeoPoint
import app.ivan.core.angleDiff
import app.ivan.core.destination
import app.ivan.core.nav.DisplayPose
import org.mapsforge.core.model.BoundingBox
import org.mapsforge.core.model.LatLong
import org.mapsforge.core.model.Rotation
import org.mapsforge.core.util.LatLongUtils
import org.mapsforge.core.util.MercatorProjection
import org.mapsforge.map.android.graphics.AndroidGraphicFactory
import org.mapsforge.map.layer.hills.DemFolder
import org.mapsforge.map.android.util.AndroidUtil
import org.mapsforge.map.android.view.MapView
import org.mapsforge.map.datastore.MapDataStore
import org.mapsforge.map.layer.hills.AdaptiveClasyHillShading
import org.mapsforge.map.layer.hills.HillsRenderConfig
import org.mapsforge.map.layer.hills.MemoryCachingHgtReaderTileSource
import org.mapsforge.map.layer.labels.LabelLayer
import org.mapsforge.map.layer.renderer.TileRendererLayer
import org.mapsforge.map.rendertheme.XmlRenderTheme
import kotlin.math.abs

/** Appearance options that need a map reload when changed. */
data class MapLook(val mapScale: Float, val labelScale: Float, val dem: DemFolder?, val hidePois: Boolean = false)

/**
 * Wraps the Mapsforge map view: several map files at once, labels on their own layer
 * (required for track-up rotation), optional hillshading, GPX layer, position arrow,
 * night/high-contrast color filters.
 */
class IvanMap(context: Context, stores: List<MapDataStore>, theme: XmlRenderTheme, look: MapLook) {

    val view: MapView = MapView(context).apply {
        isClickable = true
        mapScaleBar.isVisible = true
        // Bottom right: the left edge holds the elevation profile and overview map
        mapScaleBar.setScaleBarPosition(org.mapsforge.map.scalebar.MapScaleBar.ScaleBarPosition.BOTTOM_RIGHT)
        setBuiltInZoomControls(false)
        keepScreenOn = true
        model.displayModel.setUserScaleFactor(look.mapScale)
        model.mapViewPosition.zoomLevelMin = 5
        model.mapViewPosition.zoomLevelMax = 20
        // Track-up: larger buffer so rotating doesn't leave empty corners
        model.frameBufferModel.overdrawFactor = 1.5
        // Two-finger twist rotates the map (off by default in Mapsforge)
        touchGestureHandler.isRotationEnabled = true
    }

    /** All map files as one data store (also used to read fuel stations/surfaces along tracks). */
    // Overlapping maps (e.g. Balkan contains Slovenia) are de-duplicated, not rendered twice
    val dataStore = OverlapAwareDataStore()
    private val positionLayer = PositionLayer()
    val tracks: TracksLayer = TracksLayer(context.resources.displayMetrics.density * look.mapScale)
    private val hills: HillsRenderConfig?

    /** Completes when the first map tile is in the tile cache (rendered or read from the disk cache) – start-up measurement. */
    val firstTile = kotlinx.coroutines.CompletableDeferred<Unit>()

    init {
        stores.forEach { dataStore.addMapDataStore(it, false, false) }

        hills = look.dem?.let { dem ->
            runCatching {
                HillsRenderConfig(MemoryCachingHgtReaderTileSource(dem, AdaptiveClasyHillShading(), AndroidGraphicFactory.INSTANCE))
                    .also { it.indexOnThread() }
            }.onFailure { Log.w("IvanMap", "hillshading unavailable", it) }.getOrNull()
        }

        val tileCache = AndroidUtil.createTileCache(
            // Own cache without POIs, so switching doesn't show stale tiles
            context, if (look.hidePois) "mapcache-nopoi" else "mapcache",
            view.model.displayModel.tileSize, 2f, // larger tile cache because of rotation
            view.model.frameBufferModel.overdrawFactor,
        )
        tileCache.addObserver(object : org.mapsforge.map.model.common.Observer {
            override fun onChange() { firstTile.complete(Unit) }
        })
        val tileLayer = TileRendererLayer(
            tileCache, if (look.hidePois) PoiHidingDataStore(dataStore) else dataStore, view.model.mapViewPosition,
            false, false, true, // opaque, labels NOT in tiles, cache labels
            AndroidGraphicFactory.INSTANCE, hills,
        )
        tileLayer.setTextScale(look.labelScale)
        tileLayer.setXmlRenderTheme(theme)
        val labelLayer = LabelLayer(AndroidGraphicFactory.INSTANCE, tileLayer.labelStore)

        view.layerManager.layers.apply {
            add(tileLayer)
            add(tracks)      // GPX below the labels so names stay readable
            add(labelLayer)
            add(positionLayer)
        }

        if (stores.isNotEmpty()) {
            view.setCenter(dataStore.boundingBox().centerPoint)
            view.setZoomLevel(9)
        }
    }

    /**
     * Draws the own position and – in follow mode – moves the camera: center, rotation, zoom.
     * Track-up: the map is rotated so the travel direction points up; own position in the lower third
     * so more of the way ahead is visible. Called for every animation frame.
     */
    fun update(pose: DisplayPose, follow: Boolean, trackUp: Boolean, zoom: Int?) {
        positionLayer.update(pose.lat, pose.lon, pose.headingDeg)
        if (!follow) return

        val position = view.model.mapViewPosition
        zoom?.let { if (it != position.zoomLevel.toInt() && !position.animationInProgress()) position.setZoomLevel(it.toByte(), true) }

        val heading = pose.headingDeg
        val rotationDeg = if (trackUp && heading != null) -heading else 0.0
        val w = view.width; val h = view.height
        if (w > 0 && h > 0 && abs(angleDiff(view.mapRotation.degrees.toDouble(), rotationDeg)) > 0.3) {
            view.rotate(Rotation(rotationDeg.toFloat(), w / 2f, h / 2f))
        }

        if (trackUp && heading != null && h > 0) {
            // Map center is LOOK_AHEAD (fraction of the height) ahead of the own position
            val mapSize = MercatorProjection.getMapSize(position.zoomLevel, view.model.displayModel.tileSize)
            val metersPerPixel = MercatorProjection.calculateGroundResolution(pose.lat, mapSize)
            val ahead = destination(GeoPoint(pose.lat, pose.lon), heading, h * LOOK_AHEAD * metersPerPixel)
            position.setCenter(LatLong(ahead.lat, ahead.lon))
        } else {
            position.setCenter(LatLong(pose.lat, pose.lon))
        }
    }

    fun setGpsState(accuracyM: Double?, lost: Boolean) = positionLayer.setGpsState(accuracyM, lost)

    fun resetRotation() = rotateTo(0f)

    /** Rotates the map around the screen center (degrees, clockwise; -heading = heading points up). */
    fun rotateTo(degrees: Float) {
        if (view.width > 0) view.rotate(Rotation(degrees, view.width / 2f, view.height / 2f))
    }

    /** Current map rotation in degrees (0 = north up). */
    val currentRotation: Float get() = view.mapRotation.degrees

    fun centerOn(lat: Double, lon: Double, zoom: Int? = null) {
        view.setCenter(LatLong(lat, lon))
        zoom?.let { view.setZoomLevel(it.toByte()) }
    }

    val center: LatLong get() = view.model.mapViewPosition.center
    val zoomLevel: Int get() = view.model.mapViewPosition.zoomLevel.toInt()

    /** Shows the whole area (e.g. a track). */
    fun zoomTo(minLat: Double, minLon: Double, maxLat: Double, maxLon: Double) {
        val box = BoundingBox(minLat, minLon, maxLat, maxLon)
        val dim = view.dimension ?: return
        val zoom = LatLongUtils.zoomForBounds(dim, box, view.model.displayModel.tileSize).coerceIn(5, 16)
        view.setCenter(box.centerPoint)
        view.setZoomLevel(zoom.toByte())
    }

    fun zoomIn() = view.model.mapViewPosition.zoomIn()
    fun zoomOut() = view.model.mapViewPosition.zoomOut()

    /**
     * Color filters: night = inverted brightness with hue kept (roads/tracks keep their colors), slightly
     * dimmed; high contrast = stronger contrast and saturation against glare (like DMD2 "High Contrast").
     */
    fun setLook(night: Boolean, highContrast: Boolean) {
        val m = ColorMatrix()
        if (highContrast && !night) {
            val c = 1.25f; val t = (1 - c) * 128
            m.set(floatArrayOf(c, 0f, 0f, 0f, t, 0f, c, 0f, 0f, t, 0f, 0f, c, 0f, t, 0f, 0f, 0f, 1f, 0f))
            m.postConcat(ColorMatrix().apply { setSaturation(1.15f) })
        }
        if (night) {
            val k = 0.85f
            m.set(
                floatArrayOf(
                    0.574f * k, -1.430f * k, -0.144f * k, 0f, 255f * k,
                    -0.426f * k, -0.430f * k, -0.144f * k, 0f, 255f * k,
                    -0.426f * k, -1.430f * k, 0.856f * k, 0f, 255f * k,
                    0f, 0f, 0f, 1f, 0f,
                ),
            )
        }
        if (night || highContrast) {
            view.setLayerType(View.LAYER_TYPE_HARDWARE, android.graphics.Paint().apply { colorFilter = ColorMatrixColorFilter(m) })
        } else {
            view.setLayerType(View.LAYER_TYPE_NONE, null)
        }
    }

    companion object {
        /** Own position in track-up: 25 % of the view height below the center (≈ lower third). */
        private const val LOOK_AHEAD = 0.25
    }

    /** Map files are closed by the caller (MapStorage.OpenMaps). */
    fun destroy() {
        hills?.interruptAndDestroy()
        view.destroyAll()
    }
}
