package app.ivan.map

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import app.ivan.download.Downloader
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A tiny MBTiles file like the OpenAndroMaps overviews: the whole world at zoom 1–[worldTo], one region tile further
 * in up to [maxZoom] (rows from the south, TMS). [format] as in the metadata (the OAM files say png for JPEG tiles).
 */
fun writeTinyOverview(file: File, worldTo: Int = 2, maxZoom: Int = 4, format: String? = "png"): File {
    SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
        db.execSQL("CREATE TABLE tiles (zoom_level integer, tile_column integer, tile_row integer, tile_data blob)")
        db.execSQL("CREATE UNIQUE INDEX tiles_idx on tiles (zoom_level, tile_column, tile_row)")
        db.execSQL("CREATE TABLE metadata (name text, value text)")
        if (format != null) db.execSQL("INSERT INTO metadata VALUES ('format', ?)", arrayOf(format))
        db.execSQL("INSERT INTO metadata VALUES ('minzoom', '1')")
        db.execSQL("INSERT INTO metadata VALUES ('maxzoom', ?)", arrayOf(maxZoom.toString()))
        val blob = byteArrayOf(1, 2, 3)
        for (z in 1..worldTo) for (x in 0 until (1 shl z)) for (y in 0 until (1 shl z)) {
            db.execSQL("INSERT INTO tiles VALUES (?, ?, ?, ?)", arrayOf<Any>(z, x, y, blob))
        }
        // Further in: only the tile around Ljubljana (46.05 N, 14.5 E) – a region part like "Europe 8–12"
        for (z in worldTo + 1..maxZoom) {
            val x = org.mapsforge.core.util.MercatorProjection.longitudeToTileX(14.5, z.toByte())
            val y = org.mapsforge.core.util.MercatorProjection.latitudeToTileY(46.05, z.toByte())
            db.execSQL("INSERT INTO tiles VALUES (?, ?, ?, ?)", arrayOf<Any>(z, x, (1 shl z) - 1 - y, blob))
        }
    }
    return file
}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class WorldOverviewTest {
    @get:Rule val tmp = TemporaryFolder()
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun `an overview reports its zooms and which tiles it has`() {
        WorldOverview.open(writeTinyOverview(File(tmp.root, "w.mbtiles"))).use { o ->
            assertEquals(1, o.minZoom); assertEquals(4, o.maxZoom)
            assertTrue(o.hasTile(-40.0, -120.0, 2), "the whole world at low zoom")
            assertTrue(o.hasTile(46.05, 14.5, 4), "the region further in")
            assertFalse(o.hasTile(40.0, -100.0, 4), "outside the region")
            assertFalse(o.hasTile(46.05, 14.5, 5), "beyond the file")
        }
    }

    @Test
    fun `a file that isn't an MBTiles raster map is refused`() {
        assertFailsWith<Exception> { WorldOverview.verify(writeTinyOverview(File(tmp.root, "x.mbtiles"), format = null)) }
        assertFailsWith<Exception> { WorldOverview.verify(writeTinyOverview(File(tmp.root, "y.mbtiles"), format = "pbf")) }
        assertFailsWith<Exception> { WorldOverview.verify(File(tmp.root, "z.mbtiles").apply { writeText("no database") }) }
        WorldOverview.verify(writeTinyOverview(File(tmp.root, "ok.mbtiles")))
    }

    @Test
    fun `a downloaded overview is checked before it is installed`() {
        val maps = tmp.newFolder("maps")
        val d = Downloader(freeBytes = { Long.MAX_VALUE })
        val good = writeTinyOverview(File(tmp.root, "good.part"))
        assertEquals("EP.mbtiles", d.installFile(good, maps, "EP.mbtiles") { WorldOverview.verify(it) })
        val bad = File(tmp.root, "bad.part").apply { writeText("broken") }
        assertFailsWith<IOException> { d.installFile(bad, maps, "Bad.mbtiles") { WorldOverview.verify(it) } }
        assertEquals(listOf("EP.mbtiles"), maps.list()!!.toList())
    }

    @Test
    fun `the overview going furthest in is used, the others are listed and can be removed`() {
        val s = MapStorage(app)
        writeTinyOverview(File(s.mapsDir, "OAM-World-1-8-J80.mbtiles"), maxZoom = 3)
        writeTinyOverview(File(s.mapsDir, "OAM-W1-7-EP8-12-J80.mbtiles"), maxZoom = 5)
        File(s.mapsDir, "broken.mbtiles").writeText("x")
        val list = s.overviews()
        assertEquals(listOf("OAM-W1-7-EP8-12-J80.mbtiles", "OAM-World-1-8-J80.mbtiles"), list.map { it.name })
        assertEquals(5, list.first().maxZoom)
        assertTrue(s.entries().isEmpty(), "overviews are no maps: the welcome screen stays")
        s.openAll().use { m ->
            assertTrue(m.stores.isEmpty())
            assertEquals(5, assertNotNull(m.overview).maxZoom)
        }
        s.removeOverview(list.first())
        assertEquals(listOf("OAM-World-1-8-J80.mbtiles"), s.overviews().map { it.name })
        s.removeOverview(s.overviews().single())
        s.openAll().use { assertNull(it.overview) }
    }

    @Test
    fun `the overview shows up to its zoom, where it has the tile at the center`() {
        var asked = 0
        assertTrue(overviewShows(8, 8) { asked++; true })
        assertFalse(overviewShows(9, 8) { asked++; true })
        assertFalse(overviewShows(5, null) { asked++; true })
        assertFalse(overviewShows(7, 8) { asked++; false }, "a region file outside its region: the vector maps")
        assertEquals(2, asked, "the file is asked only when the zoom fits")
    }

    @Test
    fun `with an overview the map zooms out as far as the file goes`() {
        assertEquals(5, minZoomFor(null))
        assertEquals(2, minZoomFor(1), "zoom 1 shows less than the screen can hold")
        assertEquals(2, minZoomFor(2))
        assertEquals(3, minZoomFor(3))
        assertEquals(5, minZoomFor(8), "a file starting further in: the vector maps keep their limit")
    }
}
