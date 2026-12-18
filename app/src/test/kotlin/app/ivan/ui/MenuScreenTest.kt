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
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import app.ivan.core.gpx.GpxFile
import app.ivan.core.gpx.Waypoint
import app.ivan.gpx.GpxRepository
import app.ivan.module.IvanModule
import app.ivan.settings.Settings
import app.ivan.testing.ScreenTest
import app.ivan.testing.TestHost
import app.ivan.testing.straightTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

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

    /** A module with a page or a plain switch. */
    private class Mod(override val id: String, override val title: String, private val page: Boolean, val warning: String? = null, override val debug: Boolean = false) : IvanModule() {
        override val description = "$title does things"
        override val icon: ImageVector get() = IvanIcons.Power
        override val hasPage get() = page
        override fun disableWarning() = warning
        @Composable override fun Page(host: app.ivan.module.ModuleHost) { androidx.compose.material3.Text("$title page content") }
    }
    private val recorder = Mod("rec", "Recorder", page = true, warning = "A recording is running.")
    private val clock = Mod("clock", "Clock", page = false)
    private val debugMod = Mod("dbg", "Debugger", page = true, debug = true)

    var page by mutableStateOf(MenuPage.ROOT)
    var entries by mutableStateOf(listOf(act, tet))
    var hidden by mutableStateOf(emptySet<String>())
    var activeKey by mutableStateOf<String?>(null)
    var reversed by mutableStateOf(false)
    var continuing by mutableStateOf<List<String>?>(null)
    var progress by mutableStateOf<TrackProgress?>(null)
    var enabled by mutableStateOf(emptyList<IvanModule>())
    var openId by mutableStateOf<String?>(null)
    var summary by mutableStateOf<TrackSummary?>(null)
    val log = mutableListOf<String>()
    var dismissed = false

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
                summary = summary, progress = progress, maps = emptyList(), onAddMaps = {}, onRemoveMap = {}, settings = Settings(app),
                onReload = {}, onPickDem = {},
                downloads = DownloadUi(emptyList(), CatalogState(CoroutineScope(Dispatchers.Main), { emptyList() }, Dispatchers.Main), emptyMap(), emptyMap(), emptyMap(), {}, {}, {}, {}, {}, {}),
                modules = ModulesUi(listOf(recorder, clock, debugMod), enabled, TestHost(app), openId, { openId = it },
                    { m, on -> enabled = if (on) enabled + m else enabled - m }),
            )
        }
    }

    @Test
    fun `not on a track the start page leads to the track list, which shows the track ridden on`() {
        menu()
        compose.onNodeWithText("Not on a track").assertExists()
        compose.onNodeWithText("Ivan picks a shown track up as soon as you ride onto it").performClick()
        assertEquals(MenuPage.TRACKS, page)
        compose.onNodeWithText("3 tracks", substring = true).assertExists()
        compose.onNodeWithText("Long-press a file to delete it.", substring = true).assertExists()
        compose.onNodeWithText("ACT Slovenia").performClick() // opens the file
        compose.onNodeWithText("Day 2").assertExists()
        // Ivan picked Day 2: the closed file says so
        activeKey = "ACT Slovenia.gpx#1"
        compose.onNodeWithText("ACT Slovenia").performClick()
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
    fun `tracks are shown and hidden per file and per track, deleted after a long press, imported with the button`() {
        page = MenuPage.TRACKS
        menu()
        // A file's On map switches all of its tracks
        compose.onAllNodesWithText("On map")[0].performClick()
        assertEquals(setOf("ACT Slovenia.gpx#0", "ACT Slovenia.gpx#1", "ACT Slovenia.gpx#2"), hidden)
        compose.onNodeWithText("Off map").performClick()
        assertTrue(hidden.isEmpty())
        compose.onNodeWithText("ACT Slovenia").performClick() // opens the file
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

        compose.onNodeWithText("TET Croatia").performTouchInput { longClick() }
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

        compose.onNodeWithText("ACT Slovenia").performClick()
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
        compose.onNodeWithText("ACT Slovenia").performClick()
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

    @Test
    fun `a module with a page opens it, a plain one switches on its tile, switching off can ask first`() {
        page = MenuPage.MODULES
        menu()
        compose.onNodeWithText("DEBUG", substring = true).assertExists()
        compose.onNodeWithText("Clock").performClick() // no page: the tile is the switch
        assertEquals(listOf<IvanModule>(clock), enabled)
        compose.onNodeWithContentDescription("Clock").assertIsOn()

        compose.onNodeWithText("Recorder").performClick()
        assertEquals(MenuPage.MODULE, page); assertEquals("rec", openId)
        compose.onNodeWithText("Module is off").assertExists()
        compose.onNodeWithText("Switch on").performClick()
        compose.onNodeWithText("Recorder page content").assertExists()

        compose.onNodeWithContentDescription("Recorder").performClick()
        compose.onNodeWithText("Switch off “Recorder”?").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        assertTrue(recorder in enabled)
        compose.onNodeWithContentDescription("Recorder").performClick()
        compose.onNodeWithText("Switch off").performClick()
        assertTrue(recorder !in enabled)
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(MenuPage.MODULES, page)
        compose.onNodeWithContentDescription("Recorder").assertIsOff()
    }

    @Test
    fun `the settings pages and About open from the start page`() {
        menu()
        compose.onNodeWithText("Cockpit").performScrollTo().performClick()
        assertEquals(MenuPage.COCKPIT, page)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Map style").performScrollTo().performClick()
        assertEquals(MenuPage.MAP_STYLE, page)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Maps & terrain").performScrollTo().performClick()
        assertEquals(MenuPage.MAPS, page)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithContentDescription("About Ivan").performClick()
        assertEquals(MenuPage.ABOUT, page)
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
}
