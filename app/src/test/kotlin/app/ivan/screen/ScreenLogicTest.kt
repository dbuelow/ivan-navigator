package app.ivan.screen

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
}
