package app.ivan.data

import android.util.Log
import app.ivan.core.gpx.Track
import app.ivan.core.nav.ElevationProfile
import app.ivan.core.nav.FuelStation
import app.ivan.core.nav.MapNode
import app.ivan.core.nav.MapWay
import app.ivan.core.nav.TrackSurface
import app.ivan.core.nav.simplifyIndices
import app.ivan.core.ridelog.RideLogFormat
import org.mapsforge.core.model.Tile
import org.mapsforge.core.util.MercatorProjection
import org.mapsforge.map.layer.hills.DemFolder
import org.mapsforge.map.datastore.MapDataStore
import org.mapsforge.map.reader.MapFile
import org.mapsforge.map.elevation.ElevationAPI
import kotlin.math.cos
import kotlin.math.floor

/**
 * Map- and terrain-derived data for one track (computed in the background, direction independent).
 * [mapShare]: share of the track's length (0–1) that lies on the opened maps – without a map there are no fuel
 * stations, surfaces or obstacles to find.
 */
class TrackData(
    val track: Track, val fuel: List<FuelStation>, val surface: TrackSurface?, val elevation: ElevationProfile?,
    val mapShare: Double = 1.0,
)

/**
 * The data of the last track loaded, kept for the process: a map reload or a recreated screen (font size, dark mode)
 * reads the track again as a new object, and loading it again would take seconds. Same track content
 * ([RideLogFormat.fingerprint]) and same [sources] (maps and terrain, see [sourcesKey]): same result.
 */
object TrackDataCache {
    private var key: String? = null
    private var data: TrackData? = null

    /** The kept data for [track], given as data of this track object; null if not kept. */
    @Synchronized
    fun get(track: Track, sources: String): TrackData? {
        val d = data?.takeIf { key == keyOf(track, sources) } ?: return null
        return if (d.track === track) d else TrackData(track, d.fuel, d.surface, d.elevation, d.mapShare)
    }

    @Synchronized
    fun put(data: TrackData, sources: String) { key = keyOf(data.track, sources); this.data = data }

    @Synchronized
    fun clear() { key = null; data = null }

    private fun keyOf(track: Track, sources: String) = "${RideLogFormat.fingerprint(track)}|$sources"

    /**
     * What the data along a track is read from: the opened maps (by their header – size, date, area; a store
     * without one never matches another) and the terrain folder.
     */
    fun sourcesKey(stores: List<MapDataStore>, terrain: String): String = stores.joinToString(";", postfix = "|$terrain") { s ->
        (s as? MapFile)?.mapFileInfo?.let { "${it.fileSize}/${it.mapDate}/${it.boundingBox}" } ?: "store@${System.identityHashCode(s)}"
    }
}

/**
 * Reads what the offline map knows about the surroundings of a track: fuel stations, the ways the
 * track runs on (surface) and gates/barriers/fords. Elevation comes from the GPX file or, if missing,
 * from the elevation data folder (DEM, *.hgt).
 */
object TrackDataLoader {
    private const val TAG = "TrackDataLoader"
    private const val TILE_ZOOM: Byte = 14 // ≈ 2.4 km tiles at 45°
    private const val TILE_SIZE = 256

    /** Tags the surface/obstacle analysis needs – everything else is dropped to keep memory low. */
    private val WAY_TAGS = setOf("highway", "surface", "tracktype", "ford")

    /**
     * Reads the corridor along [track]. [ensureActive] is called per tile so a cancelled load (the rider
     * switched tracks) stops early instead of running to the end in parallel with the next one.
     */
    fun load(track: Track, store: MapDataStore, dem: DemFolder?, ensureActive: () -> Unit = {}): TrackData {
        val t0 = System.currentTimeMillis()
        val ways = ArrayList<MapWay>()
        val nodes = ArrayList<MapNode>()
        val fuel = ArrayList<FuelStation>()
        val seenFuel = HashSet<Long>()
        fun addFuel(lat: Double, lon: Double, name: String?) {
            // ~100 m grid key: the same station from neighbouring tiles / as point and area counts once
            val key = (lat * 1e3).toLong() * 1_000_003L + (lon * 1e3).toLong()
            if (seenFuel.add(key)) fuel += FuelStation(lat, lon, name)
        }
        for (tile in tilesAlong(track)) {
            ensureActive()
            val result = runCatching { store.readMapData(tile) }.getOrNull() ?: continue
            for (p in result.pois) {
                val tags = p.tags.associate { it.key to it.value }
                if (tags["amenity"] == "fuel") {
                    addFuel(p.position.latitude, p.position.longitude, tags["name"])
                } else if (tags.containsKey("barrier") || tags.containsKey("ford")) {
                    nodes += MapNode(p.position.latitude, p.position.longitude, tags)
                }
            }
            for (w in result.ways) {
                // Fuel stations are often mapped as areas, not points
                if (w.tags.any { it.key == "amenity" && it.value == "fuel" }) {
                    w.latLongs.firstOrNull()?.takeIf { it.isNotEmpty() }?.let { ring ->
                        addFuel(ring.sumOf { it.latitude } / ring.size, ring.sumOf { it.longitude } / ring.size, w.tags.firstOrNull { it.key == "name" }?.value)
                    }
                    continue
                }
                if (w.tags.none { it.key == "highway" || it.key == "ford" }) continue
                val tags = w.tags.filter { it.key in WAY_TAGS }.associate { it.key to it.value }
                for (part in w.latLongs) {
                    if (part.size < 2) continue
                    ways += MapWay(DoubleArray(part.size) { part[it].latitude }, DoubleArray(part.size) { part[it].longitude }, tags)
                }
            }
        }
        ensureActive()
        val surface = runCatching { TrackSurface(track, ways, nodes) }.onFailure { Log.w(TAG, "surface failed", it) }.getOrNull()
        val elevation = ElevationProfile.fromGpx(track) ?: dem?.let { demProfile(track, it) }
        Log.i(TAG, "track data: ${fuel.size} fuel, ${ways.size} ways, ${nodes.size} nodes, elevation=${elevation != null} in ${System.currentTimeMillis() - t0} ms")
        val share = mapShare(track) { lat, lon -> store.supportsTile(tileAt(lat, lon)) }
        return TrackData(track, fuel, surface, elevation, share)
    }

    /** Share of the track's length (0–1) where [onMap] is true – checked at each point, a segment counts by its start. */
    internal fun mapShare(track: Track, onMap: (lat: Double, lon: Double) -> Boolean): Double {
        val pts = track.points
        var total = 0.0; var covered = 0.0
        // One check per zoom-14 tile in a row, not per point (long tracks have 100 000 points)
        var lastTile = Long.MIN_VALUE; var lastOn = false
        for (i in 0 until pts.size - 1) {
            val a = pts[i]
            val d = track.cumulativeMeters[i + 1] - track.cumulativeMeters[i]
            val key = tileKey(a.lat, a.lon)
            if (key != lastTile) { lastTile = key; lastOn = onMap(a.lat, a.lon) }
            total += d
            if (lastOn) covered += d
        }
        return if (total <= 0.0) (if (onMap(pts[0].lat, pts[0].lon)) 1.0 else 0.0) else covered / total
    }

    private fun tileAt(lat: Double, lon: Double): Tile {
        val k = tileKey(lat, lon)
        return Tile((k ushr 32).toInt(), (k and 0xffffffffL).toInt(), TILE_ZOOM, TILE_SIZE)
    }

    private fun tileKey(lat: Double, lon: Double): Long {
        val mapSize = MercatorProjection.getMapSize(TILE_ZOOM, TILE_SIZE)
        val tx = floor(MercatorProjection.longitudeToPixelX(lon, mapSize) / TILE_SIZE).toLong()
        val ty = floor(MercatorProjection.latitudeToPixelY(lat, mapSize) / TILE_SIZE).toLong()
        return (tx shl 32) or (ty and 0xffffffffL)
    }

    /** Zoom-14 tiles covering a corridor of about ±1 tile around the track. */
    internal fun tilesAlong(track: Track): List<Tile> {
        val idx = simplifyIndices(track.points, 200.0)
        val mapSize = MercatorProjection.getMapSize(TILE_ZOOM, TILE_SIZE)
        val set = LinkedHashSet<Long>()
        fun add(lat: Double, lon: Double) {
            val tx = floor(MercatorProjection.longitudeToPixelX(lon, mapSize) / TILE_SIZE).toLong()
            val ty = floor(MercatorProjection.latitudeToPixelY(lat, mapSize) / TILE_SIZE).toLong()
            for (dx in -1L..1L) for (dy in -1L..1L) set += ((tx + dx) shl 32) or ((ty + dy) and 0xffffffffL)
        }
        // also intermediate points every ~1 km so long simplified segments are covered
        for (j in 0 until idx.size - 1) {
            val a = track.points[idx[j]]; val b = track.points[idx[j + 1]]
            val km = kotlin.math.hypot((b.lat - a.lat) * 111.32, (b.lon - a.lon) * 111.32 * cos(Math.toRadians(a.lat)))
            val steps = km.toInt().coerceAtLeast(1)
            for (s in 0 until steps) add(a.lat + (b.lat - a.lat) * s / steps, a.lon + (b.lon - a.lon) * s / steps)
        }
        track.points.last().let { add(it.lat, it.lon) }
        return set.map { Tile((it ushr 32).toInt(), (it and 0xffffffffL).toInt(), TILE_ZOOM, TILE_SIZE) }
    }

    private fun demProfile(track: Track, folder: DemFolder): ElevationProfile? = runCatching {
        val api = ElevationAPI(folder)
        val e = DoubleArray(track.points.size) { i ->
            val p = track.points[i]
            val v = api.getElevation(p.lat, p.lon)
            if (ElevationAPI.isValid(v)) v else Double.NaN
        }
        ElevationProfile.of(track, e)
    }.onFailure { Log.w(TAG, "DEM elevation failed", it) }.getOrNull()
}
