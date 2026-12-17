package app.ivan.testing

import org.mapsforge.core.model.BoundingBox
import org.mapsforge.core.model.LatLong
import org.mapsforge.core.model.Tag
import org.mapsforge.core.model.Tile
import org.mapsforge.map.datastore.MapDataStore
import org.mapsforge.map.datastore.MapReadResult
import org.mapsforge.map.datastore.PointOfInterest
import org.mapsforge.map.datastore.Way

/** A map in memory: everything inside [box], handed out for every tile it touches (fresh lists each time, like the reader). */
class FakeStore(
    val box: BoundingBox,
    private val pois: () -> List<PointOfInterest> = { emptyList() },
    private val ways: () -> List<Way> = { emptyList() },
    /** Tiles whose reading throws (a damaged map). */
    private val broken: (Tile) -> Boolean = { false },
) : MapDataStore() {
    val tilesRead = mutableListOf<Tile>()
    var closed = false

    override fun readMapData(tile: Tile): MapReadResult = MapReadResult().also { r ->
        tilesRead += tile
        if (broken(tile)) error("broken tile $tile")
        if (supportsTile(tile)) { r.pois.addAll(pois()); r.ways.addAll(ways()) }
    }
    override fun readPoiData(tile: Tile): MapReadResult = MapReadResult().also { if (supportsTile(tile)) it.pois.addAll(pois()) }
    override fun readNamedItems(tile: Tile): MapReadResult = readMapData(tile)
    override fun boundingBox() = box
    override fun close() { closed = true }
    override fun getDataTimestamp(tile: Tile) = 0L
    override fun startPosition(): LatLong = box.centerPoint
    override fun startZoomLevel(): Byte = 12
    override fun supportsTile(tile: Tile) = tile.boundingBox.intersects(box)
    override fun supportsFullTile(tile: Tile) = box.contains(tile.boundingBox.minLatitude, tile.boundingBox.minLongitude) &&
        box.contains(tile.boundingBox.maxLatitude, tile.boundingBox.maxLongitude)
    override fun supportsArea(boundingBox: BoundingBox, zoomLevel: Byte) = boundingBox.intersects(box)
    override fun supportsFullArea(boundingBox: BoundingBox, zoomLevel: Byte) = false
}

fun tags(vararg kv: Pair<String, String>) = kv.map { Tag(it.first, it.second) }.toMutableList()
fun poi(lat: Double, lon: Double, vararg kv: Pair<String, String>) = PointOfInterest(0, tags(*kv), LatLong(lat, lon))
fun way(points: List<Pair<Double, Double>>, vararg kv: Pair<String, String>) =
    Way(0, tags(*kv), arrayOf(points.map { LatLong(it.first, it.second) }.toTypedArray()), null)
