package app.ivan.location

import android.app.Application
import android.content.Context
import app.ivan.core.nav.GpsFix
import app.ivan.modules.Modules
import app.ivan.recording.RecordingModule
import app.ivan.recording.TrackRecorder
import app.ivan.testing.TestHost
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** An implausible GPS altitude (X72, 2026-12-18: 4040 m after a GPS restart) reaches neither the screen nor a recording. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class NavigationAltitudeTest {
    private val app = RuntimeEnvironment.getApplication()

    @After fun off() {
        TrackRecorder.stop()?.delete()
        Modules.setEnabled(RecordingModule, false)
        Navigation.reset()
    }

    /** 5 fixes a second northwards at 10 m/s from [fromS] for [seconds] s, at [alt], starting [fromM] north. */
    private fun ride(fromS: Int, seconds: Int, alt: Double, fromM: Double) {
        for (i in 0 until seconds * 5) {
            val t = (fromS * 1000L) + i * 200L
            Navigation.onFix(GpsFix(46.0 + (fromM + i * 2.0) / 111_195.0, 14.0, 10.0, 0.0, 3.0, 1_800_000_000_000L + t, altitudeM = alt, receivedAtMs = t))
        }
    }

    @Test
    fun `the altitude after a GPS restart is held back on screen and in the recording`() {
        Modules.start(app.getSharedPreferences("modules-altitude-test", Context.MODE_PRIVATE), TestHost(app))
        Modules.setEnabled(RecordingModule, true)
        TrackRecorder.start()
        Navigation.reset()

        ride(0, 30, 10.0, fromM = 0.0)
        assertEquals(10.0, LocationHub.state.value?.altitudeM)
        // 20 minutes pause where it stopped, then the receiver starts with a far-off altitude
        ride(1230, 30, 4042.0, fromM = 300.0)
        val s = assertNotNull(LocationHub.state.value)
        assertNull(s.altitudeM)
        assertEquals(4042.0, s.fix.altitudeM, "the fix keeps it (ride log)")
        ride(1260, 5, 12.0, fromM = 600.0)
        assertEquals(12.0, LocationHub.state.value?.altitudeM)

        val gpx = assertNotNull(TrackRecorder.stop()).readText()
        val ele = Regex("<ele>([-0-9.]+)</ele>").findAll(gpx).map { it.groupValues[1].toDouble() }.toList()
        assertTrue(ele.isNotEmpty(), "plausible heights are recorded")
        assertTrue(ele.all { it < 100 }, "$ele")
    }
}
