package app.ivan.modules

import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.ivan.core.nav.SatelliteReport
import app.ivan.core.ridelog.RideLogFormat
import app.ivan.module.ReplayStep
import app.ivan.module.ui.IvanDarkTheme
import app.ivan.ridelog.RideLogModule
import app.ivan.testing.ScreenTest
import app.ivan.testing.TestHost
import java.io.File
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

/** The ride log module: on = logging (Start/Stop below its row), the logged rides and their replay. */
class RideLogPageTest : ScreenTest() {
    private val app = RuntimeEnvironment.getApplication()
    private val host = TestHost(app)

    @After fun off() { RideLogModule.onDisable() }

    private fun shown(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    /** The list page, once its list is read (in the background – asserting before that was flaky). */
    private fun page() {
        compose.setContent { IvanDarkTheme { RideLogModule.Detail(host) } }
        compose.waitUntil(5000) { shown("Replay speed") || shown("Nothing logged yet") }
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
    fun `switched on the module waits for Start, then logs and shows LOG, and its row leads to the logs with the demo ride`() {
        RideLogModule.onSwitchedOn(host); RideLogModule.onEnable(host)
        assertFalse(RideLogModule.recording.value); assertNull(RideLogModule.statusChip.value)
        assertEquals("Logs & replay", RideLogModule.detailTitle)

        var detail by mutableStateOf(false)
        compose.setContent {
            IvanDarkTheme { Column { if (detail) RideLogModule.Detail(host) else RideLogModule.Inline(host) { detail = true } } }
        }
        compose.onNodeWithText("Not logging").assertExists()
        compose.waitUntil(5000) { shown("1 log ·") } // only the demo ride, nothing written
        compose.onNodeWithText("Start").performClick()
        assertTrue(RideLogModule.recording.value)
        assertEquals("LOG", RideLogModule.statusChip.value?.text)
        compose.onNodeWithText("Logging").assertExists()
        compose.onNodeWithText("While GPS runs", substring = true).assertExists()
        compose.onNodeWithText("Stop").assertExists()
        // Today's log (started above) and, switched on the first time, the demo ride (installed in the background)
        compose.waitUntil(5000) { shown("2 logs ·") }
        compose.onNodeWithText("Logs & replay").performClick()
        compose.waitUntil(5000) { shown("Demo ride") }
        compose.onNodeWithText("needs the Netherlands map", substring = true).assertExists()
        // Deleted it stays deleted (the demo is listed last)
        compose.onAllNodesWithContentDescription("Delete log")[1].performClick()
        compose.onNodeWithText("Delete").performClick()
        RideLogModule.onDisable()
        assertFalse(RideLogModule.recording.value); assertNull(RideLogModule.statusChip.value)
        RideLogModule.onSwitchedOn(host); RideLogModule.onEnable(host)
        compose.waitUntil(5000) { !shown("Demo ride") }
        // Its track copy went with it (that it is not installed again: DemoRideTest)
        assertFalse(File(app.getExternalFilesDir(null), "ridelog/tracks").listFiles().orEmpty().any { it.name.endsWith(".gpx") })
        compose.onNodeWithText("1 LOG", substring = true).assertExists()
        compose.onNodeWithText("Folder: Android/data/${app.packageName}/files/ridelog", substring = true).assertExists()
    }

    @Test
    fun `Start and Stop are kept across app starts, switching the module on never starts logging`() {
        RideLogModule.onSwitchedOn(host); RideLogModule.onEnable(host)
        compose.setContent { IvanDarkTheme { Column { RideLogModule.Inline(host) {} } } }
        compose.onNodeWithText("Start").performClick()
        // Next app start: still logging
        RideLogModule.onDisable(); RideLogModule.onEnable(host)
        assertTrue(RideLogModule.recording.value)
        compose.waitForIdle()
        compose.onNodeWithText("Stop").performClick()
        compose.waitForIdle()
        assertFalse(RideLogModule.recording.value); assertNull(RideLogModule.statusChip.value)
        compose.onNodeWithText("Not logging").assertExists()
        compose.onNodeWithText("Nothing is written – Replay still works").assertExists()
        compose.onNodeWithText("Logs & replay").assertExists()
        // Next app start: still off
        RideLogModule.onDisable(); RideLogModule.onEnable(host)
        assertFalse(RideLogModule.recording.value)
        // Switched off while logging and on again by the user: waits for Start
        compose.onNodeWithText("Start").performClick()
        RideLogModule.onDisable(); RideLogModule.onSwitchedOn(host); RideLogModule.onEnable(host)
        assertFalse(RideLogModule.recording.value)
        compose.waitForIdle()
        compose.onNodeWithText("Start").assertExists()
        // The session lines are written in the background: not into the next test's folder
        compose.waitUntil(5000) { File(app.getExternalFilesDir(null), "ridelog").listFiles().orEmpty().filter { it.name.endsWith(".jsonl") }.sumOf { f -> f.readLines().count { "\"session\"" in it } } >= 3 }
    }

    @Test
    fun `a logged ride is replayed at the chosen speed and stopped from the page`() {
        log("2027-01-15", fixes = 3)
        page()
        compose.onNodeWithText("1 LOG · 1 KB").assertExists()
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
    fun `switching the module off ends a running replay, without one GPS is left alone`() {
        RideLogModule.onEnable(host)
        host.replay(emptyList(), 1.0)
        RideLogModule.onDisable()
        assertEquals(listOf("stopReplay"), host.calls)
        assertFalse(host.replaying.value)
        RideLogModule.onEnable(host); RideLogModule.onDisable()
        assertEquals(listOf("stopReplay"), host.calls)
    }

    @Test
    fun `a log that can not be read says so`() {
        val f = log("2027-01-16", fixes = 2)
        page()
        // Gone since the list was read, a folder in its place: reading fails
        f.delete(); f.mkdirs()
        compose.onNodeWithText("Replay").performClick()
        compose.waitUntil(5000) { ShadowToast.getTextOfLatestToast() != null }
        assertNull(host.replayed)
        assertEquals("This log can't be read", ShadowToast.getTextOfLatestToast())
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
        assertEquals("content", send.clipData?.getItemAt(0)?.uri?.scheme, "the chooser may read it for its preview")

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
    fun `satellites and engine data go into the log while it runs, not during a replay, and a replay of it skips them`() {
        fun lines() = File(app.getExternalFilesDir(null), "ridelog").listFiles { f -> f.name.matches(Regex("ride-log_\\d.*")) }.orEmpty().flatMap { it.readLines() }
        fun ofType(type: String) = lines().filter { it.startsWith("{\"type\":\"$type\"") }
        RideLogModule.onSwitchedOn(host); RideLogModule.onEnable(host)
        RideLogModule.onSatellites(SatelliteReport(12, 9, 41.0, 8, 37.25))
        compose.setContent { IvanDarkTheme { Column { RideLogModule.Inline(host) {} } } }
        compose.onNodeWithText("Start").performClick()
        host.logValues.tryEmit("engine" to emptyMap()) // not connected yet: nothing to say
        RideLogModule.onSatellites(SatelliteReport(12, 9, 41.0, 8, 37.25))
        RideLogModule.onSatellites(SatelliteReport(12, 9, 41.0, 8, 37.25)) // within the same second
        compose.waitUntil(5000) { ofType("sats").isNotEmpty() && host.logValues.subscriptionCount.value == 1 }
        host.logValues.tryEmit("engine" to mapOf("rpm" to 1586.0, "speed" to 42.0))
        compose.waitUntil(5000) { ofType("engine").size == 1 }
        assertTrue(ofType("engine").single().endsWith("\"rpm\":1586.00,\"speed\":42.00}"), ofType("engine").single())
        host.replaying.value = true
        host.logValues.tryEmit("engine" to mapOf("rpm" to 2000.0))
        RideLogModule.onSatellites(SatelliteReport(1, 1, 1.0))
        Thread.sleep(200)
        host.replaying.value = false
        host.logValues.tryEmit("engine" to emptyMap())
        compose.waitUntil(5000) { ofType("engine").size == 2 }
        assertFalse("rpm" in ofType("engine").last())
        assertEquals(1, ofType("sats").size)
        assertTrue(ofType("sats").single().endsWith("\"found\":12,\"used\":8,\"cn0\":37.3,\"best\":41.0}"), ofType("sats").single())
        compose.onNodeWithText("Stop").performClick()
        compose.waitUntil(5000) { host.logValues.subscriptionCount.value == 0 }
    }
}

/** What the ride log module writes while it is on – and that a replay writes nothing. */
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
        // Off: nothing is written
        RideLogModule.onTrack(track, false); RideLogModule.onNavigation(nav()); RideLogModule.onFrames(frames())
        Thread.sleep(100)
        assertFalse(today().exists())

        // Switched on but not started: nothing is written either
        RideLogModule.onSwitchedOn(host); RideLogModule.onEnable(host)
        compose.setContent { IvanDarkTheme { Column { RideLogModule.Inline(host) {} } } }
        RideLogModule.onTrack(track, false); RideLogModule.onNavigation(nav())
        Thread.sleep(100)
        assertFalse(today().exists())

        // Started while a track is followed: the log starts with it
        compose.onNodeWithText("Start").performClick()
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
