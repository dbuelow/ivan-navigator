package app.ivan.screen

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.ivan.core.gpx.Track
import app.ivan.core.gpx.TrackPoint
import app.ivan.core.nav.GpsFix
import app.ivan.core.nav.GpsSearchView
import app.ivan.core.nav.NavState
import app.ivan.core.nav.NavigationEngine
import app.ivan.gpx.GpxRepository
import app.ivan.module.ui.IvanDarkTheme
import app.ivan.settings.Settings
import app.ivan.testing.ScreenTest
import app.ivan.ui.distance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment

/** The GPS states on the speed card (full map) and in the guide (split view): what the rider reads. */
class GpsCardsScreenTest : ScreenTest() {
    private val app = RuntimeEnvironment.getApplication()
    private val gps = GpsStatus(app).apply { hasPermission = true; locationOn = true; gpsOk = false }
    private val track = Track("T", List(40) { TrackPoint(46.0 + it * 0.0005, 14.0) })

    private fun riding(speedMps: Double = 15.0, simulated: Boolean = false): NavState {
        val e = NavigationEngine().apply { setTrack(track, false, emptyList()) }
        return e.update(GpsFix(46.005, 14.0, speedMps, 0.0, 4.0, 1_000L, simulated = simulated, altitudeM = 512.0))
    }

    private fun speedCard(nav: NavState? = null) = compose.setContent {
        IvanDarkTheme { Box(Modifier.size(220.dp, 200.dp)) { SpeedCard(nav, gps) } }
    }

    @Test
    fun `speed card - searching with orbit data shows how many of 4 are ready`() {
        gps.search = GpsSearchView(found = 6, ready = 2, bars = 3, weak = false)
        speedCard()
        compose.onNodeWithText("searching …").assertIsDisplayed()
        compose.onNodeWithText("2 of 4 ready").assertIsDisplayed()
    }

    @Test
    fun `speed card - without orbit data signal bars and satellites found, weak signal hint`() {
        gps.search = GpsSearchView(found = 11, ready = null, bars = 1, weak = true)
        speedCard()
        compose.onNodeWithContentDescription("Signal 1 of 4").assertIsDisplayed()
        compose.onNodeWithText("11 satellites found").assertIsDisplayed()
        compose.onNodeWithText("weak signal – clear view of the sky?").assertIsDisplayed()
    }

    @Test
    fun `speed card - lost shows what is found, not orbit data`() {
        gps.lost = true
        gps.search = GpsSearchView(found = 3, ready = 1, bars = 2, weak = false)
        speedCard()
        compose.onNodeWithText("lost").assertIsDisplayed()
        compose.onNodeWithText("3 satellites found").assertIsDisplayed()
    }

    @Test
    fun `speed card - no permission or location off says what to tap`() {
        gps.hasPermission = false
        speedCard()
        compose.onNodeWithText("no permission – tap").assertIsDisplayed()
    }

    @Test
    fun `speed card - a device without a GPS receiver says so`() {
        gps.hasReceiver = false
        speedCard()
        compose.onNodeWithText("not on this device").assertIsDisplayed()
        assertEquals("GPS not on this device", gpsPillText(gps)); assertEquals("No GPS", gpsPillShort(gps))
    }

    @Test
    fun `speed card - position found, then the speed with SIM`() {
        gps.gpsOk = true; gps.justFound = true
        speedCard(riding())
        compose.onNodeWithText("position found").assertIsDisplayed()
        gps.justFound = false
        compose.onNodeWithText("54").assertIsDisplayed()
    }

    @Test
    fun `speed card - simulated ride is marked`() {
        gps.gpsOk = true
        speedCard(riding(simulated = true))
        compose.onNodeWithText("km/h · SIM").assertIsDisplayed()
    }

    private fun guide(nav: NavState?, settings: Settings = Settings(app)) {
        val tracks = TrackController(GpxRepository(app))
        compose.setContent {
            IvanDarkTheme { RideGuide(nav, gps, settings, tracks, emptyList(), { 0f }, Modifier.size(380.dp, 540.dp)) }
        }
    }

    @Test
    fun `guide - searching, the pill and the main card wait for GPS`() {
        gps.search = GpsSearchView(found = 6, ready = 2, bars = 3, weak = false)
        guide(null)
        compose.onNodeWithText("GPS searching · 2 of 4 ready").assertIsDisplayed()
        compose.onNodeWithText("Waiting for GPS").assertIsDisplayed()
    }

    @Test
    fun `guide - location off`() {
        gps.locationOn = false
        guide(null)
        compose.onNodeWithText("GPS location off – tap").assertIsDisplayed()
    }

    @Test
    fun `guide - position found, then the speed in the header`() {
        gps.gpsOk = true; gps.justFound = true
        val settings = Settings(app).apply { showSpeed = true }
        guide(riding(), settings)
        compose.onNodeWithText("GPS position found").assertIsDisplayed()
        gps.justFound = false
        compose.onNodeWithText("54").assertIsDisplayed()
        compose.onNodeWithText(" km/h").assertIsDisplayed()
    }

    @Test
    fun `guide - a narrow pill takes the short form`() {
        gps.search = GpsSearchView(found = 6, ready = 2, bars = 3, weak = false)
        val tracks = TrackController(GpxRepository(app))
        val settings = Settings(app).apply { showStatusLine = true }
        compose.setContent { IvanDarkTheme { RideGuide(null, gps, settings, tracks, emptyList(), { 0f }, Modifier.size(230.dp, 540.dp)) } }
        compose.onNodeWithText("GPS 2 of 4").assertIsDisplayed()
    }

    @Test
    fun `guide - narrow with a large font the short words are shown, the label of the curve is not cut`() {
        val nav = riding().let { n -> n.copy(match = n.match!!.copy(offTrack = true)) }
        gps.gpsOk = true
        val tracks = TrackController(GpxRepository(app))
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.3f)) {
                IvanDarkTheme { RideGuide(nav, gps, Settings(app), tracks, emptyList(), { 0f }, Modifier.size(256.dp, 340.dp)) }
            }
        }
        compose.onNodeWithText("Obstacle").assertIsDisplayed()
        compose.onNodeWithText("Climb").assertIsDisplayed()
        val number = compose.onNodeWithText(distance(nav.match!!.distanceToTrackM)).fetchSemanticsNode().boundsInRoot
        val label = compose.onNodeWithText("to the track").fetchSemanticsNode().boundsInRoot
        assertTrue("under the number: $label, $number", label.top >= number.top + number.height / 2)
    }

    @Test
    fun `short pill texts`() {
        assertEquals("GPS 2 of 4", gpsPillShort(gps.apply { search = GpsSearchView(6, 2, 3, false) }))
        assertEquals("GPS found", gpsPillShort(gps.apply { justFound = true }))
        gps.justFound = false
        assertEquals("GPS off – tap", gpsPillShort(gps.apply { locationOn = false }))
        assertEquals("GPS – tap", gpsPillShort(gps.apply { hasPermission = false }))
    }
}
