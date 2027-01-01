package app.ivan.screen

import android.Manifest
import android.net.Uri
import android.view.MotionEvent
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
import app.ivan.core.nav.NavigationEngine
import app.ivan.gpx.GpxRepository
import app.ivan.location.LocationHub
import app.ivan.location.Navigation
import app.ivan.map.TracksLayer
import app.ivan.map.writeTinyOverview
import app.ivan.module.ui.IvanDarkTheme
import app.ivan.modules.Modules
import app.ivan.settings.NightMode
import app.ivan.settings.PanelSide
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
import org.mapsforge.map.scalebar.MapScaleBar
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
        Settings(app).safetyNoticeSeen = true
        Modules.init(app)
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.POST_NOTIFICATIONS)
        writeTinyMap(File(File(app.getExternalFilesDir(null), "maps"), "Tiny.map"), 45.9, 13.9, 46.2, 14.2)
        File(app.filesDir, "gpx").apply { mkdirs() }.let { File(it, "Day 1.gpx").writeText(gpxXml("Day 1", day1).replace("\"/>", "\"><ele>400</ele></trkpt>").replace("<trk>", """<wpt lat="46.02" lon="14.0"><name>CAMP_A</name></wpt><trk>""")) }
    }

    @After fun tearDown() {
        Navigation.setShown(emptyList())
        Navigation.select(null, null, false, emptyList())
        Navigation.reset()
    }

    private fun has(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    /** Of the text itself – the panel as a whole is one button. */
    private fun bounds(text: String) = compose.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().first().boundsInRoot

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
        // One panel at the top: clock, below it speed and the track side by side; the map lies under it
        waitFor("km/h")
        val status = bounds("⛰"); val left = bounds("left"); val speed = bounds("km/h")
        assertTrue(status.left < root.width * 0.5f && status.top < root.height * 0.1f, "clock line top left: $status of ${root.width}")
        assertTrue(speed.top >= status.bottom && left.top >= status.bottom, "speed and distance below it: $speed, $left, $status")
        assertTrue(mapView.height < root.height && mapView.width == root.width, "the map below the panel")
        waitFor("next ") // elevation profile, also on a phone in portrait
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
    fun `a tap extends the panel and the map moves beside it, compact it lies on the map`() {
        show { showSpeed = true; colorBySurface = true; nightMode = NightMode.AUTO }
        rideOnto()
        waitFor("km/h")
        val map = mapView
        assertEquals(root.width, map.width, "compact: on the map")
        compose.onNodeWithText("km/h", substring = true).performClick()
        compose.waitUntil(5_000) { map.width < root.width }
        assertTrue(Settings(app).panelExtended, "kept for the next start")
        assertEquals(map, mapView, "the same view, not a new one"); assertEquals(root.height, map.height)
        assertTrue(has("done"), "more detail")
        compose.onNodeWithText("km/h", substring = true).performClick()
        compose.waitUntil(5_000) { map.width == root.width }
    }

    private fun side(side: PanelSide, extended: Boolean) {
        show { showSpeed = true; showStatusLine = true; showZoomLevel = true; setPanelSide(landscape = true, side); panelExtended = extended }
        rideOnto()
        waitFor("km/h")
    }

    @Test
    @Config(qualifiers = "w960dp-h540dp-land-xhdpi")
    fun `panel at the bottom - the dock comes above it`() {
        side(PanelSide.BOTTOM, extended = false); dock()
        assertEquals(root.width, mapView.width); assertTrue(mapView.height < root.height)
        assertTrue(bounds("km/h").top > mapView.height, "below the map")
        assertTrue(bounds("Menu").bottom <= mapView.height, "dock on the map: ${bounds("Menu")}, ${mapView.height}")
    }

    @Test
    @Config(qualifiers = "w960dp-h540dp-land-xhdpi")
    fun `panel at the right - scale bar and zoom level move to the left`() {
        side(PanelSide.RIGHT, extended = true)
        assertTrue(bounds("km/h").left > mapView.width)
        compose.waitUntil(5_000) { mapView.mapScaleBar.scaleBarPosition == MapScaleBar.ScaleBarPosition.BOTTOM_LEFT }
        compose.mainClock.autoAdvance = false
        zoomKeys.tryEmit(-1)
        compose.mainClock.advanceTimeBy(300)
        assertTrue(bounds("Zoom").right < root.width * 0.3f, "at the left edge")
    }

    @Test
    fun `dock buttons zoom, turn and centre the map`() {
        // Standing, whatever another test rode before
        LocationHub.publish(NavigationEngine().update(GpsFix(46.0, 14.0, 0.0, null, 5.0, t)))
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
    fun `zooming with the keys shows the level for a moment, only if switched on`() {
        show { showZoomLevel = true }
        val before = mapView.model.mapViewPosition.zoomLevel.toInt()
        compose.mainClock.autoAdvance = false // the time shown is over at once otherwise
        zoomKeys.tryEmit(-1)
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Zoom").assertExists()
        compose.onNodeWithText("${before - 1}").assertExists()
        assertTrue(bounds("Zoom").left > root.width * 0.7f, "at the right edge")
        compose.mainClock.advanceTimeBy(ZOOM_BADGE_MS)
        compose.onNodeWithText("Zoom").assertDoesNotExist()
    }

    @Test
    fun `without the switch zooming with the keys shows nothing`() {
        show()
        val before = mapView.model.mapViewPosition.zoomLevel.toInt()
        zoomKeys.tryEmit(-1)
        compose.waitUntil(5_000) { mapView.model.mapViewPosition.zoomLevel.toInt() == before - 1 }
        compose.waitForIdle()
        compose.onNodeWithText("Zoom").assertDoesNotExist()
    }

    @Test
    fun `turning with two fingers turns the map as far as the fingers`() {
        show()
        val map = mapView
        val r = 200.0
        fun event(action: Int, deg: Double): MotionEvent {
            val rad = Math.toRadians(deg); val cx = map.width / 2f; val cy = map.height / 2f
            val props = Array(2) { i -> MotionEvent.PointerProperties().apply { id = i } }
            val at = Array(2) { i -> MotionEvent.PointerCoords().apply { val s = if (i == 0) 1 else -1; x = cx + (s * r * Math.cos(rad)).toFloat(); y = cy + (s * r * Math.sin(rad)).toFloat() } }
            return MotionEvent.obtain(0, 0, action, 2, props, at, 0, 0, 1f, 1f, 0, 0, 0, 0)
        }
        compose.runOnIdle {
            map.touchGestureHandler.onTouchEvent(event(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 0.0))
            for (d in 1..75) map.touchGestureHandler.onTouchEvent(event(MotionEvent.ACTION_MOVE, d.toDouble()))
        }
        // Mapsforge starts turning after 15°, from then on degree by degree – however quickly the events follow
        assertEquals(60f, map.mapRotation.degrees, 1.5f)
    }

    @Test
    @Config(qualifiers = "w960dp-h540dp-land-xhdpi") // the compact panel lies on the map there: its size and so its centre stay
    fun `dragging the map stops following, a shaky tap does not`() {
        show()
        val at = rideOnto()
        fun touch(action: Int, x: Float) = compose.runOnIdle { MotionEvent.obtain(0, 0, action, x, 300f, 0).let { mapView.dispatchTouchEvent(it); it.recycle() } }
        fun centre() = mapView.model.mapViewPosition.center.latitude
        touch(MotionEvent.ACTION_DOWN, 300f); touch(MotionEvent.ACTION_MOVE, 303f); touch(MotionEvent.ACTION_UP, 303f)
        val before = centre()
        ride(at + 12, at + 312)
        assertTrue(centre() > before + 0.001, "still following")
        touch(MotionEvent.ACTION_DOWN, 300f); touch(MotionEvent.ACTION_MOVE, 420f)
        compose.waitForIdle()
        val held = centre()
        ride(at + 324, at + 612)
        assertEquals(held, centre(), 0.0005, "the map stays where the finger holds it")
        touch(MotionEvent.ACTION_UP, 420f)
    }

    @Test
    fun `zoomed out to the overview the position is in the middle, zoomed in it leaves room ahead`() {
        writeTinyOverview(File(File(app.getExternalFilesDir(null), "maps"), "World.mbtiles"))
        show()
        val at = rideOnto()
        fun ahead() = mapView.model.mapViewPosition.center.latitude - LocationHub.state.value!!.display.lat
        compose.waitUntil(5_000) { ahead() > 0.0005 }
        repeat(20) { zoomKeys.tryEmit(-1); compose.waitForIdle() }
        compose.waitUntil(5_000) { mapView.model.mapViewPosition.zoomLevel.toInt() == 2 }
        ride(at + 12, at + 60)
        assertEquals(0.0, ahead(), 0.01)
    }

    @Test
    fun `the safety notice shows once`() {
        show { safetyNoticeSeen = false }
        waitFor("Before you ride")
        compose.onNodeWithText("Understood").performClick()
        compose.waitUntil(5_000) { !has("Before you ride") }
        assertTrue(Settings(app).safetyNoticeSeen)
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
    fun `a place opened before the ride reaches the track shows the way along it once it does`() {
        show()
        val layer = trackLayer
        compose.runOnIdle { layer.onLongPress(LatLong(46.018, 14.0), null, null) }
        waitFor("Close")
        compose.onNodeWithText("Along the track:", substring = true).assertDoesNotExist()
        rideOnto()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Along the track:", substring = true).fetchSemanticsNodes().isNotEmpty() }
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
        compose.onNodeWithText(" kB", substring = true).assertExists()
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
