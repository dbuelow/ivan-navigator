package app.ivan.data

import app.ivan.core.nav.SurfaceClass
import app.ivan.testing.FakeStore
import app.ivan.testing.poi
import app.ivan.testing.straightTrack
import app.ivan.testing.way
import org.mapsforge.core.model.BoundingBox
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrackDataLoaderTest {
    // 2 km north from (46, 14)
    private val track = straightTrack(n = 21, stepM = 100.0, ele = { 300.0 + it * 5 })
    private val lat1 = track.points.last().lat

    @Test
    fun `fuel stations count once, also as areas, ways keep only the tags needed`() {
        val store = FakeStore(
            BoundingBox(45.9, 13.9, 46.2, 14.1),
            pois = { listOf(poi(46.005, 14.001, "amenity" to "fuel", "name" to "Petrol"), poi(46.01, 14.0, "barrier" to "gate"), poi(46.0, 14.0, "amenity" to "bench")) },
            ways = {
                listOf(
                    way(listOf(46.0 to 14.0, lat1 to 14.0), "highway" to "track", "tracktype" to "grade3", "name" to "dropped"),
                    way(listOf(46.015 to 14.002, 46.015 to 14.003, 46.016 to 14.003), "amenity" to "fuel", "name" to "OMV"),
                    way(listOf(46.0 to 14.0, 46.001 to 14.0), "building" to "yes"),
                )
            },
        )
        val data = TrackDataLoader.load(track, store, null)
        assertEquals(setOf("Petrol", "OMV"), data.fuel.map { it.name }.toSet(), "same station from many tiles once")
        assertEquals(2, data.fuel.size)
        val s = assertNotNull(data.surface)
        assertTrue(s.summaryKm.getOrDefault(SurfaceClass.UNPAVED, 0.0) + s.summaryKm.getOrDefault(SurfaceClass.GRAVEL, 0.0) > 1.5)
        assertEquals(1, s.obstacles.onTrack.size)
        assertNotNull(data.elevation, "from the GPX")
    }

    @Test
    fun `the corridor covers the track and its neighbours, and a cancel stops the reading`() {
        val tiles = TrackDataLoader.tilesAlong(track)
        assertEquals(tiles.size, tiles.toSet().size)
        assertTrue(tiles.size in 9..20, "${tiles.size} tiles for 2 km")
        val store = FakeStore(BoundingBox(45.9, 13.9, 46.2, 14.1))
        var n = 0
        assertFailsWith<IllegalStateException> { TrackDataLoader.load(track, store, null) { if (++n > 3) error("cancelled") } }
        assertEquals(3, store.tilesRead.size)
        val empty = TrackDataLoader.load(straightTrack(), FakeStore(BoundingBox(0.0, 0.0, 1.0, 1.0)), null)
        assertTrue(empty.fuel.isEmpty()); assertNull(empty.elevation)
    }
}
