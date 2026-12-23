package app.ivan.map

import android.content.Context
import android.util.Log
import org.mapsforge.map.rendertheme.XmlRenderTheme
import org.mapsforge.map.rendertheme.XmlRenderThemeMenuCallback
import org.mapsforge.map.rendertheme.XmlRenderThemeStyleMenu
import org.mapsforge.map.rendertheme.ZipRenderTheme
import org.mapsforge.map.rendertheme.ZipXmlThemeResourceProvider
import org.mapsforge.map.rendertheme.internal.MapsforgeThemes
import java.util.zip.ZipInputStream

private const val TAG = "ThemeLoader"

/**
 * Map theme: OpenAndroMaps "Elevate" by Tobias Kühn, bundled unmodified and complete in assets/Elevate.zip
 * (CC BY-NC-SA 4.0 / CC BY-ND 4.0, see THIRD_PARTY.md), with a fixed preset (its own style menu) for off-road motorcycling.
 */
object ThemeLoader {

    /**
     * Based on the "hiking" style (shows track grades/tracktype and contour lines). Route overlays
     * (hiking/cycling/MTB) clutter the track display and are off; off-road relevant overlays are on.
     */
    private const val STYLE = "elv-hiking"
    private val ENABLE = setOf(
        "elv-road_surfaces-h", // extended road surfaces
        "elv-barriers-h",      // barriers, gates
        "elv-car-h",           // fuel stations, parking
        "elv-accommodation-h", // camping, accommodation
        "elv-restaurants-h",
        "elv-emergency-h",
        "elv-settlements-h", "elv-landscapefeat-h", "elv-borders-h", "elv-background-h", "elv-amenities-h",
    )
    private val DISABLE = setOf(
        "elv-h_routes", "elv-h_s_routes", "elv-waymarks", "elv-acc_allowed-h",
        "elv-shops-h", "elv-pubtrans-h", "elv-sports-h", "elv-buildings-h", "elv-tourism-h",
    )
    private const val ASSET = "Elevate.zip"

    fun load(context: Context): XmlRenderTheme = try {
        val xmlName = context.assets.open(ASSET).use { raw ->
            ZipInputStream(raw).use { zip -> ZipXmlThemeResourceProvider.scanXmlThemes(zip) }
        }.first { it.endsWith("Elevate.xml", ignoreCase = true) }
        val provider = context.assets.open(ASSET).use { ZipXmlThemeResourceProvider(ZipInputStream(it)) }
        ZipRenderTheme(xmlName, provider, MotoOffroadMenu)
    } catch (e: Exception) {
        Log.e(TAG, "Elevate theme could not be loaded, using built-in theme", e)
        MapsforgeThemes.DEFAULT
    }

    private object MotoOffroadMenu : XmlRenderThemeMenuCallback {
        override fun getCategories(menu: XmlRenderThemeStyleMenu): Set<String> {
            val layer = menu.getLayer(STYLE) ?: menu.getLayer(menu.defaultValue)
            val categories = layer.categories.toMutableSet()
            layer.overlays
                .filter { (it.isEnabled || it.id in ENABLE) && it.id !in DISABLE }
                .forEach { categories += it.categories }
            return categories
        }
    }
}
