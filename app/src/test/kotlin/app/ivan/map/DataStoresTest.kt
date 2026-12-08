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
}
