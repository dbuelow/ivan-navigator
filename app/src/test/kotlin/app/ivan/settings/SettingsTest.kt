package app.ivan.settings

import app.ivan.testing.FakeContext
import app.ivan.ui.IvanAccent
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class SettingsTest {
    @TempDir lateinit var tmp: File

    @Test
    fun `all switches are off by default`() {
        val s = Settings(FakeContext(tmp))
        for (on in listOf(s.highContrast, s.hidePois, s.colorBySurface, s.overviewMap, s.autoZoom, s.compassWhenStanding, s.showSpeed, s.showStatusLine, s.elevationCard, s.splitView)) assertFalse(on)
        assertEquals(NightMode.OFF, s.nightMode)
        assertEquals(IvanAccent.ICE, s.accent)
        assertEquals(1.0f, s.mapScale); assertEquals(1.0f, s.labelScale)
        assertNull(s.demFolder); assertNull(s.lastPosition())
    }

    @Test
    fun `changes are kept for the next start`() {
        val ctx = FakeContext(tmp)
        Settings(ctx).apply {
            autoZoom = true; nightMode = NightMode.AUTO; accent = IvanAccent.entries.last(); mapScale = 1.4f
            saveLastPosition(46.5, 14.2, 12)
        }
        val s = Settings(ctx)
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
