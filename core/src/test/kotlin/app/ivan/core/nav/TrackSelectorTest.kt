package app.ivan.core.nav

import app.ivan.core.GeoPoint
import app.ivan.core.destination
import app.ivan.core.gpx.GpxParser
import app.ivan.core.gpx.Track
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrackSelectorTest {

    private val start = GeoPoint(46.0, 14.0)
    /** 3 km east. */
    private val a = buildTrack(90.0 to 3000.0, start = start)
    /** Branches off [a] at 1 km, 2 km north. */
    private val b = buildTrack(0.0 to 2000.0, start = destination(start, 90.0, 1000.0))
    /** Starts where [a] ends, 2 km south. */
    private val c = buildTrack(180.0 to 2000.0, start = destination(start, 90.0, 3000.0))
    /** Runs on [a] (5 m beside it) for its first 2 km. */
    private val twin = buildTrack(90.0 to 2000.0, start = destination(start, 0.0, 5.0))

    private fun selector(vararg tracks: Pair<String, Track>) =
        TrackSelector().apply { setCandidates(tracks.map { (k, t) -> TrackCandidate(k, t) }) }

    private fun match(offTrack: Boolean, distM: Double = if (offTrack) 80.0 else 3.0, remainingM: Double = 1000.0) =
        TrackMatch(distM, 0.0, remainingM, 0.0, 0.0, 0.0, offTrack, 0.0, 0.0)

    private var t = 0L

    /** One fix a second at [d] m along [track] (riding it in [reversed] direction). */
    private fun TrackSelector.ride(track: Track, d: Double, reversed: Boolean = false, m: TrackMatch? = null, accuracy: Double? = 5.0): TrackSelector.Decision? {
        val p = track.poseAt(d)
        t += 1000
        return update(p.lat, p.lon, if (reversed) (p.bearingDeg + 180) % 360 else p.bearingDeg, accuracy, t, m)
    }

    @Test
    fun `picks the shown track one rides on after five fixes, with its direction`() {
        val s = selector("a" to a, "b" to b)
        for (i in 0 until 4) assertNull(s.ride(a, 100.0 + i * 12))
        assertEquals(TrackSelector.Decision.Pick("a", false), s.ride(a, 148.0))
        assertEquals("a", s.currentKey)

        val r = selector("a" to a)
        repeat(4) { assertNull(r.ride(a, 2000.0 - it * 12, reversed = true)) }
        assertEquals(TrackSelector.Decision.Pick("a", true), r.ride(a, 1950.0, reversed = true))
    }

    @Test
    fun `no pick while standing, crossing, far off or with a poor fix`() {
        val s = selector("a" to a)
        val p = a.poseAt(500.0)
        repeat(10) { t += 1000; assertNull(s.update(p.lat, p.lon, null, 5.0, t, null)) }
        repeat(10) { t += 1000; assertNull(s.update(p.lat, p.lon, 0.0, 5.0, t, null)) } // across the track
        val far = destination(GeoPoint(p.lat, p.lon), 0.0, 60.0)
        repeat(10) { t += 1000; assertNull(s.update(far.lat, far.lon, 90.0, 5.0, t, null)) }
        repeat(10) { assertNull(s.ride(a, 600.0 + it * 12, accuracy = 50.0)) }
        assertNull(s.currentKey)
    }

    @Test
    fun `a hidden track is never picked`() {
        val s = selector("b" to b)
        repeat(10) { assertNull(s.ride(a, 100.0 + it * 12)) }
    }

    @Test
    fun `decides about once a second`() {
        val s = selector("a" to a)
        val p = a.poseAt(100.0)
        // 10 fixes in half a second count as one
        repeat(10) { t += 50; s.update(p.lat, p.lon, p.bearingDeg, 5.0, t, null) }
        repeat(3) { assertNull(s.ride(a, 112.0 + it * 12)) }
        assertTrue(s.ride(a, 160.0) is TrackSelector.Decision.Pick)
    }

    @Test
    fun `stays on the current track where another shown one runs alongside`() {
        val s = selector("a" to a, "twin" to twin)
        s.setCurrent("a", false)
        repeat(60) { assertNull(s.ride(twin, it * 12.0, m = match(offTrack = false))) }
        assertEquals("a", s.currentKey)
    }

    @Test
    fun `waits for the navigation to follow a new track`() {
        val s = selector("a" to a, "b" to b)
        s.setCurrent("a", false)
        repeat(30) { assertNull(s.ride(b, 100.0 + it * 12, m = null)) }
        assertEquals("a", s.currentKey)
    }

    @Test
    fun `a wrong turn onto another shown track warns first, takes over after 20 fixes`() {
        val s = selector("a" to a, "b" to b)
        s.setCurrent("a", false)
        for (i in 0 until 19) assertNull(s.ride(b, 100.0 + i * 5, m = match(offTrack = true)), "fix $i")
        assertEquals(TrackSelector.Decision.Pick("b", false), s.ride(b, 200.0, m = match(offTrack = true)))
    }

    @Test
    fun `or after 300 m on it`() {
        val s = selector("a" to a, "b" to b)
        s.setCurrent("a", false)
        for (i in 0 until 4) assertNull(s.ride(b, 100.0 + i * 80, m = match(offTrack = true)))
        // 5th fix: 400 m ridden on b, 5 fixes
        assertEquals(TrackSelector.Decision.Pick("b", false), s.ride(b, 500.0, m = match(offTrack = true)))
    }

    @Test
    fun `at the end of a track the next one takes over as fast as at the start`() {
        val s = selector("a" to a, "c" to c)
        s.setCurrent("a", false)
        assertNull(s.ride(a, 2900.0, m = match(offTrack = false, remainingM = 100.0)))
        for (i in 0 until 4) assertNull(s.ride(c, 100.0 + i * 12, m = match(offTrack = true)))
        assertEquals(TrackSelector.Decision.Pick("c", false), s.ride(c, 160.0, m = match(offTrack = true)))
    }

    @Test
    fun `lets go far from the current track or when it is hidden`() {
        val s = selector("a" to a, "b" to b)
        s.setCurrent("a", false)
        assertNull(s.ride(a, 100.0, m = match(offTrack = true, distM = 900.0)))
        assertEquals(TrackSelector.Decision.Release, s.ride(a, 100.0, m = match(offTrack = true, distM = 1200.0)))
        assertNull(s.currentKey)

        s.setCurrent("a", false)
        s.setCandidates(listOf(TrackCandidate("b", b)))
        assertEquals(TrackSelector.Decision.Release, s.ride(a, 100.0, m = match(offTrack = false)))
    }

    @Test
    fun `back on the current track the challenger is forgotten`() {
        val s = selector("a" to a, "b" to b)
        s.setCurrent("a", false)
        repeat(15) { s.ride(b, 100.0 + it * 5, m = match(offTrack = true)) }
        s.ride(a, 1000.0, m = match(offTrack = false))
        // Counting starts again
        for (i in 0 until 19) assertNull(s.ride(b, 200.0 + i * 5, m = match(offTrack = true)), "fix $i")
    }

    @Test
    fun `tracks that continue at the end`() {
        val s = selector("a" to a, "b" to b, "c" to c, "twin" to twin)
        assertEquals(listOf("c"), s.continuing("a", reversed = false))
        // Riding a westwards, its end is its start – twin starts there
        assertEquals(listOf("twin"), s.continuing("a", reversed = true))
        assertEquals(emptyList(), s.continuing("b", reversed = false))
        assertEquals(emptyList(), s.continuing("gone", reversed = false))
    }

    @Test
    fun `of two tracks ridden along, the nearer one is picked`() {
        // twin runs 5 m beside a: riding on twin picks twin, riding on a picks a
        val s = selector("a" to a, "twin" to twin)
        repeat(4) { s.ride(twin, 100.0 + it * 12) }
        assertEquals(TrackSelector.Decision.Pick("twin", false), s.ride(twin, 148.0))
        val r = selector("twin" to twin, "a" to a)
        repeat(4) { r.ride(a, 100.0 + it * 12) }
        assertEquals(TrackSelector.Decision.Pick("a", false), r.ride(a, 148.0))
    }

    @Test
    fun `a fix near no shown track starts the count again`() {
        val s = selector("a" to a)
        repeat(4) { assertNull(s.ride(a, 100.0 + it * 12)) }
        val far = destination(start, 0.0, 500.0)
        t += 1000
        assertNull(s.update(far.lat, far.lon, 90.0, 5.0, t, null))
        repeat(4) { assertNull(s.ride(a, 200.0 + it * 12), "fix $it after the gap") }
        assertEquals(TrackSelector.Decision.Pick("a", false), s.ride(a, 248.0))
    }

    @Test
    fun `a track set from outside starts the count again, with its direction`() {
        val s = selector("a" to a, "b" to b)
        s.setCurrent("a", false)
        repeat(15) { s.ride(b, 100.0 + it * 5, m = match(offTrack = true)) }
        s.setCurrent("a", true)
        assertEquals(true, s.currentReversed)
        for (i in 0 until 19) assertNull(s.ride(b, 200.0 + i * 5, m = match(offTrack = true)), "fix $i")
        assertEquals(TrackSelector.Decision.Pick("b", false), s.ride(b, 300.0, m = match(offTrack = true)))
        assertEquals(false, s.currentReversed)
    }

    @Test
    fun `a fix 900 ms after the last decision counts, one just before doesn't`() {
        val s = selector("a" to a)
        val p = a.poseAt(100.0)
        t = 10_000
        s.update(p.lat, p.lon, p.bearingDeg, 5.0, t, null)
        repeat(3) { t += 900; s.update(p.lat, p.lon, p.bearingDeg, 5.0, t, null) }
        // 899 ms later: no decision, so the 5th fix is still to come
        assertNull(s.update(p.lat, p.lon, p.bearingDeg, 5.0, t + 899, null))
        t += 900
        assertTrue(s.update(p.lat, p.lon, p.bearingDeg, 5.0, t, null) is TrackSelector.Decision.Pick)
    }

    /**
     * Real files (private test data, `-Divan.testdata=…`): ride every track of each file in file order, one fix a
     * second, with every track of the file shown. The selector must find the ridden track and stay on it.
     */
    @Test
    fun `real files - the ridden track is picked`() {
        val dir = File(System.getProperty("ivan.testdata") ?: return, "gpx")
        listOf("ACTHR.gpx", "NL.gpx", "F.gpx").map { File(dir, it) }.filter { it.exists() }.forEach { f ->
            val gpx = f.inputStream().buffered().use { GpxParser.parse(it, f.nameWithoutExtension) }
            val keys = gpx.tracks.indices.map { "${f.name}#$it" }
            val sel = TrackSelector().apply { setCandidates(keys.zip(gpx.tracks) { k, tr -> TrackCandidate(k, tr) }) }
            val engine = NavigationEngine()
            val byKey = keys.zip(gpx.tracks).toMap()
            val matchers = keys.associateWith { TrackMatcher(byKey.getValue(it)) }
            var right = 0; var total = 0; var picks = 0; var worstMs = 0.0
            val started = System.nanoTime()
            var time = 0L
            // TET F has 14 000 km – its first tracks are enough
            for ((i, track) in gpx.tracks.withIndex().take(if (f.name == "F.gpx") 4 else gpx.tracks.size)) {
                var d = 0.0
                while (d <= track.lengthMeters) {
                    val p = track.poseAt(d)
                    time += 1000
                    val state = engine.update(GpsFix(p.lat, p.lon, 15.0, p.bearingDeg, 5.0, time))
                    val followsCurrent = sel.currentKey != null && sel.currentKey?.let { byKey[it] } === engine.followedTrack
                    val t0 = System.nanoTime()
                    val decision = sel.update(p.lat, p.lon, p.bearingDeg, 5.0, time, if (followsCurrent) state.match else null)
                    worstMs = maxOf(worstMs, (System.nanoTime() - t0) / 1e6)
                    when (decision) {
                        is TrackSelector.Decision.Pick -> { picks++; engine.setTrack(byKey[decision.key], decision.reversed, emptyList()) }
                        TrackSelector.Decision.Release -> engine.setTrack(null, false, emptyList())
                        null -> Unit
                    }
                    total++
                    // On shared stretches another track that runs there is just as right
                    val cur = sel.currentKey
                    if (cur != null && (byKey[cur] === track || matchers.getValue(cur).projectNear(p.lat, p.lon, 30.0) != null)) right++
                    d += 15.0
                }
                println("${f.name} track ${i + 1}/${gpx.tracks.size} done")
            }
            val share = right.toDouble() / total
            println("${f.name}: fixes=$total right=${"%.2f".format(share * 100)} % picks=$picks worst decision=${"%.2f".format(worstMs)} ms total=${(System.nanoTime() - started) / 1_000_000} ms")
            assertTrue(share > 0.98, "${f.name}: on the ridden track only ${"%.1f".format(share * 100)} %")
        }
    }

    @Test
    fun `a clock set back does not stop the picking`() {
        val s = selector("a" to a)
        repeat(3) { s.ride(a, 100.0 + it * 12) }
        t -= 3_600_000
        s.ride(a, 136.0)
        assertEquals(TrackSelector.Decision.Pick("a", false), s.ride(a, 148.0))
    }
}
