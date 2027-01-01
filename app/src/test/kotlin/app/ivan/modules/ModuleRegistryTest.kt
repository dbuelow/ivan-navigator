package app.ivan.modules

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import app.ivan.core.gpx.Track
import app.ivan.core.nav.GpsFix
import app.ivan.core.nav.SatelliteReport
import app.ivan.module.FrameStats
import app.ivan.module.IvanModule
import app.ivan.module.MapFrame
import app.ivan.module.ModuleHost
import app.ivan.module.ReplayStep
import app.ivan.module.StatusChip
import app.ivan.testing.FakePrefs
import app.ivan.testing.straightTrack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.mapsforge.core.graphics.GraphicFactory

private class FakeModule(override val id: String, val failing: Boolean = false) : IvanModule() {
    override val title = id
    override val description = id
    override val icon: ImageVector get() = error("not drawn in tests")
    val calls = mutableListOf<String>()
    val chip = MutableStateFlow<StatusChip?>(null)
    val gps = MutableStateFlow(false)
    val text = MutableStateFlow<String?>(null)
    override val statusChip: StateFlow<StatusChip?> = chip
    override val keepsGpsRunning: StateFlow<Boolean> = gps
    override val notificationText: StateFlow<String?> = text
    val line = MutableStateFlow<List<StatusChip>>(emptyList())
    override val mapLine: StateFlow<List<StatusChip>> = line
    val seen = mutableListOf<Boolean>()
    override fun onVisible(visible: Boolean) { seen += visible; if (failing) error("broke") }
    override val wantsFrameStats get() = id == "b"
    val measured = MutableStateFlow(mapOf("rpm" to 1.0))
    override val logValues = measured.takeIf { id == "b" }
    override fun onSatellites(report: SatelliteReport) = call("satellites ${report.used}")

    private fun call(what: String) { calls += what; if (failing) error("$id broke in $what") }
    override fun onSwitchedOn(host: ModuleHost) = call("switchedOn")
    override fun onEnable(host: ModuleHost) = call("enable")
    override fun onDisable() = call("disable")
    override fun onFix(fix: GpsFix) = call("fix")
    override fun onTrack(track: Track?, reversed: Boolean) = call("track ${track?.name} $reversed")
    override fun onFrames(stats: FrameStats) = call("frames")
    @Composable override fun Detail(host: ModuleHost) {}
}

private class FakeHost : ModuleHost {
    var redraws = 0
    override val context: Context get() = error("unused")
    override val debugBuild = false
    override fun startGps() = Unit
    override fun redrawMap() { redraws++ }
    override fun addTrack(file: File) = ""
    override fun replay(steps: List<ReplayStep>, speed: Double) = Unit
    override fun stopReplay() = Unit
    override val replaying: StateFlow<Boolean> = MutableStateFlow(false)
}

class ModuleRegistryTest {
    private val a = FakeModule("a"); private val b = FakeModule("b"); private val broken = FakeModule("x", failing = true)
    private val prefs = FakePrefs()
    private val host = FakeHost()
    private val fix = GpsFix(46.0, 14.0, 5.0, 0.0, 3.0, 0L)

    @Test
    fun `a module that defines only its row shows nothing anywhere else`() {
        val bare = object : IvanModule() {
            override val id = "bare"; override val title = "Bare"; override val description = "Nothing"
            override val icon: ImageVector get() = error("not drawn in tests")
        }
        assertEquals(emptyList(), bare.mapLine.value)
        assertNull(bare.statusChip.value)
        assertNull(bare.notificationText.value)
        assertNull(bare.displayTitle)
        assertNull(bare.detailTitle)
        assertNull(bare.disableWarning())
        assertFalse(bare.keepsGpsRunning.value)
    }

    @Test
    fun `the map frame turns coordinates into pixels and knows the visible area`() {
        val graphics = java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(GraphicFactory::class.java)) { _, _, _ -> null }
        val f = MapFrame(graphics as GraphicFactory, 2f).apply { set(zoom = 2, worldSize = 1000.0, originX = 400.0, originY = 300.0, width = 200f, height = 100f) }
        assertEquals(2, f.zoom)
        assertEquals(100f, f.x(0.5)); assertEquals(50f, f.y(0.35))
        assertEquals(0.39, f.minX(10f), 1e-9); assertEquals(0.61, f.maxX(10f), 1e-9)
        assertEquals(0.29, f.minY(10f), 1e-9); assertEquals(0.41, f.maxY(10f), 1e-9)
    }

    @Test
    fun `modules know whether Ivan is visible, also when switched on later, and put values on the map`() = runBlocking {
        val r = ModuleRegistry(listOf(a, b, broken)).apply { start(prefs, host) }
        assertEquals(emptyList(), r.mapLine.first())
        r.onVisible(true)
        assertTrue(a.seen.isEmpty(), "off")
        r.setEnabled(broken, true); r.setEnabled(b, true); r.setEnabled(a, true)
        r.onVisible(false)
        assertEquals(listOf(true, false), a.seen)
        a.line.value = listOf(StatusChip("82 °C", Color.White), StatusChip("14 V", Color.White)); b.line.value = listOf(StatusChip("B", Color.White))
        assertEquals(listOf("82 °C", "14 V", "B"), r.mapLine.first().map { it.text })
    }

    @Test
    fun `all off by default, switching is stored and only switched-on modules are called`() {
        val r = ModuleRegistry(listOf(a, b)).apply { start(prefs, host) }
        assertTrue(r.enabled.value.isEmpty())
        r.onFix(fix)
        assertTrue(a.calls.isEmpty())
        r.setEnabled(b, true)
        r.setEnabled(a, true)
        assertEquals(listOf(a, b), r.enabled.value, "in list order")
        assertEquals(true, prefs.values["a"]); assertEquals(2, host.redraws)
        r.setEnabled(a, true) // no change
        assertEquals(listOf("switchedOn", "enable", "track null false"), a.calls, "switched on by the user: told so first")
        r.onFix(fix); r.onFrames(FrameStats(1, 1, 0, 0, 1, 1, 1))
        assertEquals(listOf("switchedOn", "enable", "track null false", "fix"), a.calls, "only b wants frame statistics")
        assertEquals("frames", b.calls.last())
        r.setEnabled(a, false)
        assertEquals(false, prefs.values["a"]); assertEquals("disable", a.calls.last())
        r.onFix(fix)
        assertEquals("disable", a.calls.last())
        assertEquals(r.byId("b"), b); assertNull(r.byId("nope")); assertNull(r.byId(null))

        // Next app start: what was on is switched on again
        b.calls.clear()
        val again = ModuleRegistry(listOf(a, b)).apply { start(prefs, host) }
        assertEquals(listOf(b), again.enabled.value)
        assertEquals(listOf("enable"), b.calls, "an app start is no switching on by the user")
    }

    @Test
    fun `a module switched on later gets the followed track`() {
        val r = ModuleRegistry(listOf(a, b)).apply { start(prefs, host) }
        r.setEnabled(a, true)
        r.onTrack(straightTrack(name = "TET"), true)
        assertEquals("track TET true", a.calls.last())
        r.setEnabled(b, true)
        assertEquals(listOf("switchedOn", "enable", "track TET true"), b.calls)
    }

    @Test
    fun `a failing module is contained, the others are still called`() {
        prefs.values["x"] = true; prefs.values["a"] = true
        val r = ModuleRegistry(listOf(broken, a)).apply { start(prefs, host) }
        assertEquals(listOf(broken, a), r.enabled.value)
        r.onFix(fix); r.onTrack(null, false)
        assertEquals(listOf("enable", "fix", "track null false"), a.calls)
        r.setEnabled(broken, false)
        assertEquals(listOf(a), r.enabled.value, "switched off even though its onDisable failed")
    }

    @Test
    fun `status markers, notification text and background GPS combine the switched-on modules`() = runBlocking {
        val r = ModuleRegistry(listOf(a, b)).apply { start(prefs, host) }
        assertEquals(emptyList(), r.statusChips.first())
        assertNull(r.notificationText.first())
        assertFalse(r.keepsGpsRunning.first())
        assertFalse(r.wantFrameStats.first())
        a.chip.value = StatusChip("A", Color.Red); b.chip.value = StatusChip("B", Color.Blue)
        b.text.value = "from b"; b.gps.value = true
        r.setEnabled(a, true)
        assertEquals(listOf("A"), r.statusChips.first().map { it.text })
        assertNull(r.notificationText.first()); assertFalse(r.keepsGpsRunning.first())
        r.setEnabled(b, true)
        assertEquals(listOf("A", "B"), r.statusChips.first().map { it.text })
        assertEquals("from b", r.notificationText.first())
        assertTrue(r.keepsGpsRunning.first()); assertTrue(r.wantFrameStats.first())
        a.text.value = "from a"
        assertEquals("from a", r.notificationText.first(), "the first module with a text wins")
    }

    @Test
    fun `satellites and measured values - only of the modules that are on`() = runBlocking {
        val r = ModuleRegistry(listOf(a, b, broken)).apply { start(prefs, FakeHost()) }
        r.setEnabled(a, true); r.setEnabled(broken, true)
        r.onSatellites(SatelliteReport(9, 9, 40.0, used = 7))
        assertTrue("satellites 7" in a.calls); assertFalse("satellites 7" in b.calls)
        assertEquals("b" to emptyMap(), r.logValues.first(), "switched off: nothing measured")
        r.setEnabled(b, true)
        assertEquals("b" to mapOf("rpm" to 1.0), r.logValues.first())
        // Switched off during a log: the log sees that the values ended
        val seen = mutableListOf<Map<String, Double>>()
        withTimeoutOrNull(5_000) { r.logValues.takeWhile { (_, v) -> seen += v; if (v.isNotEmpty()) r.setEnabled(b, false); v.isNotEmpty() }.collect {} }
        assertEquals(listOf(mapOf("rpm" to 1.0), emptyMap()), seen)
    }
}

class ModuleDefaultsTest {
    private object Bare : IvanModule() {
        override val id = "bare"; override val title = "Bare"; override val description = "Does nothing"
        override val icon: ImageVector get() = error("not drawn")
    }

    @Test
    fun `a module that overrides nothing does nothing, shows nothing and has no page`() {
        val host = FakeHost()
        with(Bare) {
            onSwitchedOn(host); onEnable(host); onFix(GpsFix(46.0, 14.0, 1.0, 0.0, 3.0, 0)); onTrack(null, false)
            onFrames(FrameStats(1, 1, 0, 0, 1, 1, 1)); onDisable()
            assertFalse(debug); assertNull(disableWarning()); assertFalse(wantsFrameStats)
            assertNull(mapOverlay); assertNull(statusChip.value); assertNull(notificationText.value); assertFalse(keepsGpsRunning.value)
            assertNull(detailTitle)
        }
    }
}
