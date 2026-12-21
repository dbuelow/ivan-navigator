package app.ivan.screen

import kotlin.test.assertFalse
import kotlin.test.assertTrue
import app.ivan.core.nav.DisplayPose
import app.ivan.core.nav.MapNode
import app.ivan.core.nav.MapWay
import app.ivan.core.nav.SurfaceClass
import app.ivan.core.nav.TrackSurface
import app.ivan.core.nav.ElevationProfile
import app.ivan.data.TrackData
import app.ivan.testing.straightTrack
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ScreenLogicTest {
    @Test
    fun `frame statistics`() {
        val h = FrameHistogram()
        assertEquals(0, h.summary(60_000).p50Ms)
        repeat(89) { h.add(10) }; repeat(9) { h.add(40) }; h.add(800); h.add(5_000)
        val s = h.summary(60_000)
        assertEquals(100, s.frames); assertEquals(11, s.slow); assertEquals(2, s.frozen)
        assertEquals(10, s.p50Ms); assertEquals(40, s.p90Ms); assertEquals(999, s.maxMs)
        h.clear()
        assertEquals(0, h.summary(1).frames)
    }

    @Test
    fun `the menu's track figures follow the direction`() {
        val track = straightTrack(n = 101, ele = { 100.0 + it })
        val lats = track.points.map { it.lat }.toDoubleArray()
        val surface = TrackSurface(
            track,
            listOf(MapWay(lats.copyOfRange(0, 61), DoubleArray(61) { 14.0 }, mapOf("highway" to "track", "tracktype" to "grade4")),
                MapWay(lats.copyOfRange(60, 101), DoubleArray(41) { 14.0 }, mapOf("highway" to "primary"))),
            listOf(MapNode(lats[30], 14.0, mapOf("barrier" to "gate"))),
        )
        val d = TrackData(track, emptyList(), surface, ElevationProfile.fromGpx(track))
        val ahead = summarize(d, reversed = false)
        val back = summarize(d, reversed = true)
        assertEquals(48, ahead.profile!!.size)
        assertEquals(ahead.profile!!.reversed(), back.profile)
        assertEquals(ahead.upM, back.downM); assertEquals(ahead.downM, back.upM)
        assertEquals(200.0, ahead.maxM!!, 1.0)
        val shares = ahead.surface!!.toMap()
        assertEquals(1.0, shares.values.sum(), 1e-9)
        assertNotNull(shares[SurfaceClass.PAVED])
        assertEquals(1, ahead.obstacles!!.values.sum())
        val bare = summarize(TrackData(track, emptyList(), null, null), false)
        assertNull(bare.profile); assertNull(bare.surface); assertEquals(0, bare.fuelCount)
    }

    @Test
    fun `the camera redraws on a new pose, mode or zoom - also a manual zoom while standing`() {
        val c = AppliedCamera()
        val pose = DisplayPose(46.0, 14.0, 90.0)
        assertTrue(c.changed(pose, follow = true, trackUp = true, zoom = null, mapZoom = 15), "first frame")
        assertFalse(c.changed(pose, true, true, null, 15), "standing still: nothing to do")
        assertTrue(c.changed(pose, true, true, null, 16), "zoomed in by hand: the look-ahead is placed again")
        assertFalse(c.changed(pose, true, true, null, 16))
        assertTrue(c.changed(pose.copy(lat = 46.001), true, true, null, 16), "moved")
        assertTrue(c.changed(pose.copy(lat = 46.001), true, false, null, 16), "north-up")
        assertTrue(c.changed(pose.copy(lat = 46.001), false, false, null, 16), "follow off")
        assertTrue(c.changed(pose.copy(lat = 46.001), false, false, 14, 16), "auto-zoom")
    }

    @Test
    fun `follow mode comes back only when riding with GPS some time after the last touch`() {
        assertTrue(resumesFollow(5.0, gpsOk = true, sinceTouchMs = 10_001))
        assertFalse(resumesFollow(5.0, gpsOk = true, sinceTouchMs = 9_000), "just touched")
        assertFalse(resumesFollow(1.0, gpsOk = true, sinceTouchMs = 60_000), "walking pace / standing")
        assertFalse(resumesFollow(5.0, gpsOk = false, sinceTouchMs = 60_000), "GPS lost")
        assertFalse(resumesFollow(null, gpsOk = true, sinceTouchMs = 60_000), "no fix")
    }

    @Test
    fun `GPS counts as lost ten seconds after the last fix`() {
        assertTrue(gpsReceiving(true, publishedAtMs = 1_000, nowMs = 10_999))
        assertFalse(gpsReceiving(true, publishedAtMs = 1_000, nowMs = 11_000))
        assertFalse(gpsReceiving(false, publishedAtMs = 1_000, nowMs = 1_000), "no fix yet")
    }

    @Test
    fun `the menu opens on its start page and closes from any page`() {
        val menu = MenuState(
            androidx.compose.runtime.mutableStateOf(false), androidx.compose.runtime.mutableStateOf(app.ivan.ui.MenuPage.ROOT),
            androidx.compose.runtime.mutableStateOf(null), androidx.compose.runtime.mutableStateOf(false),
        )
        assertTrue(!menu.isOpen)
        menu.show(); menu.page = app.ivan.ui.MenuPage.DOWNLOAD
        assertTrue(menu.isOpen)
        menu.close()
        assertTrue(!menu.isOpen); assertEquals(app.ivan.ui.MenuPage.ROOT, menu.page)
        menu.page = app.ivan.ui.MenuPage.DISPLAY
        menu.show()
        assertEquals(app.ivan.ui.MenuPage.ROOT, menu.page) // ☰ always starts at the start page
    }
}
