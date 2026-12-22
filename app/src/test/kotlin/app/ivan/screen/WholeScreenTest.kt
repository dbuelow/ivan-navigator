package app.ivan.screen

import android.Manifest
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.ivan.core.GeoPoint
import app.ivan.core.destination
import app.ivan.core.gpx.Waypoint
import app.ivan.core.nav.GpsFix
import app.ivan.gpx.GpxRepository
import app.ivan.location.LocationHub
import app.ivan.location.Navigation
import app.ivan.map.TracksLayer
import app.ivan.module.ui.IvanDarkTheme
import app.ivan.modules.Modules
import app.ivan.settings.NightMode
import app.ivan.settings.Settings
import app.ivan.testing.ScreenTest
import app.ivan.testing.TestDocs
import app.ivan.testing.gpxXml
import app.ivan.testing.writeTinyMap
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.mapsforge.core.model.LatLong
import org.mapsforge.map.android.graphics.AndroidGraphicFactory
import org.mapsforge.map.android.view.MapView
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/** The app's only screen as a whole: map files on the storage, tracks, GPS fixes, menu – wired together as in the app. */
class WholeScreenTest : ScreenTest() {
    private val app = RuntimeEnvironment.getApplication()
    private val incoming: MutableState<Uri?> = mutableStateOf(null)
    private lateinit var root: View
    private var t = 1_000_000L

    /** 3 km north, then a right angle and 1 km east. */
    private val day1 = (0..30).map { 46.0 + it * 100 / 111_195.0 to 14.0 } + (1..10).map { 46.0 + 3000 / 111_195.0 to 14.0 + it * 0.00129 }

    @Before fun setUp() {
        AndroidGraphicFactory.createInstance(app)
        Modules.init(app)
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.POST_NOTIFICATIONS)
        writeTinyMap(File(File(app.getExternalFilesDir(null), "maps"), "Tiny.map"), 45.9, 13.9, 46.2, 14.2)
        File(app.filesDir, "gpx").apply { mkdirs() }.let { File(it, "Day 1.gpx").writeText(gpxXml("Day 1", day1).replace("<trk>", """<wpt lat="46.02" lon="14.0"><name>CAMP_A</name></wpt><trk>""")) }
    }

    @After fun tearDown() {
        Navigation.setShown(emptyList())
        Navigation.select(null, null, false, emptyList())
        Navigation.reset()
    }

    private fun has(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(text: String) = try {
        compose.waitUntil(8_000) { has(text) }
    } catch (e: ComposeTimeoutException) {
        val shown = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes()
            .flatMap { it.config[SemanticsProperties.Text] }.joinToString(" | ")
        throw AssertionError("no \"$text\" on the screen, but: $shown", e)
    }

    private fun show(settings: Settings.() -> Unit = {}) {
        Settings(app).settings()
        compose.setContent { root = LocalView.current; IvanDarkTheme { MapScreen(incoming) } }
        compose.waitUntil(8_000) { find(root) != null }
        compose.waitUntil(8_000) { trackLayer.onMapTap != null }
    }

    /** The buttons go after 10 s – and the test's clock runs fast while it waits: a tap on the map brings them back. */
    private fun dock() {
        compose.runOnIdle { trackLayer.onTap(LatLong(46.0, 14.0), null, null) }
        waitFor("Menu")
    }

    /** Rides along [day1]'s first leg, one fix a second. */
    private fun ride(fromM: Int, toM: Int, north: Boolean = true, sideM: Double = 0.0) {
        for (m in if (north) fromM..toM step 12 else fromM downTo toM step 12) {
            t += 1000
            val p = destination(GeoPoint(46.0 + m / 111_195.0, 14.0), 90.0, sideM)
            Navigation.onFix(GpsFix(p.lat, p.lon, 12.0, if (north) 0.0 else 180.0, 5.0, t, altitudeM = 400.0, receivedAtMs = t))
        }
        compose.waitForIdle()
    }

    /** Rides north from the start until the navigation follows the track (it is indexed in the background); returns where. */
    private fun rideOnto(): Int {
        var m = 100
        while (Navigation.followed.first == null && m < 1200) { ride(m, m); Thread.sleep(20); m += 12 }
        assertEquals("Day 1", Navigation.followed.first?.name)
        ride(m, m + 24)
        return m + 24
    }

    private fun find(v: View): MapView? = v as? MapView ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
    private val mapView get() = find(root)!!
    private val trackLayer get() = mapView.layerManager.layers.first { it is TracksLayer } as TracksLayer

    @Test
    fun `riding onto a shown track Ivan follows it, warns about the wrong direction and reverses it`() {
        show { showSpeed = true; showStatusLine = true; elevationCard = true }
        val m = rideOnto()
        assertTrue(has("Now on: Day 1"))
        assertTrue(has("left"), "remaining distance")
        // Towards the curve at 3 km
        ride(m + 12, 2300)
        assertTrue(has("medium right"))
        assertTrue(has("400 m"), "altitude in the status line")
        // Back again: against the direction followed
        ride(2290, 1500, north = false)
        assertTrue(has("Wrong direction"))
        compose.onNodeWithText("Reverse track").performClick()
        compose.waitUntil(10_000) { Navigation.followed.second }
        ride(1490, 1300, north = false)
        compose.onNodeWithText("Wrong direction").assertDoesNotExist()
        // Off the track
        ride(1290, 1000, north = false, sideM = 200.0)
        assertTrue(LocationHub.state.value!!.match!!.offTrack)
    }

    @Test
    @Config(qualifiers = "w960dp-h540dp-land-xhdpi")
    fun `the split view shows the guide beside the map while a track is followed`() {
        show { splitView = true; colorBySurface = true; nightMode = NightMode.AUTO }
        rideOnto()
        val map = mapView
        assertTrue(map.width in 1 until root.width, "${map.width} of ${root.width}")
        assertEquals(root.height, map.height, "the guide is beside the map, not above it")
    }

    @Test
    fun `dock buttons zoom, turn and centre the map`() {
        show(); dock()
        val zoom = { mapView.model.mapViewPosition.zoomLevel.toInt() }
        val before = zoom()
        compose.onNodeWithContentDescription("Zoom in").performClick()
        compose.waitUntil(5_000) { zoom() == before + 1 }
        compose.onNodeWithContentDescription("Zoom out").performClick()
        compose.waitUntil(5_000) { zoom() == before }
        zoomKeys.tryEmit(1)
        compose.waitUntil(5_000) { zoom() == before + 1 }
        compose.onNodeWithText("Track up").performClick()
        waitFor("North up")
        compose.onNodeWithText("North up").performClick()
        waitFor("Track up")
        assertEquals("Track-up turns the map once you ride (GPS course)", ShadowToast.getTextOfLatestToast())
        compose.onNodeWithText("Center").performClick()
    }

    @Test
    fun `a waypoint and any place on the map show their details`() {
        show()
        rideOnto()
        val layer = trackLayer
        compose.runOnIdle { layer.onWaypointTap!!.invoke(Waypoint(46.02, 14.0, "CAMP_A", "quiet")) }
        waitFor("CAMP A")
        compose.onNodeWithText("quiet").assertExists()
        waitFor("away (straight line)")
        compose.onNodeWithText("Close").performClick()
        compose.runOnIdle { layer.onLongPress(LatLong(46.018, 14.0), null, null) }
        waitFor("Straight line:")
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Along the track:", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithText("Straight line:", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a shared GPX is imported and shown, a broken one says why not`() {
        val docs = File(app.cacheDir, "docs").apply { mkdirs() }
        TestDocs.register(docs)
        File(docs, "Trip.gpx").writeText(gpxXml("Trip", listOf(46.1 to 14.1, 46.12 to 14.1)))
        File(docs, "Bad.gpx").writeText("<gpx><trk>")
        show()
        incoming.value = TestDocs.uri("Trip.gpx")
        compose.waitUntil(10_000) { ShadowToast.getTextOfLatestToast() == "Imported: Trip" }
        assertEquals(46.11, mapView.model.mapViewPosition.center.latitude, 0.005, "the map shows it")
        incoming.value = TestDocs.uri("Bad.gpx")
        compose.waitUntil(10_000) { ShadowToast.getTextOfLatestToast()?.startsWith("No valid GPX file") == true }
    }

    @Test
    fun `the menu shows tracks, maps and modules of this screen, hiding a track takes it off the map`() {
        show(); dock()
        compose.onNodeWithText("Menu").performClick()
        waitFor("1 file · 1 track")
        waitFor("1 map")
        compose.onNodeWithText("1 file · 1 track").performClick()
        waitFor("On map")
        compose.onNode(hasText("On map") and hasStateDescription("shown")).performClick()
        compose.waitUntil(5_000) { GpxRepository(app).hiddenKeys() == setOf("Day 1.gpx#0") }
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Maps & terrain").performClick()
        waitFor("Tiny")
        compose.onNodeWithText("0 MB").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithContentDescription("Close menu").performClick()
        dock()
    }

    @Test
    fun `without a map the welcome screen comes up`() {
        File(app.getExternalFilesDir(null), "maps").deleteRecursively()
        compose.setContent { root = LocalView.current; IvanDarkTheme { MapScreen(incoming) } }
        waitFor("Choose a region")
        assertFalse(compose.onAllNodesWithText("Track up").fetchSemanticsNodes().isNotEmpty())
    }
}
