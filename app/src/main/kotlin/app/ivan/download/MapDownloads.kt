package app.ivan.download

import android.content.Context
import app.ivan.BuildConfig
import app.ivan.core.download.CatalogMap
import app.ivan.core.download.OamCatalog
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import androidx.core.content.edit

/** Catalog of downloadable maps and the record of what was installed from it (for updates). */
class MapDownloads(context: Context) {
    private val prefs = context.getSharedPreferences("downloads", Context.MODE_PRIVATE)

    /** A map file installed from the catalog: where it came from and the server date then. */
    data class Installed(val fileName: String, val url: String, val modifiedMs: Long)

    fun installed(): List<Installed> = prefs.all.mapNotNull { (file, v) ->
        val parts = (v as? String)?.split('|') ?: return@mapNotNull null
        if (parts.size != 2) null else Installed(file, parts[0], parts[1].toLongOrNull() ?: 0)
    }

    fun record(fileName: String, map: CatalogMap) {
        prefs.edit { putString(fileName, "${map.url}|${map.modifiedMs}") }
    }

    fun forget(fileName: String) = prefs.edit { remove(fileName) }

    companion object {
        /** Reads one catalog folder (network – call off the main thread). */
        fun fetchGroup(folder: String): List<CatalogMap> =
            OamCatalog.parseListing(Http.text(OamCatalog.groupUrl(folder), maxBytes = 2_000_000), folder)
    }
}

/** Minimal HTTPS helper – a generic user agent, nothing about the user. */
internal object Http {
    const val USER_AGENT = "Ivan/${BuildConfig.VERSION_NAME} (Android; offline map viewer)"

    fun open(url: String, fromByte: Long = 0): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            setRequestProperty("User-Agent", USER_AGENT)
            if (fromByte > 0) setRequestProperty("Range", "bytes=$fromByte-")
        }

    fun text(url: String, maxBytes: Int): String {
        val c = open(url)
        try {
            check(c.responseCode == 200) { "HTTP ${c.responseCode}" }
            return c.inputStream.use { readLimited(it, maxBytes) }.toString(Charsets.UTF_8)
        } finally {
            c.disconnect()
        }
    }

    internal fun readLimited(input: InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buf); if (n < 0) break
            out.write(buf, 0, n)
            check(out.size() <= max) { "response too large" }
        }
        return out.toByteArray()
    }
}
