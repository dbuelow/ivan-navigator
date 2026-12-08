package app.ivan.map

import org.mapsforge.core.model.Tile
import org.mapsforge.map.datastore.MapDataStore
import org.mapsforge.map.datastore.MapReadResult
import org.mapsforge.map.datastore.MultiMapDataStore

/**
 * Several map files as one. Where maps overlap (e.g. "Balkan" contains Slovenia) the data would come
 * twice and be rendered twice – those tiles are de-duplicated. Tiles inside a single map skip the
 * (sorting) de-duplication, which is not free on a weak tablet.
 */
class OverlapAwareDataStore : MultiMapDataStore(DataPolicy.RETURN_ALL) {
    private val stores = ArrayList<MapDataStore>()
    private val deduplicating = MultiMapDataStore(DataPolicy.DEDUPLICATE)

    override fun addMapDataStore(mapDataStore: MapDataStore, useStartZoomLevel: Boolean, useStartPosition: Boolean) {
        super.addMapDataStore(mapDataStore, useStartZoomLevel, useStartPosition)
        deduplicating.addMapDataStore(mapDataStore, false, false)
        stores += mapDataStore
    }

    private fun overlaps(tile: Tile): Boolean = stores.count { it.supportsTile(tile) } > 1
    private fun overlaps(upperLeft: Tile, lowerRight: Tile): Boolean {
        val box = Tile.getBoundingBox(upperLeft, lowerRight)
        return stores.count { it.supportsArea(box, upperLeft.zoomLevel) } > 1
    }

    override fun readMapData(tile: Tile): MapReadResult? =
        if (overlaps(tile)) deduplicating.readMapData(tile) else super.readMapData(tile)

    override fun readMapData(upperLeft: Tile, lowerRight: Tile): MapReadResult? =
        if (overlaps(upperLeft, lowerRight)) deduplicating.readMapData(upperLeft, lowerRight) else super.readMapData(upperLeft, lowerRight)

    override fun readNamedItems(tile: Tile): MapReadResult? =
        if (overlaps(tile)) deduplicating.readNamedItems(tile) else super.readNamedItems(tile)

    override fun readNamedItems(upperLeft: Tile, lowerRight: Tile): MapReadResult? =
        if (overlaps(upperLeft, lowerRight)) deduplicating.readNamedItems(upperLeft, lowerRight) else super.readNamedItems(upperLeft, lowerRight)

    override fun readPoiData(tile: Tile): MapReadResult? =
        if (overlaps(tile)) deduplicating.readPoiData(tile) else super.readPoiData(tile)

    override fun readPoiData(upperLeft: Tile, lowerRight: Tile): MapReadResult? =
        if (overlaps(upperLeft, lowerRight)) deduplicating.readPoiData(upperLeft, lowerRight) else super.readPoiData(upperLeft, lowerRight)
}
