package app.ivan.core.download

import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One downloadable OpenAndroMaps map (a ZIP with the *.map file inside). */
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

    fun groupUrl(folder: String) = "$BASE_URL$folder/"

    private val ROW = Regex("""<a href="([A-Za-z0-9._()+-]+\.zip)">[^<]*</a>\s+(\d{2}-[A-Za-z]{3}-\d{4} \d{2}:\d{2})\s+(\d+)""")
    private val DATE = DateTimeFormatter.ofPattern("dd-MMM-yyyy HH:mm", Locale.US)

    /** Parses one folder listing; entries that don't look like a map ZIP are skipped. */
    fun parseListing(html: String, folder: String): List<CatalogMap> =
        ROW.findAll(html).mapNotNull { m ->
            val (file, date, size) = m.destructured
            val modified = runCatching { LocalDateTime.parse(date, DATE).toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull()
                ?: return@mapNotNull null
            val bytes = size.toLongOrNull() ?: return@mapNotNull null // more digits than any real file
            CatalogMap(folder, file.removeSuffix(".zip").replace('_', ' '), groupUrl(folder) + file, bytes, modified)
        }.toList()
}
