package app.ivan.settings

import app.ivan.module.ui.IvanAccent
import app.ivan.testing.FakeContext
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class SettingsTest {
    @TempDir lateinit var tmp: File

    @Test
    fun `the switch and tile cache of the removed overview map are cleaned up once`() {
        val ctx = FakeContext(tmp)
        ctx.getSharedPreferences("ui", 0).edit().putBoolean("overviewMap", true).putBoolean("highContrast", true).apply()
        val tiles = File(ctx.externalCacheDir, "overviewcache").apply { mkdirs() }
        File(tiles, "1.tile").writeText("x")
        Settings(ctx)
        assertFalse(ctx.getSharedPreferences("ui", 0).contains("overviewMap"))
        assertFalse(tiles.exists())
        assertTrue(Settings(ctx).highContrast) // other settings kept
    }

    @Test
    fun `all switches are off by default`() {
        val s = Settings(FakeContext(tmp))
        for (on in listOf(s.highContrast, s.hidePois, s.colorBySurface, s.autoZoom, s.compassWhenStanding, s.showCompass, s.showZoomLevel, s.safetyNoticeSeen, s.showSpeed, s.showStatusLine, s.elevationCard, s.splitView)) assertFalse(on)
        assertEquals(NightMode.OFF, s.nightMode)
        assertEquals(IvanAccent.ICE, s.accent)
        assertEquals(1.0f, s.mapScale); assertEquals(1.0f, s.labelScale)
        assertNull(s.demFolder); assertNull(s.lastPosition())
    }

    @Test
    fun `an unknown night mode or colour (older version installed again) falls back to the default`() {
        val ctx = FakeContext(tmp)
        ctx.getSharedPreferences("ui", 0).edit().putInt("nightMode", 99).putInt("accent", 99).apply()
        assertEquals(NightMode.OFF, Settings(ctx).nightMode)
        assertEquals(IvanAccent.ICE, Settings(ctx).accent)
    }

    @Test
    fun `changes are kept for the next start`() {
        val ctx = FakeContext(tmp)
        Settings(ctx).apply {
            showCompass = true; showZoomLevel = true; safetyNoticeSeen = true
            autoZoom = true; nightMode = NightMode.AUTO; accent = IvanAccent.entries.last(); mapScale = 1.4f
            saveLastPosition(46.5, 14.2, 12)
        }
        val s = Settings(ctx)
        assertTrue(s.showCompass && s.showZoomLevel && s.safetyNoticeSeen)
        assertEquals(true, s.autoZoom); assertEquals(NightMode.AUTO, s.nightMode); assertEquals(IvanAccent.entries.last(), s.accent)
        assertEquals(1.4f, s.mapScale)
        val (lat, lon, z) = s.lastPosition()!!
        assertEquals(46.5, lat, 1e-5); assertEquals(14.2, lon, 1e-5); assertEquals(12, z)
    }

    @Test
    fun `the old night switch becomes night mode on, an unknown accent falls back`() {
        val ctx = FakeContext(tmp)
        ctx.getSharedPreferences("ui", 0).edit().putBoolean("night", true).putInt("accent", 99).apply()
        val s = Settings(ctx)
        assertEquals(NightMode.ON, s.nightMode)
        assertEquals(IvanAccent.ICE, s.accent)
    }
}
