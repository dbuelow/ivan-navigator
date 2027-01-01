package app.ivan.modules

import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.ivan.core.nav.GpsFix
import app.ivan.module.ui.IvanDarkTheme
import app.ivan.recording.RecordingModule
import app.ivan.recording.TrackRecorder
import app.ivan.testing.ScreenTest
import app.ivan.testing.TestHost
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast

/**
 * The ride recording module: start/stop under its row in Menu → Modules, the finished recordings (its list page) and
 * what can be done with them.
 */
class RecordingPageTest : ScreenTest() {
    private val app = RuntimeEnvironment.getApplication()
    private val host = TestHost(app)

    @After fun off() { RecordingModule.onDisable() }

    private fun fix(i: Int, simulated: Boolean = false) =
        GpsFix(46.0 + i * 0.0002, 14.0, 10.0, 0.0, 5.0, 1_000_000L + i * 2000L, simulated = simulated, altitudeM = 300.0 + i)

    private var opened = 0

    private fun waitForText(text: String) =
        compose.waitUntil(3000) { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    /** Its row's content in Menu → Modules above its list page. */
    private fun page() = compose.setContent {
        IvanDarkTheme { Column { RecordingModule.Inline(host) { opened++ }; RecordingModule.Detail(host) } }
    }

    /** The GPS started 20 s before the first [fix] – the fixes of its first 20 s are not recorded. */
    private fun gpsRunning() {
        RecordingModule.onFix(fix(0).copy(timeMillis = 0, receivedAtMs = 0))
        for (s in 980_000L until 1_000_000L step 1000) RecordingModule.onFix(fix(0).copy(timeMillis = s, receivedAtMs = s))
    }

    /** Records [n] fixes from the page: Start, ride, Stop. */
    private fun record(n: Int) {
        compose.onNodeWithText("Start").performClick()
        gpsRunning()
        repeat(n) { RecordingModule.onFix(fix(it)) }
        compose.onNodeWithText("Stop").performClick()
        compose.waitForIdle()
    }

    @Test
    fun `a ride is started and stopped under its row, shown as running everywhere meanwhile`() {
        RecordingModule.onEnable(host)
        assertEquals(listOf("redraw"), host.calls, "the map draws the breadcrumb layer")
        page()
        compose.onNodeWithText("Not recording").assertExists()
        waitForText("No recordings yet") // the list is read in the background
        compose.onNodeWithText("None yet").assertExists()
        assertEquals("Recordings", RecordingModule.detailTitle)
        assertNull(RecordingModule.disableWarning())

        compose.onNodeWithText("Start").performClick()
        assertEquals(listOf("redraw", "startGps", "redraw"), host.calls)
        // The marker follows the recorder state in the background
        compose.waitUntil(3000) { RecordingModule.statusChip.value != null }
        assertEquals("● REC", RecordingModule.statusChip.value?.text)
        assertTrue(RecordingModule.keepsGpsRunning.value)
        assertNotNull(RecordingModule.disableWarning(), "switching off asks first")

        // A replayed ride is not ridden now
        host.replaying.value = true
        repeat(5) { RecordingModule.onFix(fix(it)) }
        assertEquals(0, TrackRecorder.stats.value!!.points)
        host.replaying.value = false
        gpsRunning()
        repeat(30) { RecordingModule.onFix(fix(it)) }
        compose.waitUntil(3000) { RecordingModule.notificationText.value?.startsWith("Recording ride · ") == true }
        compose.onNodeWithText("Recording").assertExists()
        compose.onNodeWithText("0.6 km · 0:00 h").assertExists()

        compose.onNodeWithText("Stop").performClick()
        compose.waitForIdle()
        assertEquals("Recording saved", ShadowToast.getTextOfLatestToast())
        compose.waitUntil(3000) { RecordingModule.statusChip.value == null }
        assertFalse(RecordingModule.keepsGpsRunning.value)
        compose.waitUntil(3000) { compose.onAllNodesWithText("RECORDINGS", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("RECORDINGS · 1 · 0.6 KM").assertExists()
        compose.onNodeWithText("Ride ", substring = true).assertExists()
        compose.onNodeWithText("1 · 0.6 km").assertExists()
        compose.onNodeWithText("Recordings").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `stopping before a point was recorded keeps nothing`() {
        RecordingModule.onEnable(host)
        page()
        record(0)
        assertEquals("Nothing recorded yet – discarded", ShadowToast.getTextOfLatestToast())
        waitForText("No recordings yet") // the list is read in the background
    }

    @Test
    fun `a recording is added as a track, shared, and deleted after asking`() {
        RecordingModule.onEnable(host)
        page()
        record(10)
        compose.waitUntil(3000) { compose.onAllNodesWithText("Add as track").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Add as track").performClick()
        compose.waitUntil(3000) { ShadowToast.getTextOfLatestToast()?.startsWith("Added") == true }
        assertTrue(ShadowToast.getTextOfLatestToast().startsWith("Added to the tracks: Ride_"))
        host.addTrack = { error("disk full") }
        compose.onNodeWithText("Add as track").performClick()
        compose.waitUntil(3000) { ShadowToast.getTextOfLatestToast()?.startsWith("Could not") == true }
        assertEquals("Could not add: disk full", ShadowToast.getTextOfLatestToast())

        compose.onNodeWithContentDescription("Share").performClick()
        val chooser = assertNotNull(shadowOf(app).nextStartedActivity)
        @Suppress("DEPRECATION") val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals("application/gpx+xml", send.type)

        compose.onNodeWithContentDescription("Delete recording").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.waitForIdle()
        waitForText("No recordings yet") // the list is read in the background
        assertTrue(TrackRecorder.list(app).isEmpty())
    }

    @Test
    fun `the start page card says what it does and starts a recording`() {
        RecordingModule.onEnable(host)
        compose.setContent { IvanDarkTheme { RecordingModule.MenuCard(host) } }
        compose.onNodeWithText("Ride recording").assertExists()
        compose.onNodeWithText("Records the ridden track as GPX – also with the screen off").assertExists()
        compose.onNodeWithText("Start").performClick()
        compose.onNodeWithText("Recording").assertExists()
        TrackRecorder.stop()
    }

    @Test
    fun `when the storage takes nothing, start says so and a running recording shows it`() {
        RecordingModule.onEnable(host)
        page()
        // A file where the folder should be: nothing can be written there
        val dir = TrackRecorder.dir(app)
        // (the module may still be making the folder in the background)
        compose.waitUntil(3000) { dir.deleteRecursively(); runCatching { dir.writeText("x") }.isSuccess }
        compose.onNodeWithText("Start").performClick()
        assertEquals("Can't record – storage full?", ShadowToast.getTextOfLatestToast())
        assertFalse(TrackRecorder.recording.value)

        // An interrupted recording that can't be opened (a folder in its place)
        dir.delete(); java.io.File(dir, "Ride_x.gpx").mkdirs()
        app.getSharedPreferences("recording", 0).edit().putString("file", "Ride_x.gpx").putLong("startedAt", 5L).commit()
        RecordingModule.onEnable(host)
        waitForText("Can't write – storage full? 0.0 km are saved")
        compose.waitUntil(3000) { RecordingModule.statusChip.value?.text == "NOT RECORDING" }
        compose.waitUntil(3000) { RecordingModule.notificationText.value == "Not recording – storage full?" }
        java.io.File(dir, "Ride_x.gpx").delete()
    }
}
