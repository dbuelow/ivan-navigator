package app.ivan.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.ivan.core.gpx.Track
import app.ivan.core.gpx.TrackPoint
import app.ivan.core.gpx.Waypoint
import app.ivan.core.nav.ElevationProfile
import app.ivan.module.ui.IvanDarkTheme
import app.ivan.module.ui.km
import app.ivan.testing.ScreenTest
import kotlin.test.assertTrue
import org.junit.Test

/** Elevation ahead and the info dialogs. */
class MapCardsScreenTest : ScreenTest() {
    // 20 km north along 14° E, with a climb
    private val track = Track("T", List(201) { TrackPoint(46.0 + it * 0.0009, 14.0, 400.0 + it * 2) })

    @Test
    fun `the elevation ahead with its highest point`() {
        val profile = ElevationProfile.fromGpx(track)!!
        compose.setContent { IvanDarkTheme { ElevationAhead(profile, 1000.0, reversed = false) } }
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
