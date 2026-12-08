package app.ivan.map

import android.content.Context
import org.mapsforge.core.model.BoundingBox
import org.mapsforge.core.model.LatLong
import org.mapsforge.core.util.LatLongUtils
import org.mapsforge.map.android.graphics.AndroidGraphicFactory
import org.mapsforge.map.android.util.AndroidUtil
import org.mapsforge.map.android.view.MapView
import org.mapsforge.map.datastore.MapDataStore
import org.mapsforge.map.layer.renderer.TileRendererLayer
import org.mapsforge.map.rendertheme.XmlRenderTheme

/**
 * Small second map (like DMD2's "Second Map"): north-up overview of the whole active track with the
 * own position. Separate map files and tile cache; labels rendered into tiles (no rotation needed).
 */
class OverviewMap(context: Context, stores: List<MapDataStore>, theme: XmlRenderTheme) {

    val view: MapView = MapView(context).apply {
        isClickable = false
        mapScaleBar.isVisible = false
        setBuiltInZoomControls(false)
        model.mapViewPosition.zoomLevelMin = 4
        model.mapViewPosition.zoomLevelMax = 14
    }
    private val dataStore = OverlapAwareDataStore()
    val tracks = TracksLayer(context.resources.displayMetrics.density * 0.8f)
    private val position = PositionLayer()
    private var fitted: BoundingBox? = null

    init {
        stores.forEach { dataStore.addMapDataStore(it, false, false) }
        val cache = AndroidUtil.createTileCache(context, "overviewcache", view.model.displayModel.tileSize, 1f, view.model.frameBufferModel.overdrawFactor)
        val tiles = TileRendererLayer(cache, dataStore, view.model.mapViewPosition, false, true, false, AndroidGraphicFactory.INSTANCE)
        tiles.setXmlRenderTheme(theme)
        view.layerManager.layers.apply { add(tiles); add(tracks); add(position) }
    }

    /** Fits the active track (or keeps the position centered at zoom 11 without a track). */
    fun update(lat: Double, lon: Double, heading: Double?, trackBox: BoundingBox?) {
        position.update(lat, lon, heading)
        val dim = view.dimension ?: return
        if (trackBox != null) {
            if (trackBox != fitted) {
                val zoom = LatLongUtils.zoomForBounds(dim, trackBox, view.model.displayModel.tileSize).coerceIn(4, 13)
                view.setCenter(trackBox.centerPoint); view.setZoomLevel(zoom.toByte())
                fitted = trackBox
            }
        } else {
            fitted = null
            view.setCenter(LatLong(lat, lon)); view.setZoomLevel(11)
        }
    }

    fun destroy() {
        view.destroyAll()
    }
}
