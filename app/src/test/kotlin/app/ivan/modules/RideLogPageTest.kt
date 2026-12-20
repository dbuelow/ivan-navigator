package app.ivan.modules

import android.content.Intent
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.ivan.core.ridelog.RideLogFormat
import app.ivan.module.ReplayStep
import app.ivan.ridelog.RideLogModule
import app.ivan.testing.ScreenTest
import app.ivan.testing.TestHost
import app.ivan.ui.IvanDarkTheme
import org.junit.After
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The ride log module: its switch "Record rides", the logged rides and their replay. */
class RideLogPageTest : ScreenTest() {
    private val app = RuntimeEnvironment.getApplication()
    private val host = TestHost(app)

    @After fun off() { RideLogModule.onDisable() }

    /** The page, once its list is read (in the background – asserting before that was flaky). */
    private fun page() {
        compose.setContent { IvanDarkTheme { RideLogModule.Page(host) } }
        compose.waitUntil(5000) {
            listOf("Logged rides", "Nothing logged yet").any { compose.onAllNodesWithText(it, substring = true).fetchSemanticsNodes().isNotEmpty() }
        }
    }

    /** A log with a session, a track line and [fixes] GPS fixes. */
    private fun log(day: String, fixes: Int): File = File(app.getExternalFilesDir(null), "ridelog/ride-log_$day.jsonl").apply {
        parentFile!!.mkdirs()
        val t0 = 1_800_000_000_000
        val lines = listOf("""{"type":"session","t":$t0,"app":"test","up":0}""", RideLogFormat.track(null, false, t0)) +
            List(fixes) { """{"type":"nav","t":${t0 + 1000 + it * 1000},"rx":${t0 + 1000 + it * 1000},"lat":46.0,"lon":14.${it},"alt":500.0,"acc":3.0,"gpsSpd":10.0,"brg":90.0,"sim":false}""" }
        writeText(lines.joinToString("\n", postfix = "\n"))
    }

    @Test
    fun `switched on the module records nothing until "Record rides" is on, then shows LOG in the status line`() {
        RideLogModule.onSwitchedOn(host); RideLogModule.onEnable(host)
        assertFalse(RideLogModule.recording.value); assertEquals("replay only", RideLogModule.status.value)
        page()
        compose.onNodeWithText("Off – nothing is written").assertExists()
        // Switched on the first time it brings the demo ride (installed and listed in the background); deleted it stays deleted
        compose.waitUntil(5000) { compose.onAllNodesWithText("Demo ride").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("needs the Netherlands map", substring = true).assertExists()
        compose.onNodeWithContentDescription("Delete log").performClick()
        compose.onNodeWithText("Delete").performClick()
        RideLogModule.onDisable(); RideLogModule.onSwitchedOn(host); RideLogModule.onEnable(host)
        compose.waitUntil(5000) { compose.onAllNodesWithText("Demo ride").fetchSemanticsNodes().isEmpty() }
        // Its track copy went with it (that it is not installed again: DemoRideTest)
        assertFalse(File(app.getExternalFilesDir(null), "ridelog/tracks").listFiles().orEmpty().any { it.name.endsWith(".gpx") })
        compose.onNodeWithText("Nothing logged yet – switch on “Record rides” to log your rides.").assertExists()
        compose.onNodeWithText("Folder: Android/data/${app.packageName}/files/ridelog", substring = true).assertExists()

        compose.onNodeWithText("Record rides").performClick()
        compose.waitForIdle()
        assertTrue(RideLogModule.recording.value)
        assertEquals("LOG", RideLogModule.statusChip.value?.text); assertEquals("recording rides", RideLogModule.status.value)
        compose.onNodeWithText("On – recording while GPS runs").assertExists()

        // Next app start: still on
        RideLogModule.onDisable(); assertNull(RideLogModule.statusChip.value)
        RideLogModule.onEnable(host); assertTrue(RideLogModule.recording.value)
        compose.onNodeWithText("Record rides").performClick()
        compose.waitForIdle()
        assertFalse(RideLogModule.recording.value)
    }

    @Test
    fun `a logged ride is replayed at the chosen speed and stopped from the page`() {
        log("2027-01-15", fixes = 3)
        page()
        compose.onNodeWithText("Logged rides").assertExists()
        compose.onNodeWithText("1 log · 1 kB", substring = true).assertExists()
        compose.onNodeWithText("2027-01-15").assertExists()
        compose.onNodeWithText("5×").performClick()
        compose.onNodeWithText("Replay").performClick()
        compose.waitUntil(5000) { host.replayed != null } // the log is read in the background
        val (steps, speed) = assertNotNull(host.replayed)
        assertEquals(5.0, speed)
        assertEquals(3, steps.count { it is ReplayStep.Fix })

        compose.onNodeWithText("A ride is playing on the map").assertExists()
        compose.onNodeWithText("Stop replay").performClick()
        assertEquals(listOf("stopReplay"), host.calls)
        compose.onNodeWithText("1×").performClick() // the speed is kept while Ivan runs: back to 1×
    }

    @Test
    fun `a log without positions is not replayed, the rider is told`() {
        log("2027-01-16", fixes = 0)
        page()
        compose.onNodeWithText("Replay").performClick()
        compose.waitUntil(5000) { ShadowToast.getTextOfLatestToast() != null }
        assertNull(host.replayed)
        assertEquals("No positions in this log", ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun `a log is shared to other apps (not Ivan itself) and deleted after asking`() {
        val f = log("2027-01-17", fixes = 1)
        page()
        compose.onNodeWithContentDescription("Share").performClick()
        val chooser = assertNotNull(shadowOf(app).nextStartedActivity)
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION") val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals("application/x-ndjson", send.type)
        assertEquals("content", (@Suppress("DEPRECATION") send.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM))?.scheme)

        compose.onNodeWithContentDescription("Delete log").performClick()
        compose.onNodeWithText("Cancel").performClick()
        assertTrue(f.exists())
        compose.onNodeWithContentDescription("Delete log").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.waitForIdle()
        assertFalse(f.exists())
        compose.onNodeWithText("Nothing logged yet", substring = true).assertExists()
    }

    @Test
    @Config(qualifiers = "w960dp-h540dp-mdpi")
    fun `on a wide screen recording and rides sit side by side`() {
        log("2027-01-18", fixes = 1)
        page()
        val record = compose.onNodeWithText("Record rides").fetchSemanticsNode().boundsInRoot
        val rides = compose.onNodeWithText("Logged rides").fetchSemanticsNode().boundsInRoot
        assertTrue(rides.left > record.right, "rides right of recording")
    }
}

/** What the ride log module writes while "Record rides" is on – and that a replay writes nothing. */
class RideLogRecordingTest : ScreenTest() {
    private val ctx = RuntimeEnvironment.getApplication()
    private val host = TestHost(ctx)
    private val track = app.ivan.testing.straightTrack(name = "TET")

    @After fun off() { RideLogModule.onDisable() }

    private fun today() = File(ctx.getExternalFilesDir(null), "ridelog/ride-log_" + java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()) + ".jsonl")
    private fun types() = today().takeIf { it.exists() }?.readLines()?.map { app.ivan.core.ridelog.JsonLine.parse(it)["type"] as String? }.orEmpty()
    /** Waits for the log thread. */
    private fun awaitTypes(n: Int): List<String?> {
        val t0 = System.currentTimeMillis()
        while (types().size < n && System.currentTimeMillis() - t0 < 5000) Thread.sleep(10)
        return types()
    }
    private fun nav() = app.ivan.core.nav.NavigationEngine().apply { setTrack(track, false, emptyList()) }
        .update(app.ivan.core.nav.GpsFix(46.0, 14.0, 10.0, 0.0, 4.0, System.currentTimeMillis()))
    private fun frames() = app.ivan.module.FrameStats(60_000, 3000, 10, 0, 16, 30, 90)

    @Test
    fun `while recording, rides are logged with the track, fixes, device state and frames - replays are not`() {
        RideLogModule.onSwitchedOn(host); RideLogModule.onEnable(host)
        // Off: nothing is written
        RideLogModule.onTrack(track, false); RideLogModule.onNavigation(nav()); RideLogModule.onFrames(frames())
        Thread.sleep(100)
        assertFalse(today().exists())

        // Switched on while a track is followed: the log starts with it
        compose.setContent { IvanDarkTheme { RideLogModule.Page(host) } }
        compose.onNodeWithText("Record rides").performClick()
        assertEquals(listOf("session", "track"), awaitTypes(2))

        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(61))
        RideLogModule.onNavigation(nav())
        val written = awaitTypes(4)
        assertEquals(listOf("session", "track", "nav", "device"), written, "battery and temperature once a minute")
        val device = app.ivan.core.ridelog.JsonLine.parse(today().readLines().last())
        assertTrue("heapMB" in device)

        // A replay: no fixes, no track, no frames of the replay period
        host.replaying.value = true
        RideLogModule.onNavigation(nav()); RideLogModule.onTrack(null, false); RideLogModule.onFrames(frames())
        host.replaying.value = false
        RideLogModule.onFrames(frames())
        Thread.sleep(200)
        assertEquals(4, types().size, "the period of these frames had replay fixes")
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(70))
        RideLogModule.onFrames(frames())
        RideLogModule.onTrack(null, false)
        assertEquals(listOf("frames", "track"), awaitTypes(6).drop(4))
    }
}
