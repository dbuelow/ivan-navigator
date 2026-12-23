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
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.mapsforge.map.reader.MapFile
import java.io.File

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
    fun `a track spanning more tiles than the limit is rejected`() {
        val world = app.ivan.core.gpx.Track("world", listOf(app.ivan.core.gpx.TrackPoint(0.0, -170.0), app.ivan.core.gpx.TrackPoint(0.0, 170.0)))
        assertFailsWith<IllegalArgumentException> { TrackDataLoader.tilesAlong(world) }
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

    @org.junit.jupiter.api.io.TempDir lateinit var tmp: java.io.File

    @Test
    fun `without heights in the GPX they come from the elevation tiles, no tile means no profile`() {
        val flat = straightTrack(n = 21, stepM = 100.0)
        val dem = app.ivan.testing.writeHgt(java.io.File(tmp, "dem"), 46, 14) { r, _ -> if (r > 100) 800 else -32768 }
        val data = TrackDataLoader.load(flat, FakeStore(BoundingBox(45.9, 13.9, 46.2, 14.1)), org.mapsforge.map.layer.hills.DemFolderFS(dem.parentFile))
        val e = assertNotNull(data.elevation, "from the DEM")
        assertEquals(800.0, e.elevationAt(500.0), 1.0)
        // No tile for this area: no profile, no crash
        val far = straightTrack(n = 5).let { t -> app.ivan.core.gpx.Track(t.name, t.points.map { it.copy(lat = it.lat + 3) }) }
        assertNull(TrackDataLoader.load(far, FakeStore(BoundingBox(0.0, 0.0, 1.0, 1.0)), org.mapsforge.map.layer.hills.DemFolderFS(dem.parentFile)).elevation)
    }

    @Test
    fun `an unreadable tile is skipped, a fuel area without points is ignored`() {
        var reads = 0
        val store = FakeStore(BoundingBox(45.9, 13.9, 46.2, 14.1),
            pois = { listOf(poi(46.005, 14.0, "amenity" to "fuel", "name" to "Petrol")) },
            ways = { listOf(org.mapsforge.map.datastore.Way(0, app.ivan.testing.tags("amenity" to "fuel"), arrayOf(arrayOf()), null)) },
            broken = { reads++ % 2 == 0 })
        val data = TrackDataLoader.load(track, store, null)
        assertEquals(listOf("Petrol"), data.fuel.map { it.name })
        assertTrue(reads > 2)
    }

    @Test
    fun `the share of the track on the opened maps - all, none, the part inside`() {
        // 2 km north from 46.0; a map ending at 46.009 covers about half of it (tiles of ~1.7 km at zoom 14)
        assertEquals(1.0, TrackDataLoader.load(track, FakeStore(BoundingBox(45.9, 13.9, 46.2, 14.1)), null).mapShare)
        assertEquals(0.0, TrackDataLoader.load(track, FakeStore(BoundingBox(50.0, 5.0, 51.0, 6.0)), null).mapShare)
        // Decided per zoom-14 tile (~1.7 km here): the tile where the map ends counts as covered
        val half = TrackDataLoader.mapShare(track) { lat, _ -> lat < 46.009 }
        assertTrue(half in 0.4..0.8, "$half")
        val oneTile = straightTrack(n = 2, stepM = 10.0)
        assertEquals(1.0, TrackDataLoader.mapShare(oneTile) { _, _ -> true })
    }

    @Test
    fun `the data of the last track is kept for the same track content and sources (review 20, B1)`() {
        TrackDataCache.clear()
        val store = FakeStore(BoundingBox(45.9, 13.9, 46.2, 14.1), pois = { listOf(poi(46.005, 14.001, "amenity" to "fuel")) })
        val sources = TrackDataCache.sourcesKey(listOf(store), "dem")
        assertNull(TrackDataCache.get(track, sources))
        val data = TrackDataLoader.load(track, store, null)
        TrackDataCache.put(data, sources)
        assertSame(data, TrackDataCache.get(track, sources))

        // The file read again after a recreated screen: an equal track, another object – its data, given for it
        val again = app.ivan.core.gpx.Track(track.name, track.points.toList())
        val kept = assertNotNull(TrackDataCache.get(again, sources))
        assertSame(again, kept.track)
        assertSame(data.fuel, kept.fuel); assertSame(data.surface, kept.surface); assertSame(data.elevation, kept.elevation)
        assertEquals(data.mapShare, kept.mapShare)

        // Other sources or another track: read again
        assertNull(TrackDataCache.get(track, TrackDataCache.sourcesKey(listOf(store), "other dem")))
        assertNull(TrackDataCache.get(track, TrackDataCache.sourcesKey(listOf(FakeStore(BoundingBox(45.9, 13.9, 46.2, 14.1))), "dem")), "a store without a header never matches another")
        assertNull(TrackDataCache.get(straightTrack(n = 22), sources))
        TrackDataCache.clear()
        assertNull(TrackDataCache.get(track, sources))
    }

    @Test
    fun `a map file is known by its header, not by the object`() {
        val file = File(System.getProperty("ivan.testdata") ?: "testdata", "maps").listFiles { f -> f.name.endsWith(".map") }?.minByOrNull { it.length() }
        assumeTrue(file != null, "no map in testdata/maps")
        val a = MapFile(file, null); val b = MapFile(file, null)
        try {
            assertEquals(TrackDataCache.sourcesKey(listOf(a), ""), TrackDataCache.sourcesKey(listOf(b), ""))
            assertTrue(TrackDataCache.sourcesKey(listOf(a), "").startsWith("${file!!.length()}/"))
        } finally { a.close(); b.close() }
    }
}
