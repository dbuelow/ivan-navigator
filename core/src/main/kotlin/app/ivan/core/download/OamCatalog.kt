package app.ivan.core.download

import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One downloadable OpenAndroMaps file: a ZIP with the *.map (or overview *.mbtiles) inside, or a bare *.mbtiles. */
data class CatalogMap(
    val group: String,
    /** Region name as shown, e.g. "Slovenia", "Baden-Wuerttemberg". */
    val name: String,
    val url: String,
    val sizeBytes: Long,
    /** Server modification time (UTC epoch ms) – a newer value means an updated map. */
    val modifiedMs: Long,
)

/**
 * The OpenAndroMaps download mirror (GWDG): one folder per continent/country with region ZIPs.
 * The folder pages are plain directory listings, parsed here (no extra index file exists).
 */
object OamCatalog {
    const val BASE_URL = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV5/"
    /** Largest plausible map file in the catalog (10 GB): larger values would overflow the space arithmetic. */
    const val MAX_CATALOG_BYTES = 10_000_000_000L

    /** Folders offered for download (folder name to label), in display order. */
    val GROUPS: List<Pair<String, String>> = listOf(
        "europe" to "Europe",
        "germany" to "Germany (federal states)",
        "africa" to "Africa",
        "asia" to "Asia",
        "russia" to "Russia",
        "china" to "China",
        "oceania" to "Oceania",
        "canada" to "Canada",
        "usa" to "USA",
        "southamerica" to "South America",
    )

    /** Raster world overviews (MBTiles) – a folder of its own on the same mirror, not below mapsV5. */
    const val WORLD = "world"
    const val WORLD_URL = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/world/"

    /**
     * The overview files offered (file to label), in display order. The folder holds more (other continents,
     * sqlitedb/png variants); these cover the world plus Europe in more detail.
     */
    val WORLD_FILES: List<Pair<String, String>> = listOf(
        "OAM-World-1-8-J80.zip" to "World overview · zoom 1–8",
        "OAM-World-1-9-J80.zip" to "World overview · zoom 1–9",
        "OAM-World-1-10-J80.zip" to "World overview · zoom 1–10",
        "OAM-W1-7-EPMENA8-11-J80.mbtiles" to "World 1–7 · Europe, N. Africa, Middle East 8–11",
        "OAM-W1-7-EP8-12-J80.mbtiles" to "World 1–7 · Europe 8–12",
    )

    /** The overview recommended for a start (small, covers the slow far-out zooms). */
    const val WORLD_RECOMMENDED = "OAM-World-1-8-J80.zip"

    /** Download groups: the world overview first, then the region folders. */
    val ALL_GROUPS: List<Pair<String, String>> get() = listOf(WORLD to "World overview") + GROUPS

    fun groupUrl(folder: String) = if (folder == WORLD) WORLD_URL else "$BASE_URL$folder/"

    private val ROW = Regex("""<a href="([A-Za-z0-9._()+-]+\.(?:zip|mbtiles))">[^<]*</a>\s+(\d{2}-[A-Za-z]{3}-\d{4} \d{2}:\d{2})\s+(\d+)""")
    private val DATE = DateTimeFormatter.ofPattern("dd-MMM-yyyy HH:mm", Locale.US)

    /**
     * Parses one folder listing; entries that don't look like a map ZIP are skipped. The world folder yields only
     * the [WORLD_FILES], labelled and in their order.
     */
    fun parseListing(html: String, folder: String): List<CatalogMap> {
        val all = LinkedHashMap<String, CatalogMap>()
        for (m in ROW.findAll(html)) {
            val (file, date, size) = m.destructured
            if (folder != WORLD && !file.endsWith(".zip")) continue
            val modified = runCatching { LocalDateTime.parse(date, DATE).toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull()
                ?: continue
            val bytes = size.toLongOrNull() ?: continue // more digits than any real file
            if (bytes !in 1L..MAX_CATALOG_BYTES) continue
            // Keep the first row: a repeated file name must not silently replace its size or date
            all.putIfAbsent(file, CatalogMap(folder, file.removeSuffix(".zip").replace('_', ' '), groupUrl(folder) + file, bytes, modified))
        }
        if (folder != WORLD) return all.values.toList()
        return WORLD_FILES.mapNotNull { (file, label) -> all[file]?.copy(name = label) }
    }

    /** True for a raster overview download (world folder), false for a vector map. */
    fun isOverview(map: CatalogMap) = map.group == WORLD
}
