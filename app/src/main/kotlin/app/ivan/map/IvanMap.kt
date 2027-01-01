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
import kotlin.math.abs
import org.mapsforge.core.model.BoundingBox
import org.mapsforge.core.model.LatLong
import org.mapsforge.core.model.Rotation
import org.mapsforge.core.util.LatLongUtils
import org.mapsforge.core.util.MercatorProjection
import org.mapsforge.map.android.graphics.AndroidGraphicFactory
import org.mapsforge.map.android.input.TouchGestureHandler
import org.mapsforge.map.android.mbtiles.TileMBTilesLayer
import org.mapsforge.map.android.util.AndroidUtil
import org.mapsforge.map.android.view.MapView
import org.mapsforge.map.datastore.MapDataStore
import org.mapsforge.map.layer.cache.InMemoryTileCache
import org.mapsforge.map.layer.hills.AdaptiveClasyHillShading
import org.mapsforge.map.layer.hills.DemFolder
import org.mapsforge.map.layer.hills.HillsRenderConfig
import org.mapsforge.map.layer.hills.MemoryCachingHgtReaderTileSource
import org.mapsforge.map.layer.labels.LabelLayer
import org.mapsforge.map.layer.renderer.TileRendererLayer
import org.mapsforge.map.rendertheme.XmlRenderTheme
import org.mapsforge.map.scalebar.MapScaleBar.ScaleBarPosition

/** Appearance options that need a map reload when changed. */
data class MapLook(val mapScale: Float, val labelScale: Float, val dem: DemFolder?, val hidePois: Boolean = false)

/**
 * Wraps the Mapsforge map view: several map files at once, labels on their own layer
 * (required for track-up rotation), optional hillshading, GPX layer, position arrow,
 * night/high-contrast color filters. With an [overview] (raster world map) installed, far-out zooms show it instead of
 * the vector maps – north up, as its labels are part of the picture.
 */
class IvanMap(context: Context, stores: List<MapDataStore>, theme: XmlRenderTheme, look: MapLook, private val overview: WorldOverview? = null) {

    val view: MapView = MapView(context).apply {
        isClickable = true
        mapScaleBar.isVisible = true
        mapScaleBar.scaleBarPosition = ScaleBarPosition.BOTTOM_RIGHT
        setBuiltInZoomControls(false)
        keepScreenOn = true
        model.displayModel.setUserScaleFactor(look.mapScale)
        model.mapViewPosition.zoomLevelMin = minZoomFor(overview?.minZoom).toByte()
        model.mapViewPosition.zoomLevelMax = 20
        // The buffer edge is the screen diagonal times this: corners are covered at any rotation, 1.2 leaves room for
        // panning. Every map frame draws all of it (1.5 cost half as much CPU again, Review 21 A3)
        model.frameBufferModel.overdrawFactor = 1.2
        // Two-finger twist rotates the map (off by default in Mapsforge)
        touchGestureHandler.isRotationEnabled = true
        // Mapsforge drops the turn of every touch event less than this (25 ms) after the last one – at 60 events a second
        // about every other, so the map turned less far than the fingers. Below 0: every event counts
        TouchGestureHandler.DELTA_TIME = -1
    }

    /** All map files as one data store (also used to read fuel stations/surfaces along tracks). */
    // Overlapping maps (e.g. Balkan contains Slovenia) are de-duplicated, not rendered twice
    val dataStore = OverlapAwareDataStore()
    private val positionLayer = PositionLayer()
    val tracks: TracksLayer = TracksLayer(context.resources.displayMetrics.density * look.mapScale)
    private val hills: HillsRenderConfig?
    private val tileLayer: TileRendererLayer
    private val labelLayer: LabelLayer
    private val overviewLayer: TileMBTilesLayer?

    /** The overview is shown (vector maps, labels and hillshading are off, the map stays north up). */
    @Volatile var overviewShowing = false
        private set
    /** Zoom and center tile of the last overview check – the file is only asked again when they change. */
    private var overviewChecked: Triple<Int, Int, Int>? = null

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
        tileLayer = TileRendererLayer(
            tileCache, if (look.hidePois) PoiHidingDataStore(dataStore) else dataStore, view.model.mapViewPosition,
            false, false, true, // opaque, labels NOT in tiles, cache labels
            AndroidGraphicFactory.INSTANCE, hills,
        )
        tileLayer.setTextScale(look.labelScale)
        tileLayer.setXmlRenderTheme(theme)
        labelLayer = LabelLayer(AndroidGraphicFactory.INSTANCE, tileLayer.labelStore)

        // Raster tiles come straight from the file: a memory cache is enough, nothing on the disk
        overviewLayer = overview?.let { o ->
            val cache = InMemoryTileCache(
                AndroidUtil.getMinimumCacheSize(context, view.model.displayModel.tileSize, view.model.frameBufferModel.overdrawFactor, 2f),
            )
            cache.addObserver(object : org.mapsforge.map.model.common.Observer {
                override fun onChange() { firstTile.complete(Unit) }
            })
            TileMBTilesLayer(cache, view.model.mapViewPosition, false, o.tiles, OverviewGraphics).apply { setVisible(false, false) }
        }

        view.layerManager.layers.apply {
            add(tileLayer)
            overviewLayer?.let { add(it) }
            add(tracks)      // GPX below the labels so names stay readable
            add(labelLayer)
            add(positionLayer)
        }

        if (stores.isNotEmpty()) {
            view.setCenter(dataStore.boundingBox().centerPoint)
            view.setZoomLevel(9)
        }
        if (overviewLayer != null) {
            view.model.mapViewPosition.addObserver(object : org.mapsforge.map.model.common.Observer {
                override fun onChange() = checkOverview()
            })
            checkOverview()
        }
    }

    /** Switches between overview and vector maps for the current zoom and center (position observer). */
    @Synchronized
    private fun checkOverview() {
        val o = overview ?: return
        val layer = overviewLayer ?: return
        val position = view.model.mapViewPosition
        val zoom = position.zoomLevel.toInt()
        val c = position.center
        val key = if (zoom > o.maxZoom) Triple(zoom, 0, 0)
        else Triple(zoom, MercatorProjection.longitudeToTileX(c.longitude, zoom.toByte()), MercatorProjection.latitudeToTileY(c.latitude, zoom.toByte()))
        if (key == overviewChecked) return
        overviewChecked = key
        val shows = overviewShows(zoom, o.maxZoom) { runCatching { o.hasTile(c.latitude, c.longitude, zoom) }.getOrDefault(false) }
        if (shows == overviewShowing) return
        overviewShowing = shows
        layer.isVisible = shows
        tileLayer.isVisible = !shows
        labelLayer.isVisible = !shows
        view.post {
            view.touchGestureHandler.isRotationEnabled = !shows
            if (shows && currentRotation != 0f) resetRotation()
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
        val rotationDeg = if (trackUp && heading != null && !overviewShowing) -heading else 0.0
        val w = view.width; val h = view.height
        if (w > 0 && h > 0 && abs(angleDiff(view.mapRotation.degrees.toDouble(), rotationDeg)) > 0.3) {
            view.rotate(Rotation(rotationDeg.toFloat(), w / 2f, h / 2f))
        }

        // Not on the overview: it is north up, and a share of the screen is thousands of kilometers there
        if (trackUp && heading != null && h > 0 && !overviewShowing) {
            // Map center is LOOK_AHEAD (fraction of the height) ahead of the own position
            val mapSize = MercatorProjection.getMapSize(position.zoomLevel, view.model.displayModel.tileSize)
            val metersPerPixel = MercatorProjection.calculateGroundResolution(pose.lat, mapSize)
            val ahead = destination(GeoPoint(pose.lat, pose.lon), heading, h * LOOK_AHEAD * metersPerPixel)
            position.setCenter(LatLong(ahead.lat, ahead.lon))
        } else {
            position.setCenter(LatLong(pose.lat, pose.lon))
        }
    }

    /** The scale bar is in the bottom corner away from the panel. */
    fun setScaleBarLeft(left: Boolean) {
        view.mapScaleBar.scaleBarPosition = if (left) ScaleBarPosition.BOTTOM_LEFT else ScaleBarPosition.BOTTOM_RIGHT
        view.postInvalidate()
    }

    fun setGpsState(accuracyM: Double?, lost: Boolean) = positionLayer.setGpsState(accuracyM, lost)

    fun resetRotation() = rotateTo(0f)

    /** Rotates the map around the screen center (degrees, clockwise; -heading = heading points up). North up while the overview shows. */
    fun rotateTo(degrees: Float) {
        val d = if (overviewShowing) 0f else degrees
        if (view.width > 0) view.rotate(Rotation(d, view.width / 2f, view.height / 2f))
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
        view.setZoomLevel(zoom)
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

    /** Map files (and the overview) are closed by the caller (MapStorage.OpenMaps). */
    fun destroy() {
        hills?.interruptAndDestroy()
        view.destroyAll()
    }
}
