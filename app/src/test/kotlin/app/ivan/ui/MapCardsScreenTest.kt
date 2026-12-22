package app.ivan.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.ivan.core.gpx.Track
import app.ivan.core.gpx.TrackPoint
import app.ivan.core.gpx.Waypoint
import app.ivan.core.nav.Curve
import app.ivan.core.nav.CurveAhead
import app.ivan.core.nav.ElevationProfile
import app.ivan.core.nav.FuelStation
import app.ivan.core.nav.GpsFix
import app.ivan.core.nav.NavState
import app.ivan.core.nav.NavigationEngine
import app.ivan.module.ui.IvanDarkTheme
import app.ivan.module.ui.km
import app.ivan.testing.ScreenTest
import kotlin.test.assertTrue
import org.junit.Test

/** The cards on the map: navigation panel on and off the track, next curve, elevation ahead, the info dialogs. */
class MapCardsScreenTest : ScreenTest() {
    // 20 km north along 14° E, with a climb
    private val track = Track("T", List(201) { TrackPoint(46.0 + it * 0.0009, 14.0, 400.0 + it * 2) })

    private fun nav(lat: Double, lon: Double = 14.0, waypoints: List<Waypoint> = emptyList(), fuel: List<FuelStation>? = null): NavState {
        val e = NavigationEngine().apply {
            setTrack(track, false, waypoints)
            setTrackData(track, fuel, null, ElevationProfile.fromGpx(track))
        }
        var s: NavState? = null
        // A few fixes: moving north at 15 m/s
        for (i in 0..4) s = e.update(GpsFix(lat + i * 0.00013, lon, 15.0, 0.0, 4.0, 1_000L + i * 1000L))
        return s!!
    }

    private fun panel(n: NavState) = compose.setContent { IvanDarkTheme { Box(Modifier.size(300.dp, 300.dp)) { NavPanel(n, { 0f }) } } }

    @Test
    fun `on the track the panel shows the distance left and what comes next`() {
        panel(nav(46.002, waypoints = listOf(Waypoint(46.1, 14.0, "Pass_Top", null)), fuel = listOf(FuelStation(46.05, 14.0003, "Petrol"))))
        compose.onNodeWithText("left").assertExists()
        compose.onNodeWithText("Pass Top").assertExists()
        compose.onNodeWithText("⛽ Petrol").assertExists()
        compose.onNodeWithText("↑ ", substring = true).assertExists()
    }

    @Test
    fun `on a narrow panel the name is shortened, not the distance`() {
        val n = nav(46.002, fuel = listOf(FuelStation(46.05, 14.0003, "A very long name of a petrol station")))
        compose.setContent { IvanDarkTheme { Box(Modifier.size(300.dp, 300.dp)) { NavPanel(n, { 0f }, minWidth = 150.dp) } } }
        val name = compose.onNodeWithText("⛽ A very", substring = true).getUnclippedBoundsInRoot()
        val distance = compose.onNodeWithText(" · ${km(n.nextFuel!!.distanceM)}", substring = true).getUnclippedBoundsInRoot()
        assertTrue(name.right <= distance.left + 1.dp && distance.right <= 137.dp && distance.right - distance.left > 30.dp, "$name $distance")
    }

    @Test
    fun `a fuel station beside the track shows its distance and the detour`() {
        val n = nav(46.002, fuel = listOf(FuelStation(46.05, 14.01, "Petrol")))
        val f = n.nextFuel!!
        panel(n)
        compose.onNodeWithText("⛽ ${km(f.distanceM)} (+${km(f.offsetM)})".replace(' ', '\u00A0').replace("\u00A0(", " (")).assertExists()
    }

    @Test
    fun `off the track it shows the way back, far off only that`() {
        panel(nav(46.002, lon = 14.004, fuel = listOf(FuelStation(46.05, 14.0, "Petrol"))))
        compose.onNodeWithText("to track").assertExists()
        compose.onNodeWithText("⛽ Petrol").assertExists()
    }

    @Test
    fun `far off the track the rows ahead are left out`() {
        panel(nav(46.002, lon = 14.1, fuel = listOf(FuelStation(46.05, 14.0, "Petrol"))))
        compose.onNodeWithText("to track").assertExists()
        compose.onNodeWithText("⛽ Petrol").assertDoesNotExist()
    }

    @Test
    fun `the next curve with its distance and severity`() {
        compose.setContent { IvanDarkTheme { CurveCard(CurveAhead(Curve(0.0, 40.0, -75.0, listOf(0.0, -30.0, -75.0)), 240.0)) } }
        compose.onNodeWithText("medium left 75°").assertExists()
        compose.onNodeWithText(curveDistance(240.0)).assertExists()
    }

    @Test
    fun `the elevation ahead with its highest point`() {
        val profile = ElevationProfile.fromGpx(track)!!
        compose.setContent { IvanDarkTheme { ElevationCard(profile, 1000.0, reversed = false) } }
        compose.onNodeWithText("next 10 km").assertExists()
        val top = profile.ahead(1000.0, false, 10_000.0).maxOf { it.second }
        assertTrue(top > 600, "climbing: $top")
        compose.onNodeWithText("${kotlin.math.round(top).toInt()} m").assertExists()

    }

    @Test
    fun `waypoint and location dialogs`() {
        var closed = 0
        compose.setContent {
            IvanDarkTheme {
                WaypointDialog(Waypoint(46.0, 14.0, "Camp_Site", "Water and showers"), "2.5 km ahead") { closed++ }
            }
        }
        compose.onNodeWithText("Camp Site").assertExists()
        compose.onNodeWithText("Water and showers").assertExists()
        compose.onNodeWithText(coords(46.0, 14.0)).assertExists()
        compose.onNodeWithText("Close").performClick()
        assertTrue(closed == 1)
    }

    @Test
    fun `the location dialog says how far it is, along the track ahead or behind`() {
        var behind by androidx.compose.runtime.mutableStateOf(false)
        compose.setContent {
            IvanDarkTheme { LocationInfoDialog(46.1, 14.2, 1200.0, if (behind) -300.0 else 1500.0, 45.0) {} }
        }
        compose.onNodeWithText("Straight line: 1.2 km").assertExists()
        compose.onNodeWithText("Along the track: 1.5 km ahead").assertExists()
        compose.onNodeWithText("50 m from the track", substring = true).assertExists()
        behind = true
        compose.onNodeWithText("Along the track: 300 m behind").assertExists()
    }
}
