package app.ivan.map

import android.util.Log
import org.mapsforge.core.model.BoundingBox
import org.mapsforge.core.model.LatLong
import org.mapsforge.core.model.Tag
import org.mapsforge.core.model.Tile
import org.mapsforge.map.datastore.MapDataStore
import org.mapsforge.map.datastore.MapReadResult

/**
 * Option "Hide POI symbols": the map is rendered from this wrapper, which drops point POIs for
 * accommodation/camping, food, water/toilets/shelters, emergency, fuel/parking and other services
 * (and strips those tags from areas and buildings, which carry the same symbols). Done on the data, not via theme groups: Elevate's
 * "car" group also holds the road numbers. Place and landscape names, barriers, access markings and
 * everything Ivan reads along the track (fuel stations for the nav panel) are not affected – that
 * reads the unfiltered store.
 */
class PoiHidingDataStore(private val inner: MapDataStore) : MapDataStore() {

    private fun filter(r: MapReadResult?): MapReadResult? {
        if (r == null) return null
        // The reader hands out fresh mutable lists per request
        runCatching {
            r.pois.removeAll { poi -> poi.tags.any(::hidden) }
            for (w in r.ways) {
                if (w.tags.any(::hiddenOnArea)) w.tags.removeAll(::hiddenOnArea)
                // building=hotel draws a bed symbol – keep it as a plain building
                val i = w.tags.indexOfFirst { it.key == "building" && it.value == "hotel" }
                if (i >= 0) w.tags[i] = PLAIN_BUILDING
            }
        }.onFailure { Log.w(TAG, "POI filter failed, showing unfiltered tile", it) }
        return r
    }

    override fun readMapData(tile: Tile) = filter(inner.readMapData(tile))
    override fun readMapData(upperLeft: Tile, lowerRight: Tile) = filter(inner.readMapData(upperLeft, lowerRight))
    override fun readPoiData(tile: Tile) = filter(inner.readPoiData(tile))
    override fun readPoiData(upperLeft: Tile, lowerRight: Tile) = filter(inner.readPoiData(upperLeft, lowerRight))
    override fun readNamedItems(tile: Tile) = filter(inner.readNamedItems(tile))
    override fun readNamedItems(upperLeft: Tile, lowerRight: Tile) = filter(inner.readNamedItems(upperLeft, lowerRight))

    override fun boundingBox(): BoundingBox = inner.boundingBox()
    override fun close() = Unit // the inner store belongs to IvanMap
    override fun getDataTimestamp(tile: Tile) = inner.getDataTimestamp(tile)
    override fun startPosition(): LatLong? = inner.startPosition()
    override fun startZoomLevel(): Byte? = inner.startZoomLevel()
    override fun supportsTile(tile: Tile) = inner.supportsTile(tile)
    override fun supportsFullTile(tile: Tile) = inner.supportsFullTile(tile)
    override fun supportsArea(boundingBox: BoundingBox, zoomLevel: Byte) = inner.supportsArea(boundingBox, zoomLevel)
    override fun supportsFullArea(boundingBox: BoundingBox, zoomLevel: Byte) = inner.supportsFullArea(boundingBox, zoomLevel)

    companion object {
        private const val TAG = "PoiHiding"
        private val PLAIN_BUILDING = Tag("building", "yes")
        private val AMENITY = setOf(
            // fuel + parking
            "fuel", "parking", "parking_space", "parking_entrance", "motorcycle_parking", "charging_station", "car_wash",
            // food
            "restaurant", "cafe", "fast_food", "biergarten", "pub", "bar", "food_court", "ice_cream",
            // water, toilets, shelters
            "drinking_water", "water_point", "toilets", "shelter", "bench", "bbq", "waste_basket", "shower",
            // emergency
            "hospital", "clinic", "doctors", "dentist", "pharmacy", "police", "fire_station", "emergency_phone",
            "telephone", "ranger_station", "mountain_rescue",
            // other services
            "bank", "atm", "post_office", "post_box", "recycling", "waste_disposal", "vending_machine", "bicycle_parking",
        )
        private val TOURISM = setOf(
            "alpine_hut", "wilderness_hut", "camp_site", "caravan_site", "camp_pitch", "hotel", "motel", "guest_house",
            "hostel", "chalet", "apartment", "picnic_site", "information",
        )

        /** True for a tag that makes a point a hidden POI. */
        fun hidden(t: Tag): Boolean = when (t.key) {
            "amenity" -> t.value in AMENITY
            "tourism" -> t.value in TOURISM
            "emergency", "healthcare" -> t.value != "no"
            "leisure" -> t.value == "playground" || t.value == "picnic_table" || t.value == "firepit"
            else -> false
        }

        /**
         * The same POIs mapped as areas or buildings (restaurant in a building, parking lot, camp site):
         * only the POI tag goes, the building/area itself stays.
         */
        private fun hiddenOnArea(t: Tag): Boolean = hidden(t)
    }
}
