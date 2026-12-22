package app.ivan.screen

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import app.ivan.gpx.GpxRepository
import app.ivan.location.Navigation
import app.ivan.module.ui.IvanDarkTheme
import app.ivan.testing.ScreenTest
import app.ivan.testing.gpxXml
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Test
import org.robolectric.RuntimeEnvironment

/** "Now on: …" on the map after Ivan picked another shown track by itself. */
class TrackNoticeScreenTest : ScreenTest() {
    private val app = RuntimeEnvironment.getApplication()

    /** The clock stands still (the notice's timer is under test): state changes reach the screen with the next frame. */
    private fun frame() { Snapshot.sendApplyNotifications(); compose.mainClock.advanceTimeByFrame() }

    @Test
    fun `an own pick shows the track's name for a moment, a track set from outside doesn't`() {
        val tracks = TrackController(GpxRepository(app))
        runBlocking { tracks.add(File(app.cacheDir, "Day.gpx").apply { writeText(gpxXml("Day 1")) }) }
        val key = tracks.entries.single().trackKey(0)
        compose.mainClock.autoAdvance = false
        compose.setContent { IvanDarkTheme { TrackNotice(tracks) } }

        tracks.onSelection(Navigation.Selection(key, false, auto = false))
        frame()
        compose.onNodeWithText("Now on", substring = true).assertDoesNotExist()

        tracks.onSelection(Navigation.Selection(null, false, auto = true))
        tracks.onSelection(Navigation.Selection(key, false, auto = true))
        frame()
        compose.onNodeWithText("Now on: Day 1").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(NOTICE_MS - 1_000)
        compose.onNodeWithText("Now on: Day 1").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNodeWithText("Now on", substring = true).assertDoesNotExist()
        assertNull(tracks.notice)
    }
}
