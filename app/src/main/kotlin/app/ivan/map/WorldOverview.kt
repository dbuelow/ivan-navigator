package app.ivan.map

import android.database.sqlite.SQLiteDatabase
import org.mapsforge.core.util.MercatorProjection
import org.mapsforge.map.android.mbtiles.MBTilesFile
import java.io.Closeable
import java.io.File

/**
 * The optional raster world overview (an OpenAndroMaps MBTiles file in the maps folder). Far out it is shown instead
 * of the vector maps, which are slow there (every tile reads from many large map files).
 */
class WorldOverview private constructor(
    val file: File,
    /** Read by Mapsforge's MBTiles layer. */
    val tiles: MBTilesFile,
    /** An own read-only handle for the coverage lookups (MBTilesFile doesn't offer one). */
    private val db: SQLiteDatabase,
    val minZoom: Int,
    val maxZoom: Int,
) : Closeable {

    /** Whether the file holds the tile at [zoom] that contains the point (files with a detailed part cover only a region). */
    fun hasTile(lat: Double, lon: Double, zoom: Int): Boolean {
        if (zoom !in minZoom..maxZoom) return false
        val z = zoom.toByte()
        val x = MercatorProjection.longitudeToTileX(lon, z)
        val y = MercatorProjection.latitudeToTileY(lat, z)
        val row = (1 shl zoom) - 1 - y // MBTiles count rows from the south (TMS)
        return db.rawQuery(
            "SELECT 1 FROM tiles WHERE zoom_level = ? AND tile_column = ? AND tile_row = ? LIMIT 1",
            arrayOf(zoom.toString(), x.toString(), row.toString()),
        ).use { it.moveToFirst() }
    }

    override fun close() {
        runCatching { tiles.close() }
        runCatching { db.close() }
    }

    companion object {
        const val EXTENSION = ".mbtiles"

        /** Opens the file; fails if it isn't a readable MBTiles raster map with a zoom range. */
        fun open(file: File): WorldOverview {
            val tiles = MBTilesFile(file)
            try {
                val max = requireNotNull(tiles.zoomLevelMax) { "no zoom levels in ${file.name}" }
                val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
                return WorldOverview(file, tiles, db, tiles.zoomLevelMin, max)
            } catch (e: Exception) {
                runCatching { tiles.close() }
                throw e
            }
        }

        /** The check after a download: opens the file once. */
        fun verify(file: File) = open(file).close()
    }
}

/** Farthest zoom out: 5 with vector maps only (far too slow further out); with an overview its own minimum, not below 1. */
fun minZoomFor(overviewMinZoom: Int?): Int = if (overviewMinZoom == null) 5 else overviewMinZoom.coerceIn(1, 5)

/**
 * The overview replaces the vector maps at this zoom: the file goes that far ([maxZoom]) and has a tile at the view
 * center ([hasTileAtCenter] – asked only when needed, it reads the file).
 */
fun overviewShows(zoom: Int, maxZoom: Int?, hasTileAtCenter: () -> Boolean): Boolean =
    maxZoom != null && zoom <= maxZoom && hasTileAtCenter()
