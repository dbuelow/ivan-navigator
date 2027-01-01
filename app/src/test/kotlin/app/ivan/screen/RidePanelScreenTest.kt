package app.ivan.screen

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ivan.core.gpx.Track
import app.ivan.core.gpx.TrackPoint
import app.ivan.core.gpx.Waypoint
import app.ivan.core.nav.ClimbAhead
import app.ivan.core.nav.Curve
import app.ivan.core.nav.CurveAhead
import app.ivan.core.nav.FuelStation
import app.ivan.core.nav.GpsFix
import app.ivan.core.nav.GpsSearchView
import app.ivan.core.nav.NavState
import app.ivan.core.nav.NavigationEngine
import app.ivan.gpx.GpxRepository
import app.ivan.module.StatusChip
import app.ivan.module.ui.IvanDarkTheme
import app.ivan.module.ui.km
import app.ivan.settings.Settings
import app.ivan.testing.ScreenTest
import app.ivan.ui.curveDistance
import app.ivan.ui.distance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The panel with its blocks: GPS states in place of the speed, track, modules – what the rider reads. */
class RidePanelScreenTest : ScreenTest() {
    private val app = RuntimeEnvironment.getApplication()
    private val gps = GpsStatus(app).apply { hasPermission = true; locationOn = true; gpsOk = false }
    private val track = Track("T", List(40) { TrackPoint(46.0 + it * 0.0005, 14.0) })

    private fun riding(speedMps: Double = 15.0, simulated: Boolean = false): NavState {
        val e = NavigationEngine().apply { setTrack(track, false, emptyList()) }
        return e.update(GpsFix(46.005, 14.0, speedMps, 0.0, 4.0, 1_000L, simulated = simulated, altitudeM = 512.0))
    }

    private val settings = Settings(app)
    private val tracks by lazy { TrackController(GpxRepository(app)) }

    private fun panel(
        nav: NavState? = null, width: Dp = 172.dp, height: Dp = 540.dp, form: PanelForm = PanelForm(column = true, extended = false),
        chips: List<StatusChip> = emptyList(), values: List<StatusChip> = emptyList(), fontScale: Float = 1f,
    ) = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            IvanDarkTheme {
                Box(Modifier.size(width, height)) { RidePanel(panelItems(nav, gps, settings, tracks, chips, values, { 0f }, form), form, fill = false, maxBandRows = 1) }
            }
        }
    }

    @Test
    fun `searching with orbit data shows how many of 4 are ready`() {
        gps.search = GpsSearchView(found = 6, ready = 2, bars = 3, weak = false)
        panel()
        compose.onNodeWithText("searching …").assertIsDisplayed()
        compose.onNodeWithText("2 of 4 ready").assertIsDisplayed()
    }

    @Test
    fun `without orbit data signal bars and satellites found, weak signal hint`() {
        gps.search = GpsSearchView(found = 11, ready = null, bars = 1, weak = true)
        panel()
        compose.onNodeWithContentDescription("Signal 1 of 4").assertIsDisplayed()
        compose.onNodeWithText("11 found").assertIsDisplayed()
        compose.onNodeWithText("weak signal – clear view of the sky?").assertIsDisplayed()
    }

    @Test
    fun `lost shows what is found, not orbit data`() {
        gps.lost = true
        gps.search = GpsSearchView(found = 3, ready = 1, bars = 2, weak = false)
        panel()
        compose.onNodeWithText("lost").assertIsDisplayed()
        compose.onNodeWithText("3 satellites found").assertIsDisplayed()
    }

    @Test
    fun `no permission or location off says what to tap`() {
        gps.hasPermission = false
        panel()
        compose.onNodeWithText("no permission – tap").assertIsDisplayed()
    }

    @Test
    fun `a device without a GPS receiver says so`() {
        gps.hasReceiver = false
        panel()
        compose.onNodeWithText("not on this device").assertIsDisplayed()
    }

    @Test
    fun `position found, then the speed with SIM`() {
        gps.gpsOk = true; gps.justFound = true; settings.showSpeed = true
        panel(riding())
        compose.onNodeWithText("position found").assertIsDisplayed()
        gps.justFound = false
        compose.onNodeWithText("54").assertIsDisplayed()
    }

    @Test
    fun `simulated ride is marked`() {
        gps.gpsOk = true; settings.showSpeed = true
        panel(riding(simulated = true))
        compose.onNodeWithText("km/h · SIM").assertIsDisplayed()
    }

    private fun on(vararg waypoints: Waypoint, lon: Double = 14.0, fuel: List<FuelStation>? = null): NavState {
        gps.gpsOk = true; GpxRepository(app).activeKey = "T"
        val e = NavigationEngine().apply { setTrack(track, false, waypoints.toList()); setTrackData(track, fuel, null, null) }
        return (0..4).map { e.update(GpsFix(46.005 + it * 0.00013, lon, 15.0, 0.0, 4.0, 1_000L + it * 1000L, altitudeM = 512.0)) }.last()
    }

    @Test
    fun `with everything switched off and no track only the markers of modules are left`() {
        gps.gpsOk = true
        panel(riding(), chips = listOf(StatusChip("● REC", Color.Red)))
        compose.onNodeWithText("● REC").assertIsDisplayed()
        compose.onNodeWithText("54").assertDoesNotExist()
        compose.onNodeWithText("left").assertDoesNotExist()
    }

    @Test
    fun `clock line - battery, altitude only where there is room`() {
        gps.gpsOk = true; gps.battery = 80 to true; settings.showStatusLine = true
        var form by mutableStateOf(PanelForm(column = true, extended = false))
        compose.setContent { IvanDarkTheme { Box(Modifier.size(320.dp, 300.dp)) { RidePanel(panelItems(riding().copy(altitudeM = 512.0), gps, settings, tracks, emptyList(), emptyList(), { 0f }, form), form, false, 1) } } }
        compose.onNodeWithText("⚡\u00A080\u00A0%").assertIsDisplayed()
        compose.onNodeWithText("⛰\u00A0512\u00A0m").assertDoesNotExist()
        form = PanelForm(column = true, extended = true)
        compose.onNodeWithText("⛰\u00A0512\u00A0m").assertIsDisplayed()
    }

    @Test
    fun `compact on a track - distance left and the nearest point, its name is shortened, not the distance`() {
        val n = on(Waypoint(46.012, 14.0, "A very long name of a camp site", null), fuel = listOf(FuelStation(46.015, 14.0003, "Petrol")))
        panel(n)
        compose.onNodeWithText("left").assertIsDisplayed()
        compose.onNodeWithText("no sharp curve").assertIsDisplayed()
        compose.onNodeWithText("Fuel").assertDoesNotExist()
        val name = compose.onNodeWithText("A very", substring = true).fetchSemanticsNode().boundsInRoot
        val far = compose.onNodeWithText(km(n.nextWaypoint!!.distanceM)).fetchSemanticsNode().boundsInRoot
        assertTrue("$name $far", name.right <= far.left && far.width > 20)
    }

    @Test
    fun `extended on a track - all four kinds of points, distance done`() {
        panel(on(Waypoint(46.012, 14.0, "Camp", null), fuel = listOf(FuelStation(46.015, 14.0003, "Petrol"))), width = 320.dp, form = PanelForm(column = true, extended = true))
        for (t in listOf("Gate · barrier · ford", "Fuel", "Camp", "Climb ahead")) compose.onNodeWithText(t).assertIsDisplayed()
        compose.onNodeWithText("done", substring = true).assertIsDisplayed()
    }

    @Test
    fun `a curve with its distance and severity`() {
        panel(on().copy(nextCurve = CurveAhead(Curve(0.0, 40.0, -75.0, listOf(0.0, -30.0, -75.0)), 240.0)))
        compose.onNodeWithText("medium left 75°").assertIsDisplayed()
        compose.onNodeWithText(curveDistance(240.0)).assertIsDisplayed()
    }

    @Test
    fun `off the track the way back shows although the curve is switched off - far off without the points`() {
        settings.showCurve = false
        val near = on(lon = 14.004, fuel = listOf(FuelStation(46.015, 14.0, "Petrol")))
        val far = on(lon = 14.1, fuel = listOf(FuelStation(46.015, 14.0, "Petrol")))
        var nav by mutableStateOf(near)
        val form = PanelForm(column = true, extended = false)
        compose.setContent { IvanDarkTheme { Box(Modifier.size(172.dp, 540.dp)) { RidePanel(panelItems(nav, gps, settings, tracks, emptyList(), emptyList(), { 0f }, form), form, false, 1) } } }
        compose.onNodeWithText("off track").assertIsDisplayed()
        compose.onNodeWithText(distance(near.match!!.distanceToTrackM)).assertIsDisplayed()
        compose.onNodeWithText("Fuel").assertIsDisplayed()
        nav = far
        compose.onNodeWithText("off track").assertIsDisplayed()
        compose.onNodeWithText("Fuel").assertDoesNotExist()
    }

    @Test
    fun `too low - the way back and the speed stay, the rest is left out`() {
        settings.showSpeed = true; settings.showStatusLine = true
        panel(on(lon = 14.004), height = 210.dp)
        compose.onNodeWithText("off track").assertIsDisplayed()
        compose.onNodeWithText("54").assertIsDisplayed()
        compose.onNodeWithText("left", substring = true).assertIsNotDisplayed()
    }

    @Test
    fun `values of modules - compact in pairs, extended with their names`() {
        gps.gpsOk = true
        val values = listOf(StatusChip("82 °C", Color.White, "Coolant", "82 °C"), StatusChip("14.1 V", Color.White, "Voltage", "14.1 V"), StatusChip("3450 rpm", Color.White))
        var form by mutableStateOf(PanelForm(column = true, extended = false))
        compose.setContent { IvanDarkTheme { Box(Modifier.size(320.dp, 300.dp)) { RidePanel(panelItems(null, gps, settings, tracks, emptyList(), values, { 0f }, form), form, false, 1) } } }
        fun top(t: String) = compose.onNodeWithText(t).fetchSemanticsNode().boundsInRoot.top
        assertEquals(top("82 °C"), top("14.1 V")); assertTrue(top("3450 rpm") > top("82 °C"))
        compose.onNodeWithText("Coolant").assertDoesNotExist()
        form = PanelForm(column = true, extended = true)
        compose.onNodeWithText("Coolant").assertIsDisplayed()
        compose.onNodeWithText("3450 rpm").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w960dp-h540dp-land-xhdpi")
    fun `as a band the blocks stand side by side`() {
        settings.showSpeed = true
        panel(on(), width = 960.dp, height = 200.dp, form = PanelForm(column = false, extended = false))
        fun x(t: String) = compose.onNodeWithText(t).fetchSemanticsNode().boundsInRoot.left
        assertTrue(x("54") < x("no sharp curve") && x("no sharp curve") < x("left"))
    }

    @Test
    fun `narrow with a large font the short words are shown`() {
        panel(on(), width = 256.dp, form = PanelForm(column = true, extended = true), fontScale = 1.3f)
        compose.onNodeWithText("Obstacle").assertIsDisplayed()
        compose.onNodeWithText("Climb ahead").assertIsDisplayed()
    }

    @Test
    fun `small phone with a large font - the way back is not cut, short words, no share`() {
        val n = on(lon = 14.004)
        panel(n, width = 180.dp, height = 640.dp, form = PanelForm(column = true, extended = true), fontScale = 1.3f)
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(distance(n.match!!.distanceToTrackM)).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        assertFalse(layouts.single().hasVisualOverflow)
        compose.onNodeWithText("Point").assertIsDisplayed()
        compose.onNodeWithText("done", substring = true).assertDoesNotExist()
    }

    private fun cut(text: String): Boolean {
        val l = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(l)
        return l.single().hasVisualOverflow
    }

    @Test
    @Config(qualifiers = "w960dp-h540dp-land-xhdpi")
    fun `a low band without room for everything keeps the coolant warning`() {
        settings.showSpeed = true
        var values by mutableStateOf(listOf(StatusChip("85 °C", Color.White)))
        val form = PanelForm(column = false, extended = true); val nav = on()
        compose.setContent { IvanDarkTheme { Box(Modifier.size(800.dp, 300.dp)) { RidePanel(panelItems(nav, gps, settings, tracks, emptyList(), values, { 0f }, form), form, false, 1) } } }
        compose.onNodeWithText("85 °C").assertIsNotDisplayed()
        values = listOf(StatusChip("112 °C", Color.Red, warning = true))
        compose.onNodeWithText("112 °C").assertIsDisplayed()
        compose.onNodeWithText("54").assertIsDisplayed()
        compose.onNodeWithText("no sharp curve").assertIsDisplayed()
    }

    @Test
    fun `compact - a long climb and the distance left beside the track are not cut`() {
        val n = on(); val beside = n.match!!.copy(distanceToTrackM = 30.0, remainingM = 386_000.0)
        panel(n.copy(match = beside, climb = ClimbAhead(1820.0, 1640.0)))
        assertFalse(cut("left")); assertFalse(cut("↑1820 ↓1640 m"))
        val label = compose.onNodeWithText("Climb").fetchSemanticsNode().boundsInRoot
        val value = compose.onNodeWithText("↑1820 ↓1640 m").fetchSemanticsNode().boundsInRoot
        assertTrue("$label $value", label.width > 20 && label.right <= value.left)
    }

    @Test
    fun `extended - how far beside the track`() {
        val n = on()
        panel(n.copy(match = n.match!!.copy(distanceToTrackM = 30.0)), width = 320.dp, form = PanelForm(column = true, extended = true))
        compose.onNodeWithText("left · 30 m off").assertIsDisplayed()
    }
}
