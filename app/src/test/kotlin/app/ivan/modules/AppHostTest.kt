package app.ivan.modules

import android.Manifest
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.ivan.core.ridelog.RideLogFormat
import app.ivan.location.NavService
import app.ivan.location.Navigation
import app.ivan.module.ReplayStep
import app.ivan.testing.straightTrack
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** What Ivan offers the modules: GPS start, track import, map redraw and the replay's "follow this track". */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class AppHostTest {
    @get:Rule val tmp = TemporaryFolder()
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val host = AppHost(app)
    private val track = straightTrack(name = "Day 1")

    @After fun noTrack() = Navigation.setTrack(null, false, emptyList())

    private fun startedService() = shadowOf(app).nextStartedService

    @Test
    fun `GPS starts only with the location permission`() {
        host.startGps()
        assertNull(startedService(), "no permission: nothing started (the screen asks for it first)")
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        host.startGps()
        assertEquals(NavService::class.java.name, startedService()?.component?.className)
    }

    @Test
    fun `a module's track goes into the list and the screen is told, the map redraws on request`() {
        val gpx = tmp.newFile("ride.gpx").apply {
            writeText("""<?xml version="1.0"?><gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1"><trk><name>Morning ride</name>""" +
                """<trkseg><trkpt lat="46.0" lon="14.0"/><trkpt lat="46.01" lon="14.0"/></trkseg></trk></gpx>""")
        }
        assertEquals(0, host.tracksChanged.value)
        assertEquals("Morning ride", host.addTrack(gpx))
        assertEquals(1, host.tracksChanged.value)

        host.redrawMap() // no map yet: nothing happens
        var redraws = 0
        host.mapRedraw = { redraws++ }
        host.redrawMap()
        assertEquals(1, redraws)
    }

    @Test
    fun `replay and stop go to the navigation service`() {
        host.replay(emptyList(), 1.0)
        assertEquals("app.ivan.SIMULATE", startedService()?.action)
        host.stopReplay()
        assertEquals("app.ivan.STOP_SIMULATION", startedService()?.action)
    }

    @Test
    fun `follow - already followed, nothing asked`() = runTest {
        Navigation.setTrack(track, true, emptyList())
        host.follow(ReplayStep.Follow(RideLogFormat.fingerprint(track), null, reversed = true))
        assertNull(host.followRequest.value)
        // "no track" while none is followed
        Navigation.setTrack(null, false, emptyList())
        host.follow(ReplayStep.Follow(null, null, reversed = false))
        assertNull(host.followRequest.value)
    }

    @Test
    fun `follow - the screen is asked and the replay waits until the navigation follows the track`() = runTest {
        val step = ReplayStep.Follow(RideLogFormat.fingerprint(track), null, reversed = false)
        launch { delay(300); Navigation.setTrack(track, true, emptyList()); delay(300); Navigation.setTrack(track, false, emptyList()) }
        host.follow(step)
        assertSame(step, host.followRequest.value?.step)
        assertTrue(currentTime in 600..700, "waited for the right direction too: $currentTime")
        host.replayEnded()
        assertNull(host.followRequest.value)
    }

    @Test
    fun `follow - a missing track ends the wait, and the wait gives up after 10 s`() = runTest {
        val step = ReplayStep.Follow("not-there", null, reversed = false)
        launch { delay(500); host.followRequest.value!!.missing = true }
        host.follow(step)
        assertTrue(currentTime in 500..600, "missing: $currentTime")

        val start = currentTime
        host.follow(step)
        assertNotNull(host.followRequest.value)
        assertEquals(10_000, currentTime - start)
    }
}
