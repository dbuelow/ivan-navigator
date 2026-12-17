package app.ivan.map

import android.app.Application
import android.content.ContextWrapper
import android.content.res.AssetManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.mapsforge.map.rendertheme.XmlRenderThemeStyleMenu
import org.mapsforge.map.rendertheme.ZipRenderTheme
import org.mapsforge.map.rendertheme.internal.MapsforgeThemes
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipFile
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The bundled Elevate theme and Ivan's off-road preset of its style menu. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ThemeLoaderTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    /** The style menu as the map reader builds it from the theme's <stylemenu>. */
    private fun elevateMenu(): XmlRenderThemeStyleMenu {
        val xml = ZipFile(File("src/main/assets/Elevate.zip")).use { z ->
            z.getInputStream(z.entries().asSequence().first { it.name.endsWith("Elevate.xml") }).reader().readText()
        }
        val menuXml = xml.substringAfter("<stylemenu").substringBefore("</stylemenu>")
        val menu = XmlRenderThemeStyleMenu("elv-menu", "en", Regex("""defaultvalue="([^"]+)"""").find(menuXml)!!.groupValues[1])
        val blocks = Regex("""<layer ([^>]*)>(.*?)</layer>""", RegexOption.DOT_MATCHES_ALL).findAll(menuXml).toList()
        fun attr(attrs: String, name: String) = Regex("""$name="([^"]+)"""").find(attrs)?.groupValues?.get(1)
        for (b in blocks) {
            val (attrs, body) = b.destructured
            val layer = menu.createLayer(attr(attrs, "id"), attr(attrs, "visible") == "true", attr(attrs, "enabled") == "true")
            Regex("""<cat id="([^"]+)"""").findAll(body).forEach { layer.addCategory(it.groupValues[1]) }
        }
        for (b in blocks) {
            val layer = menu.getLayer(attr(b.groupValues[1], "id"))
            Regex("""<overlay id="([^"]+)"""").findAll(b.groupValues[2]).forEach { layer.addOverlay(menu.getLayer(it.groupValues[1])) }
        }
        return menu
    }

    @Test
    fun `the Elevate theme loads with the hiking style, off-road overlays on and route overlays off`() {
        val theme = assertIs<ZipRenderTheme>(ThemeLoader.load(app))
        val menu = elevateMenu()
        val cats = assertNotNull(theme.menuCallback).getCategories(menu)
        fun catsOf(id: String) = assertNotNull(menu.getLayer(id), "theme has $id").categories

        assertTrue(cats.containsAll(catsOf("elv-hiking")), "the hiking style: track grades, contour lines")
        for (on in listOf("elv-barriers-h", "elv-road_surfaces-h", "elv-car-h", "elv-accommodation-h"))
            assertTrue(cats.containsAll(catsOf(on)), "$on shown")
        // Categories only these overlays draw (not shared with the hiking style or its other overlays) are not drawn
        val hiking = menu.getLayer("elv-hiking").let { listOf(it) + it.overlays }
        fun ownCats(id: String) = catsOf(id) - hiking.filter { it.id != id }.flatMap { it.categories }.toSet()
        for (off in listOf("elv-h_routes", "elv-waymarks", "elv-shops-h", "elv-buildings-h")) {
            assertTrue(ownCats(off).isNotEmpty(), "$off has categories of its own")
            assertTrue((ownCats(off) intersect cats).isEmpty(), "$off hidden")
        }
    }

    @Test
    fun `a missing theme falls back to the built-in one`() {
        val broken = object : ContextWrapper(app) { override fun getAssets(): AssetManager = error("no assets") }
        assertSame(MapsforgeThemes.DEFAULT, ThemeLoader.load(broken))
    }
}
