package app.ivan.map

import app.ivan.testing.FakeStore
import app.ivan.testing.poi
import app.ivan.testing.tags
import app.ivan.testing.way
import org.mapsforge.core.model.BoundingBox
import org.mapsforge.core.model.Tag
import org.mapsforge.core.model.Tile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DataStoresTest {
    private val slovenia = BoundingBox(45.4, 13.4, 46.9, 16.6)
    private fun tileAt(lat: Double, lon: Double, z: Byte = 14): Tile {
        val n = 1 shl z.toInt()
        val x = ((lon + 180) / 360 * n).toInt()
        val r = Math.toRadians(lat)
        val y = ((1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * n).toInt()
        return Tile(x, y, z, 256)
    }

    @Test
    fun `hidden POIs go, others and the area itself stay`() {
        val inner = FakeStore(slovenia,
            pois = { mutableListOf(poi(46.0, 14.5, "amenity" to "fuel"), poi(46.0, 14.5, "tourism" to "camp_site"), poi(46.0, 14.5, "barrier" to "gate"), poi(46.0, 14.5, "place" to "village")) },
            ways = { mutableListOf(way(listOf(46.0 to 14.5, 46.001 to 14.5), "building" to "hotel", "amenity" to "restaurant"), way(listOf(46.0 to 14.5, 46.001 to 14.5), "highway" to "track")) },
        )
        val r = PoiHidingDataStore(inner).readMapData(tileAt(46.0, 14.5))!!
        assertEquals(listOf("gate", "village"), r.pois.map { it.tags.single().value })
        assertEquals(listOf(Tag("building", "yes")), r.ways[0].tags)
        assertEquals(tags("highway" to "track"), r.ways[1].tags)
        assertTrue(PoiHidingDataStore.hidden(Tag("emergency", "defibrillator")))
        assertFalse(PoiHidingDataStore.hidden(Tag("emergency", "no")))
        assertFalse(PoiHidingDataStore.hidden(Tag("highway", "track")))
        PoiHidingDataStore(inner).close()
        assertFalse(inner.closed, "the inner store belongs to the map")
    }

    @Test
    fun `overlapping maps are de-duplicated, single ones not`() {
        val station = { mutableListOf(poi(46.05, 14.5, "amenity" to "fuel")) }
        val balkan = FakeStore(BoundingBox(40.0, 13.0, 47.0, 23.0), pois = station)
        val sloveniaStore = FakeStore(slovenia, pois = station)
        val greece = FakeStore(BoundingBox(34.0, 19.0, 41.5, 29.0), pois = { mutableListOf(poi(38.0, 23.7, "amenity" to "fuel")) })
        val all = OverlapAwareDataStore().apply { listOf(balkan, sloveniaStore, greece).forEach { addMapDataStore(it, false, false) } }
        assertEquals(1, all.readMapData(tileAt(46.05, 14.5))!!.pois.size, "Slovenia is in both – once")
        assertEquals(1, all.readMapData(tileAt(38.0, 23.7))!!.pois.size)
        assertEquals(1, all.readPoiData(tileAt(46.05, 14.5))!!.pois.size)
    }

    @Test
    fun `the hiding store filters every kind of read and passes the rest through`() {
        val inner = FakeStore(slovenia,
            pois = { mutableListOf(poi(46.0, 14.5, "healthcare" to "doctor"), poi(46.0, 14.5, "leisure" to "firepit"), poi(46.0, 14.5, "leisure" to "park"),
                poi(46.0, 14.5, "tourism" to "alpine_hut"), poi(46.0, 14.5, "tourism" to "viewpoint")) },
            ways = { mutableListOf(way(listOf(46.0 to 14.5, 46.001 to 14.5), "highway" to "track")) })
        val s = PoiHidingDataStore(inner)
        val t = tileAt(46.0, 14.5); val t2 = Tile(t.tileX + 1, t.tileY + 1, t.zoomLevel, t.tileSize)
        val kept = listOf("park", "viewpoint")
        // (The fake hands out everything for each tile: an area of 2 × 2 tiles has it four times)
        for (r in listOf(s.readMapData(t), s.readMapData(t, t2), s.readPoiData(t), s.readPoiData(t, t2), s.readNamedItems(t), s.readNamedItems(t, t2)))
            assertEquals(kept, r!!.pois.map { it.tags.single().value }.distinct())
        assertEquals(slovenia, s.boundingBox()); assertEquals(inner.startPosition(), s.startPosition()); assertEquals(inner.startZoomLevel(), s.startZoomLevel())
        assertEquals(0L, s.getDataTimestamp(t)); assertTrue(s.supportsTile(t)); assertFalse(s.supportsFullArea(slovenia, 14))
        assertEquals(inner.supportsFullTile(t), s.supportsFullTile(t)); assertTrue(s.supportsArea(slovenia, 14))
        assertFalse(s.supportsTile(tileAt(10.0, 10.0)))
        // A store with nothing for a tile
        assertEquals(null, PoiHidingDataStore(NullStore(slovenia)).readMapData(t))
    }

    /** A store that has nothing (null results) – the reader does this for tiles outside the map. */
    private class NullStore(box: BoundingBox) : org.mapsforge.map.datastore.MapDataStore() {
        private val b = box
        override fun readMapData(tile: Tile): org.mapsforge.map.datastore.MapReadResult? = null
        override fun readPoiData(tile: Tile): org.mapsforge.map.datastore.MapReadResult? = null
        override fun readNamedItems(tile: Tile): org.mapsforge.map.datastore.MapReadResult? = null
        override fun boundingBox() = b
        override fun close() = Unit
        override fun getDataTimestamp(tile: Tile) = 0L
        override fun startPosition() = null
        override fun startZoomLevel() = null
        override fun supportsTile(tile: Tile) = false
        override fun supportsFullTile(tile: Tile) = false
        override fun supportsArea(boundingBox: BoundingBox, zoomLevel: Byte) = false
        override fun supportsFullArea(boundingBox: BoundingBox, zoomLevel: Byte) = false
    }

    @Test
    fun `area reads and named items are de-duplicated where maps overlap too`() {
        val station = { mutableListOf(poi(46.05, 14.5, "amenity" to "fuel", "name" to "Petrol")) }
        val balkan = FakeStore(BoundingBox(40.0, 13.0, 47.0, 23.0), pois = station)
        val sloveniaStore = FakeStore(slovenia, pois = station)
        val greece = FakeStore(BoundingBox(34.0, 19.0, 41.5, 29.0), pois = { mutableListOf(poi(38.0, 23.7, "amenity" to "fuel")) })
        val all = OverlapAwareDataStore().apply { listOf(balkan, sloveniaStore, greece).forEach { addMapDataStore(it, false, false) } }
        val t = tileAt(46.05, 14.5); val t2 = Tile(t.tileX + 1, t.tileY + 1, t.zoomLevel, t.tileSize)
        assertEquals(1, all.readMapData(t, t2)!!.pois.size)
        assertEquals(1, all.readPoiData(t, t2)!!.pois.size)
        assertEquals(1, all.readNamedItems(t)!!.pois.size)
        assertEquals(1, all.readNamedItems(t, t2)!!.pois.size)
        val g = tileAt(38.0, 23.7); val g2 = Tile(g.tileX + 1, g.tileY + 1, g.zoomLevel, g.tileSize)
        // Greece is in one map only: read as it is, without the de-duplication pass (the fake has it in all 4 tiles)
        assertEquals(1, all.readNamedItems(g)!!.pois.size)
        for (r in listOf(all.readMapData(g, g2), all.readPoiData(g, g2), all.readNamedItems(g, g2))) assertEquals(4, r!!.pois.size)
    }
}
