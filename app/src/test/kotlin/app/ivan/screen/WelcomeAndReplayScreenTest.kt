package app.ivan.screen

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import app.ivan.core.download.CatalogMap
import app.ivan.download.CatalogState
import app.ivan.download.DownloadJob
import app.ivan.download.DownloadRequest
import app.ivan.download.Phase
import app.ivan.location.ReplayControl
import app.ivan.map.MapStorage
import app.ivan.module.ui.IvanDarkTheme
import app.ivan.testing.ScreenTest
import app.ivan.ui.DownloadUi
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Test
import org.robolectric.annotation.Config

/** The first start without a map, and the replay bar on the map. */
class WelcomeAndReplayScreenTest : ScreenTest() {
    private fun downloads(jobs: List<DownloadJob> = emptyList(), overviews: List<MapStorage.OverviewEntry> = emptyList(), fetched: MutableList<String> = mutableListOf()) =
        DownloadUi(jobs, CatalogState(CoroutineScope(Dispatchers.Main), { fetched += it; emptyList() }, Dispatchers.Main), emptyMap(), emptyMap(), emptyMap(), {}, {}, {}, {}, {}, {}, overviews = overviews)

    @Test
    fun `the welcome screen suggests the world overview, its card opens the download page with it open`() {
        val fetched = mutableListOf<String>()
        compose.setContent { IvanDarkTheme { WelcomeScreen({}, downloads(fetched = fetched)) } }
        compose.onNodeWithText("Tip: world overview").performScrollTo().assertExists()
        compose.onNodeWithText("Show").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Download maps").assertExists()
        assertEquals(listOf("world"), fetched, "the overview group is opened (and loaded) at once")
        compose.onNodeWithContentDescription("Back").performClick()
        // The region download opens the page with everything collapsed
        compose.onNodeWithText("Choose a region").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(listOf("world"), fetched)
    }

    @Test
    fun `with an overview installed the card only says so`() {
        val o = MapStorage.OverviewEntry("OAM-World-1-8-J80.mbtiles", 480_000_000, 1, 8)
        compose.setContent { IvanDarkTheme { WelcomeScreen({}, downloads(overviews = listOf(o))) } }
        compose.onNodeWithText("Installed – shown when you zoom far out").performScrollTo().assertExists()
        compose.onNodeWithText("Show").assertDoesNotExist()
    }

    @Test
    fun `without a map the welcome screen offers the download and a map file, the download page opens and closes`() {
        var picked = 0
        compose.setContent { IvanDarkTheme { WelcomeScreen({ picked++ }, downloads()) } }
        compose.onNodeWithText("Let’s get you a map").assertExists()
        compose.onNodeWithText("Choose a region").performScrollTo().performClick()
        compose.onNodeWithText("Download maps").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Let’s get you a map").assertExists()
        compose.onNodeWithText("Pick file").performScrollTo().performClick()
        assertEquals(1, picked)
    }

    @Test
    @Config(qualifiers = "w960dp-h540dp-mdpi")
    fun `a running download shows on the welcome screen, in two columns on the X72`() {
        val job = DownloadJob(DownloadRequest.OamMap(CatalogMap("europe", "Slovenia", "https://example.org/Slovenia.zip", 400, 0)), Phase.DOWNLOADING, 100, 400)
        compose.setContent { IvanDarkTheme { WelcomeScreen({}, downloads(listOf(job))) } }
        compose.onNodeWithText("Downloading Slovenia · 25 %").assertExists()
        compose.onNodeWithText("Show download").assertExists()
        val intro = compose.onNodeWithText("Let’s get you a map").fetchSemanticsNode().boundsInRoot
        val card = compose.onNodeWithText("Download a map").fetchSemanticsNode().boundsInRoot
        assertTrue(card.left > intro.right, "download card right of the intro")
    }

    private val t0 = 1_800_000_000_000
    private val clock = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())

    @Test
    fun `the replay bar shows the ride's time, cycles the speed, jumps on the timeline and stops`() {
        val control = ReplayControl(LongArray(601) { it * 1000L }, LongArray(601) { t0 + it * 1000L }, 1.0)
        var stopped = false
        compose.setContent { IvanDarkTheme { ReplayBar(control, oneRow = false) { stopped = true } } }
        compose.onNodeWithText(clock.format(Instant.ofEpochMilli(t0))).assertExists()
        compose.onNodeWithText("1×").performClick()
        assertEquals(5.0, control.speed)
        compose.onNodeWithText("5×").performClick(); compose.onNodeWithText("20×").performClick()
        assertEquals(1.0, control.speed, "after 20× back to 1×")

        compose.onNode(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).performSemanticsAction(SemanticsActions.SetProgress) { it(0.5f) }
        compose.waitForIdle()
        assertEquals(300_000L, control.positionMs.value)
        compose.onNodeWithText(clock.format(Instant.ofEpochMilli(t0 + 300_000))).assertExists()

        compose.onNodeWithText("Stop replay").performClick()
        assertTrue(stopped)
    }

    @Test
    @Config(qualifiers = "w960dp-h540dp-mdpi")
    fun `in landscape the replay bar is one row`() {
        val control = ReplayControl(longArrayOf(0, 1000), longArrayOf(t0, t0 + 1000), 5.0)
        compose.setContent { IvanDarkTheme { ReplayBar(control, oneRow = true) {} } }
        val time = compose.onNodeWithText(clock.format(Instant.ofEpochMilli(t0))).fetchSemanticsNode().boundsInRoot
        val stop = compose.onNodeWithText("Stop replay").fetchSemanticsNode().boundsInRoot
        assertTrue(kotlin.math.abs(time.center.y - stop.center.y) < 10, "same row")
        compose.onNodeWithText("5×").assertExists()
    }
}
