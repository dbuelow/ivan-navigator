package app.ivan.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import app.ivan.core.gpx.GpxFile
import app.ivan.core.gpx.Waypoint
import app.ivan.download.CatalogState
import app.ivan.gpx.GpxRepository
import app.ivan.map.MapStorage
import app.ivan.module.IvanModule
import app.ivan.module.ui.IvanDarkTheme
import app.ivan.module.ui.IvanIcons
import app.ivan.module.ui.LinkRow
import app.ivan.module.ui.contrast
import app.ivan.module.ui.km
import app.ivan.settings.Settings
import app.ivan.testing.ScreenTest
import app.ivan.testing.TestHost
import app.ivan.testing.straightTrack
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** The ☰ menu: start page with or without a followed track, the track list, and the modules. */
class MenuScreenTest : ScreenTest() {
    private val app = RuntimeEnvironment.getApplication()
    private val dir = File(app.filesDir, "gpx")
    private fun entry(name: String, tracks: List<String>, waypoints: Int = 0) = GpxRepository.Entry(
        File(dir, "$name.gpx"),
        GpxFile(null, tracks.map { straightTrack(n = 21, stepM = 500.0, name = it) }, List(waypoints) { Waypoint(46.0, 14.0, "W$it", null) }),
    )
    private val act = entry("ACT Slovenia", listOf("Day 1", "Day 2", "Day 3"))
    private val tet = entry("TET Croatia", listOf("TET Croatia"), waypoints = 2)

    /** A module with controls under its row and, if [list], a list page. */
    private class Mod(override val id: String, override val title: String, private val list: Boolean, val warning: String? = null, override val debug: Boolean = false, override val displayTitle: String? = null) : IvanModule() {
        override val description = "$title does things"
        override val icon: ImageVector get() = IvanIcons.Power
        override fun disableWarning() = warning
        override val detailTitle get() = if (list) "$title list" else null
        @Composable override fun Inline(host: app.ivan.module.ModuleHost, openDetail: () -> Unit) {
            androidx.compose.material3.Text("$title controls")
            if (list) LinkRow("$title list", null, openDetail)
        }
        @Composable override fun Detail(host: app.ivan.module.ModuleHost) { androidx.compose.material3.Text("$title list content") }
        @Composable override fun DisplaySettings(host: app.ivan.module.ModuleHost) { androidx.compose.material3.Text("$title switches") }
    }
    private val recorder = Mod("rec", "Recorder", list = true, warning = "A recording is running.")
    private val clock = Mod("clock", "Clock", list = false)
    private val gauge = Mod("gauge", "Gauge", list = false, displayTitle = "Gauge values")
    private val debugMod = Mod("dbg", "Debugger", list = true, debug = true)

    var page by mutableStateOf(MenuPage.ROOT)
    var entries by mutableStateOf(listOf(act, tet))
    var hidden by mutableStateOf(emptySet<String>())
    var activeKey by mutableStateOf<String?>(null)
    var reversed by mutableStateOf(false)
    var continuing by mutableStateOf<List<String>?>(null)
    var progress by mutableStateOf<TrackProgress?>(null)
    var enabled by mutableStateOf(emptyList<IvanModule>())
    var openId by mutableStateOf<String?>(null)
    private val developer = mutableStateOf(false)
    var summary by mutableStateOf<TrackSummary?>(null)
    val log = mutableListOf<String>()
    var dismissed = false
    var maps by mutableStateOf(emptyList<MapStorage.MapEntry>())
    var overviews by mutableStateOf(emptyList<MapStorage.OverviewEntry>())

    private fun menu() = compose.setContent {
        IvanDarkTheme {
            MenuSheet(
                page, { page = it }, { dismissed = true }, entries, hidden, activeKey, reversed, continuing,
                TrackActions(
                    onImport = { log += "import" },
                    onToggle = { keys, visible -> hidden = if (visible) hidden - keys.toSet() else hidden + keys },
                    onZoomTo = { log += "zoom" },
                    onDelete = { e -> entries = entries - e; log += "delete ${e.title}" },
                    onReverse = { reversed = !reversed },
                    onSimulate = null,
                ),
                summary = summary, progress = progress, maps = maps, onAddMaps = {}, onRemoveMap = {}, settings = Settings(app),
                onReload = {}, onPickDem = {},
                downloads = DownloadUi(
                    emptyList(), CatalogState(CoroutineScope(Dispatchers.Main), { emptyList() }, Dispatchers.Main), emptyMap(), emptyMap(), emptyMap(), {}, {}, {}, {}, {}, {},
                    overviews = overviews, onRemoveOverview = { o -> overviews = overviews - o; log += "remove ${o.name}" },
                ),
                modules = ModulesUi(listOf(recorder, clock, debugMod), enabled, TestHost(app), openId, { openId = it },
                    { m, on -> enabled = if (on) enabled + m else enabled - m }, developer),
            )
        }
    }

    /** A phone in portrait: the terrain button below the map's name; with room for both beside it (review 23, B5). */
    @Test
    fun `a map's name keeps its room on a narrow screen and with a large font`() {
        maps = listOf(MapStorage.MapEntry("file:a", "Bosnia-Herzegovina_oam.osm.map", 300_000_000, null, doubleArrayOf(42.5, 15.7, 45.2, 19.6)))
        page = MenuPage.MAPS
        menu()
        val name = compose.onNodeWithText("Bosnia-Herzegovina")
        fun cut() = mutableListOf<androidx.compose.ui.text.TextLayoutResult>().also {
            name.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!.invoke(it)
        }.single().isLineEllipsized(0)
        assertEquals(false, cut())
        val terrain = compose.onNodeWithText("Terrain ·", substring = true)
        assertTrue(terrain.fetchSemanticsNode().boundsInRoot.top >= name.fetchSemanticsNode().boundsInRoot.bottom)
        compose.onNodeWithContentDescription("Remove map").performClick()
        terrain.assertDoesNotExist()
        compose.onNodeWithText("Remove").assertExists()
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w600dp-h960dp-xhdpi")
    fun `with room the terrain button stands beside the map's name`() {
        maps = listOf(MapStorage.MapEntry("file:a", "Slovenia.map", 300_000_000, null, doubleArrayOf(45.4, 13.3, 46.9, 16.6)))
        page = MenuPage.MAPS
        menu()
        val name = compose.onNodeWithText("Slovenia").fetchSemanticsNode().boundsInRoot
        assertTrue(compose.onNodeWithText("Terrain ·", substring = true).fetchSemanticsNode().boundsInRoot.left > name.right)
    }

    @Test
    fun `not on a track the start page leads to the track list, which shows the track ridden on`() {
        menu()
        compose.onNodeWithText("Not on a track").assertExists()
        compose.onNodeWithText("Ivan picks a shown track up as soon as you ride onto it").performClick()
        assertEquals(MenuPage.TRACKS, page)
        compose.onNodeWithText("3 tracks", substring = true).assertExists()
        compose.onNodeWithText("Long-press a file to delete it.", substring = true).assertExists()
        compose.onNodeWithText("ACT Slovenia", useUnmergedTree = true).performClick() // opens the file
        compose.onNodeWithText("Day 2").assertExists()
        // Ivan picked Day 2: the closed file says so
        activeKey = "ACT Slovenia.gpx#1"
        compose.onNodeWithText("ACT Slovenia", useUnmergedTree = true).performClick()
        compose.onNodeWithText("On track: Day 2").assertExists()

        // Back to the start page: the stage with its file
        page = MenuPage.ROOT
        // No position on it yet: not "on track"
        compose.onNodeWithText("LAST TRACK · WAITING FOR GPS").assertExists()
        compose.onNodeWithText("ON TRACK").assertDoesNotExist()
        compose.onNodeWithText("Day 2").assertExists()
        compose.onNodeWithText("ACT Slovenia · 10 km", substring = true).assertExists()
        compose.onNodeWithText("Waiting for the\nposition on the track").assertExists()
        compose.onNodeWithText("Stop").assertDoesNotExist()
    }

    @Test
    fun `the start page says what continues at the end, how far off the track one is, and reverses`() {
        activeKey = "TET Croatia.gpx#0"
        menu()
        compose.onNodeWithText("TET Croatia").assertExists()
        compose.onNodeWithText("10 km · 2 waypoints").assertExists()
        compose.onNodeWithText("Reverse").performClick()
        compose.onNodeWithText("LAST TRACK · WAITING FOR GPS").assertExists()
        progress = TrackProgress(0.0, 10000.0)
        compose.onNodeWithText("ON TRACK · REVERSED").assertExists()

        continuing = listOf("Day 1", "Day 2")
        compose.onNodeWithText("At the end, continues on Day 1, Day 2").assertExists()
        continuing = emptyList()
        compose.onNodeWithText("No shown track continues at its end").assertExists()

        progress = TrackProgress(1000.0, 9000.0, offTrackM = 87.0)
        compose.onNodeWithText("OFF TRACK · 85 M BACK").assertExists()
        progress = TrackProgress(1000.0, 9000.0)
        compose.onNodeWithText("ON TRACK · REVERSED").assertExists()

        compose.onNodeWithContentDescription("Close menu").performClick()
        assertTrue(dismissed)
    }

    @Test
    fun `a module has its switches in Display only while it is on`() {
        page = MenuPage.DISPLAY
        enabled = listOf(clock)
        menu()
        compose.onNodeWithText("Gauge switches").assertDoesNotExist()
        compose.onNodeWithText("Clock switches").assertDoesNotExist() // has no section
        enabled = listOf(clock, gauge)
        compose.onNodeWithText("Gauge switches").performScrollTo().assertExists()
        compose.onNodeWithText("Clock switches").assertDoesNotExist()
    }

    @Test
    fun `tracks are shown and hidden per file and per track, deleted after a long press, imported with the button`() {
        page = MenuPage.TRACKS
        menu()
        // A file's On map switches all of its tracks
        compose.onAllNodesWithText("On map")[0].performClick()
        assertEquals(setOf("ACT Slovenia.gpx#0", "ACT Slovenia.gpx#1", "ACT Slovenia.gpx#2"), hidden)
        compose.onNodeWithText("Off map").performClick()
        assertTrue(hidden.isEmpty())
        compose.onNodeWithText("ACT Slovenia", useUnmergedTree = true).performClick() // opens the file
        // File, Day 1, Day 2, Day 3, TET Croatia
        assertEquals(5, compose.onAllNodesWithText("On map").fetchSemanticsNodes().size)
        compose.onAllNodesWithText("On map")[2].performClick()
        assertEquals(setOf("ACT Slovenia.gpx#1"), hidden)
        // Screen readers hear that only some tracks of the file are on the map
        compose.onNodeWithText("On map 2/3").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "partly shown"))
        compose.onAllNodesWithText("On map")[1].assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "shown"))
        compose.onNodeWithText("Off map").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "hidden")).performClick()
        assertTrue(hidden.isEmpty())
        // Every row has Info
        assertEquals(5, compose.onAllNodesWithText("Info").fetchSemanticsNodes().size)

        compose.onNodeWithText("TET Croatia", useUnmergedTree = true).performTouchInput { longClick() }
        compose.onNodeWithText("Delete this file?").assertExists()
        compose.onNodeWithText("Delete").performClick()
        assertEquals(listOf("delete TET Croatia"), log)
        compose.onNodeWithText("Import").performClick()
        assertEquals("import", log.last())

        entries = emptyList()
        compose.onNodeWithText("No tracks yet", substring = true).assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(MenuPage.ROOT, page)
        compose.onNodeWithText("Import a GPX or ZIP file").assertExists()
    }

    @Test
    fun `info of a file and of a track, with their On map switch`() {
        page = MenuPage.TRACKS
        menu()
        compose.onNodeWithContentDescription("Info about ACT Slovenia").performClick()
        compose.onNodeWithText("GPX FILE").assertExists()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("TRACK POINTS").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("ACT Slovenia.gpx").assertExists()
        compose.onNodeWithText("30 km").assertExists()
        compose.onNodeWithText("63").assertExists() // 3 × 21 points
        compose.onNodeWithText("No elevation in the file").assertExists()
        // The panel's own switch: all tracks of the file
        compose.onNode(hasText("On map") and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        assertEquals(3, hidden.size)
        compose.onNode(hasText("Off map") and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        assertTrue(hidden.isEmpty())
        compose.onNodeWithContentDescription("Close").performClick()
        compose.onNodeWithText("GPX FILE").assertDoesNotExist()

        compose.onNodeWithText("ACT Slovenia", useUnmergedTree = true).performClick()
        compose.onNodeWithContentDescription("Info about Day 2").performClick()
        compose.onNodeWithText("TRACK").assertExists()
        compose.onNodeWithText("Track 2 of 3 in ACT Slovenia").assertExists()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("A → B · 10 km").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("No track on the map").assertExists()
        compose.onNode(hasText("On map") and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        assertEquals(setOf("ACT Slovenia.gpx#1"), hidden)
        compose.onNodeWithText("– (not on the map)").assertExists()
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w960dp-h540dp-xhdpi")
    fun `in landscape the buttons sit beside the names at the same place on every row`() {
        page = MenuPage.TRACKS
        menu()
        compose.onNodeWithText("ACT Slovenia", useUnmergedTree = true).performClick()
        val maps = compose.onAllNodesWithText("On map").fetchSemanticsNodes().map { it.boundsInRoot }
        val infos = compose.onAllNodesWithText("Info").fetchSemanticsNodes().map { it.boundsInRoot }
        assertEquals(1, maps.map { it.right }.distinct().size, "On map: one column $maps")
        assertEquals(1, infos.map { it.right }.distinct().size, "Info: one column")
        assertEquals(1, maps.map { it.width }.distinct().size, "On map: one width")
        // Beside the name, not under it
        val name = compose.onNodeWithText("TET Croatia").fetchSemanticsNode().boundsInRoot
        assertTrue(maps.last().top < name.bottom && maps.last().bottom > name.top)
    }

    @Test
    fun `many tracks can be searched and filtered`() {
        entries = listOf(act, tet, entry("ACT Bosnia", listOf("Day 1", "Day 2", "Day 3")))
        hidden = setOf("TET Croatia.gpx#0")
        page = MenuPage.TRACKS
        menu()
        compose.onNodeWithText("All 7").assertExists()
        compose.onAllNodesWithText("Off map")[0].performClick() // the filter chip
        compose.onNodeWithText("TET Croatia").assertExists()
        compose.onNodeWithText("ACT Slovenia").assertDoesNotExist()
        compose.onNodeWithText("All 7").performClick()
        compose.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("bosnia")
        compose.onNodeWithText("ACT Bosnia").assertExists()
        compose.onNodeWithText("TET Croatia").assertDoesNotExist()
        compose.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("xyz")
        compose.onNodeWithText("No track matches.").assertExists()
    }

    private fun row(title: String) = compose.onNode(hasText(title) and isToggleable())

    @Test
    fun `a module's row is its switch, its controls and list link show below it while on, switching off can ask first`() {
        page = MenuPage.MODULES
        menu()
        compose.onNodeWithText("Clock").performClick()
        assertEquals(listOf<IvanModule>(clock), enabled)
        row("Clock").assertIsOn()
        compose.onNodeWithText("Clock controls").assertExists()
        compose.onNodeWithText("Recorder controls").assertDoesNotExist()

        compose.onNodeWithText("Recorder").performClick()
        compose.onNodeWithText("Recorder controls").assertExists()
        compose.onNodeWithText("Recorder list").performClick()
        assertEquals(MenuPage.MODULE, page); assertEquals("rec", openId)
        compose.onNodeWithText("Recorder list content").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(MenuPage.MODULES, page)

        compose.onNodeWithText("Recorder").performClick()
        compose.onNodeWithText("Switch off “Recorder”?").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        assertTrue(recorder in enabled)
        compose.onNodeWithText("Recorder").performClick()
        compose.onNodeWithText("Switch off").performClick()
        assertTrue(recorder !in enabled)
        row("Recorder").assertIsOff()
        compose.onNodeWithText("Recorder controls").assertDoesNotExist()

        // Its list page while it is off (e.g. switched off elsewhere)
        page = MenuPage.MODULE
        compose.onNodeWithText("This module is off.").assertExists()
        openId = "gone"
        compose.onNodeWithText("This module is not available.").assertExists()
    }

    @Test
    fun `debug modules sit in the Developer section, collapsed until opened`() {
        page = MenuPage.MODULES
        menu()
        compose.onNodeWithText("Developer").assertExists()
        compose.onNodeWithText("For field tests – not needed for riding").assertExists()
        compose.onNodeWithText("Debugger").assertDoesNotExist()
        compose.onNodeWithText("Developer").performClick()
        compose.onNodeWithText("Debugger").performScrollTo().performClick()
        assertEquals(listOf<IvanModule>(debugMod), enabled)
        compose.onNodeWithText("For field tests – not needed for riding · 1 on").assertExists()
        compose.onNodeWithText("Developer").performClick()
        compose.onNodeWithText("Debugger").assertDoesNotExist()
        // The state is kept outside the page (the menu's state): open again after leaving the page
        developer.value = true
        compose.onNodeWithText("Debugger").assertExists()
    }

    @Test
    fun `the sections and About open from the start page, Display holds the map and riding options`() {
        menu()
        // The day/night shortcut shows the mode in use and steps through day, night, auto
        val night = Settings(app).nightMode
        compose.onNodeWithText(nightLabel(night)).performScrollTo().performClick()
        assertEquals(nextNightMode(night), Settings(app).nightMode)
        compose.onNodeWithText(nightLabel(nextNightMode(night))).assertExists()
        compose.onNodeWithText("Display").performScrollTo().performClick()
        assertEquals(MenuPage.DISPLAY, page)
        val before = Settings(app).highContrast
        compose.onNodeWithText("High contrast").performScrollTo().performClick()
        assertEquals(!before, Settings(app).highContrast)
        compose.onNodeWithText("Map size").assertExists()
        compose.onNodeWithText("Compass when standing").performScrollTo().assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(MenuPage.ROOT, page)
        compose.onNodeWithText("Maps & terrain").performScrollTo().performClick()
        assertEquals(MenuPage.MAPS, page)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Modules").performScrollTo().performClick()
        assertEquals(MenuPage.MODULES, page)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Tracks").performScrollTo().performClick()
        assertEquals(MenuPage.TRACKS, page)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithContentDescription("About Ivan").performClick()
        assertEquals(MenuPage.ABOUT, page)
    }

    @Test
    fun `the maps page lists the world overviews with their credits and removes one`() {
        page = MenuPage.MAPS
        menu()
        compose.onNodeWithText("World overview").assertDoesNotExist()
        overviews = listOf(
            MapStorage.OverviewEntry("OAM-World-1-9-J80.mbtiles", 1_561_000_000, 1, 9),
            MapStorage.OverviewEntry("Own_overview.mbtiles", 20_000_000, 2, 6),
        )
        compose.onNodeWithText("World overview · zoom 1–9").performScrollTo().assertExists()
        compose.onNodeWithText("1.6 GB · in use").assertExists()
        compose.onNodeWithText("Own overview · zoom 2–6").assertExists() // added by hand: its file name
        compose.onNodeWithText("Michael Bechtold", substring = true).performScrollTo().assertExists()
        compose.onAllNodesWithContentDescription("Remove overview")[1].performClick()
        compose.onNodeWithText("Remove").performClick()
        assertEquals(listOf("remove Own_overview.mbtiles"), log)
        compose.onNodeWithText("Own overview · zoom 2–6").assertDoesNotExist()
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w960dp-h540dp-xhdpi")
    fun `on a wide screen the sections sit beside the open one, without back buttons`() {
        enabled = listOf(recorder)
        menu()
        compose.onNode(hasText("Ride") and isSelected()).assertExists()
        assertEquals(2, compose.onAllNodesWithText("Not on a track").fetchSemanticsNodes().size) // the section and the card
        compose.onNodeWithText("1 of 3 on").assertExists()
        compose.onNodeWithText("Tracks").performClick()
        assertEquals(MenuPage.TRACKS, page)
        compose.onNode(hasText("Tracks") and isSelected()).assertExists()
        compose.onNodeWithContentDescription("Back").assertDoesNotExist()
        compose.onNodeWithText("Display").performClick()
        compose.onNode(hasText("Display") and isSelected()).assertExists()
        compose.onNodeWithText("Modules").performClick()
        compose.onNodeWithText("Recorder list").performClick()
        assertEquals(MenuPage.MODULE, page)
        // A page below a section keeps its back button; the section stays highlighted
        compose.onNode(hasText("Modules") and isSelected()).assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(MenuPage.MODULES, page)
        compose.onNodeWithText("Ride").performClick()
        assertEquals(MenuPage.ROOT, page)
        compose.onNodeWithContentDescription("Close menu").performClick()
        assertTrue(dismissed)
    }

    private fun summary(share: Double) = TrackSummary(null, null, null, null, null, fuelCount = 0, obstacles = emptyMap(), mapShare = share)

    @Test
    fun `a followed track without a map says so and leads to the download, fuel and obstacles are unknown`() {
        activeKey = "TET Croatia.gpx#0"
        summary = summary(0.0)
        menu()
        compose.onNodeWithText("No map for this track").assertExists()
        compose.onAllNodesWithText("? unknown").fetchSemanticsNodes().let { assertEquals(2, it.size) }
        compose.onNodeWithText("None near the track").assertDoesNotExist()
        compose.onNodeWithText("Download maps").performScrollTo().performClick()
        assertEquals(MenuPage.DOWNLOAD, page)

        page = MenuPage.ROOT
        summary = summary(0.4)
        compose.onNodeWithText("The maps cover 40 % of the track").assertExists()
        compose.onNodeWithText("None near the track").performScrollTo().assertExists()
        summary = summary(0.99)
        compose.onNodeWithText("No map for this track").assertDoesNotExist()
        compose.onNodeWithText("The maps cover", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a sideways swipe turns the menu pages, scrolling and short drags don't`() {
        menu()
        fun swipe(left: Boolean) { compose.onRoot().performTouchInput { if (left) swipeLeft() else swipeRight() }; compose.waitForIdle() }
        for (p in listOf(MenuPage.TRACKS, MenuPage.MAPS, MenuPage.DISPLAY, MenuPage.MODULES, MenuPage.MODULES)) { swipe(left = true); assertEquals(p, page) }
        swipe(left = false); assertEquals(MenuPage.DISPLAY, page)
        compose.onRoot().performTouchInput { swipeUp() }; compose.waitForIdle()
        assertEquals(MenuPage.DISPLAY, page)
        compose.onRoot().performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(-90f, 0f)); advanceEventTime(500); up() }
        compose.waitForIdle(); assertEquals(MenuPage.DISPLAY, page)
        page = MenuPage.DOWNLOAD
        swipe(left = true); assertEquals(MenuPage.DOWNLOAD, page)
        swipe(left = false); assertEquals(MenuPage.MAPS, page)
    }

    @Test
    fun `About names every project with its license and link, and says what Ivan is not liable for`() {
        page = MenuPage.ABOUT
        menu()
        for (name in listOf("OpenAndroMaps", "OpenStreetMap", "Elevate", "Mapsforge")) compose.onNodeWithText(name).assertExists()
        for (license in listOf("CC BY-NC-ND 4.0 (creative", "ODbL)", "CC BY-NC-SA 4.0 (non", "LGPL-3.0")) {
            assertTrue(compose.onAllNodesWithText(license, substring = true).fetchSemanticsNodes().isNotEmpty(), license)
        }
        compose.onNodeWithText("Donate").performScrollTo().performClick()
        compose.onNodeWithText("openandromaps.org/en/donate").assertExists()
        compose.onNodeWithText("at your own risk", substring = true).performScrollTo().assertExists()
        compose.onNodeWithText("do not endorse it", substring = true).assertExists()
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun `About in two columns on a wide screen, without a back button`() {
        page = MenuPage.ABOUT
        menu()
        val ivan = compose.onNodeWithText("Ivan – the navigator").fetchSemanticsNode().boundsInRoot
        val maps = compose.onNodeWithText("OpenAndroMaps").fetchSemanticsNode().boundsInRoot
        assertTrue(maps.left > ivan.right, "$ivan $maps")
    }

    @Test
    fun `the compass needle can only be switched on with the compass`() {
        val sensors = shadowOf(app.getSystemService(android.hardware.SensorManager::class.java))
        sensors.addSensor(org.robolectric.shadows.SensorBuilder.newBuilder().setType(android.hardware.Sensor.TYPE_ROTATION_VECTOR).build())
        Settings(app).apply { compassWhenStanding = false; showCompass = false }
        page = MenuPage.DISPLAY
        menu()
        compose.onNodeWithText("Show compass").performScrollTo().performClick()
        assertFalse(Settings(app).showCompass)
        compose.onNodeWithText("Compass when standing").performClick()
        compose.onNodeWithText("Show compass").performClick()
        assertTrue(Settings(app).showCompass)
        compose.onNodeWithText("Zoom level").performScrollTo().performClick()
        assertTrue(Settings(app).showZoomLevel)
    }
}
