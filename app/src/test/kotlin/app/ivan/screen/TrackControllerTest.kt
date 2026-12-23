package app.ivan.screen

import kotlin.test.assertSame
import app.ivan.gpx.GpxRepository
import app.ivan.location.Navigation
import app.ivan.testing.FakeContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrackControllerTest {
    @TempDir lateinit var tmp: File

    private fun twoDays() = """<?xml version="1.0"?><gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1">
<trk><name>Day 1</name><trkseg><trkpt lat="46.0" lon="14.0"/><trkpt lat="46.01" lon="14.0"/></trkseg></trk>
<trk><name>Day 2</name><trkseg><trkpt lat="46.01" lon="14.0"/><trkpt lat="46.02" lon="14.0"/></trkseg></trk></gpx>"""

    @Test
    fun `a track deleted while the files are read stays deleted`() = kotlinx.coroutines.runBlocking {
        fun big(n: Int) = "<gpx version=\"1.1\"><trk><name>T$n</name><trkseg>" +
            (0 until 3000).joinToString("") { "<trkpt lat=\"${46 + it * 0.0001}\" lon=\"14.0\"/>" } + "</trkseg></trk></gpx>"
        repeat(10) { round ->
            val c = TrackController(GpxRepository(FakeContext(File(tmp, "$round").apply { mkdirs() })))
            repeat(3) { n -> c.add(File(tmp, "f$n.gpx").apply { writeText(big(n)) }) }
            val gone = c.entries.first()
            // Another file is imported at the same time
            val import = launch(kotlinx.coroutines.Dispatchers.Unconfined) { c.add(File(tmp, "new.gpx").apply { writeText(big(9)) }) }
            kotlinx.coroutines.delay(1L + round % 5)
            c.delete(gone); import.join()
            assertEquals(setOf("f1.gpx", "f2.gpx", "new.gpx"), c.entries.map { it.file.name }.toSet())
        }
    }

    @Test
    fun `following, the navigation's picks, visibility and deleting`() = runTest {
        val ctx = FakeContext(tmp)
        val c = TrackController(GpxRepository(ctx))
        c.add(File(tmp, "ACT.gpx").apply { writeText(twoDays()) })
        assertEquals(listOf("ACT.gpx"), c.entries.map { it.file.name })

        // Set from outside: shown at once, and handed to the navigation
        c.follow("ACT.gpx#1", reversed = true)
        assertEquals("Day 2", c.activeTrack?.name)
        val request = c.request!!
        assertEquals("ACT.gpx#1", request.key); assertTrue(request.reversed)
        c.requestDone(request)
        assertNull(c.request)
        assertEquals("Day 2", c.resolve("ACT.gpx#1")?.first?.name)
        assertNull(c.resolve("gone#0")); assertNull(c.resolve(null))
        assertEquals("Day 1", c.nameOf("ACT.gpx#0")); assertNull(c.nameOf("gone#0"))

        // Ivan picked another track by itself: "Now on …" – not for a track set from outside
        c.continuing = listOf("Day 1")
        c.onSelection(app.ivan.location.Navigation.Selection("ACT.gpx#0", true, auto = true))
        assertEquals("ACT.gpx#0", c.activeKey)
        assertEquals("Now on: Day 1", c.notice)
        assertNull(c.continuing, "belongs to the track before")
        c.notice = null
        c.onSelection(app.ivan.location.Navigation.Selection("ACT.gpx#0", true, auto = false))
        assertNull(c.notice)
        c.onSelection(app.ivan.location.Navigation.Selection(null, false, auto = true))
        assertNull(c.activeKey); assertNull(c.notice)
        c.onSelection(app.ivan.location.Navigation.Selection("ACT.gpx#0", true, auto = false))

        // Only shown tracks are offered to the navigation
        assertEquals(listOf("ACT.gpx#0", "ACT.gpx#1"), c.shownTracks().map { it.key })
        c.setVisible(listOf("ACT.gpx#1"), false)
        assertEquals(listOf("ACT.gpx#0"), c.shownTracks().map { it.key })
        c.setVisible(listOf("ACT.gpx#1"), true)

        // Kept for the next start
        val again = TrackController(GpxRepository(ctx))
        assertEquals("ACT.gpx#0", again.activeKey); assertTrue(again.activeReversed)

        c.setVisible(listOf("ACT.gpx#0", "ACT.gpx#1"), false)
        assertEquals(setOf("ACT.gpx#0", "ACT.gpx#1"), c.hidden)
        c.setVisible(listOf("ACT.gpx#1"), true)
        assertEquals(setOf("ACT.gpx#0"), c.hidden)

        val fp = app.ivan.core.ridelog.RideLogFormat.fingerprint(c.entries.single().gpx.tracks[1])
        assertEquals("ACT.gpx#1", c.keyOf(fp))
        assertNull(c.keyOf("nothing"))

        c.delete(c.entries.single())
        assertTrue(c.entries.isEmpty()); assertNull(c.activeKey); assertTrue(c.hidden.isEmpty())
        assertNull(c.request!!.key, "the navigation lets go of it too")
        assertNull(c.activeTrack)
    }

    @Test
    fun `the navigation gets the shown tracks and the tracks set from outside, and says what continues`() = runTest {
        val ctx = FakeContext(tmp)
        val c = TrackController(GpxRepository(ctx))
        c.add(File(tmp, "ACT.gpx").apply { writeText(twoDays()) })
        try {
            c.start()
            assertEquals(listOf("ACT.gpx"), c.entries.map { it.file.name })
            c.request?.let { c.carryOut(it) } // a fresh start hands over the last session's track (none here)
            // The shown tracks come from TrackSync's effect only – start() would index them a second time
            assertEquals(emptyList(), Navigation.continuing("ACT.gpx#0", reversed = false))
            c.offerShown()

            c.follow("ACT.gpx#0")
            c.carryOut(c.request!!)
            assertNull(c.request)
            assertEquals(Navigation.Selection("ACT.gpx#0", false, auto = false), Navigation.selection.value)
            assertSame(c.activeTrack, Navigation.followed.first)
            c.updateContinuing()
            assertEquals(listOf("Day 2"), c.continuing)
            // Day 2 ridden backwards ends where Day 1 ends
            c.follow("ACT.gpx#1", reversed = true)
            c.carryOut(c.request!!)
            c.updateContinuing()
            assertEquals(listOf("Day 1"), c.continuing)
            // Hidden tracks don't continue anything
            c.setVisible(listOf("ACT.gpx#0"), false)
            c.offerShown()
            c.updateContinuing()
            assertEquals(emptyList(), c.continuing)

            // A track no longer in the list: none
            c.follow("gone.gpx#0")
            c.carryOut(c.request!!)
            assertEquals(Navigation.Selection(null, false, auto = false), Navigation.selection.value)
            c.onSelection(Navigation.selection.value!!)
            c.updateContinuing()
            assertNull(c.continuing)
        } finally {
            Navigation.setShown(emptyList())
            Navigation.select(null, null, false, emptyList())
        }
    }

    @Test
    fun `a recreated screen keeps the track ridden on - the shown tracks go to the navigation only once the files are read`() = runTest {
        val ctx = FakeContext(tmp)
        val c = TrackController(GpxRepository(ctx))
        c.add(File(tmp, "ACT.gpx").apply { writeText(twoDays()) })
        try {
            c.offerShown()
            c.follow("ACT.gpx#0")
            c.carryOut(c.request!!)
            val riding = Navigation.Selection("ACT.gpx#0", false, auto = false)
            assertEquals(riding, Navigation.selection.value)

            // Map reload, font size, dark mode: a new screen whose files are not read yet (review 20, A1)
            val again = TrackController(GpxRepository(ctx))
            again.offerShown()
            assertEquals(riding, Navigation.selection.value, "not let go of because nothing was read yet")
            again.start()
            assertNull(again.request, "the navigation still rides on it: nothing to set")
            again.offerShown()
            assertEquals(riding, Navigation.selection.value)
            assertSame(again.activeTrack, Navigation.followed.first, "the track read again is followed")
            again.onSelection(Navigation.selection.value!!)
            assertNull(again.notice, "no \"Now on\" for the same track")
            assertEquals("ACT.gpx#0", again.activeKey)
        } finally {
            Navigation.setShown(emptyList())
            Navigation.select(null, null, false, emptyList())
        }
    }

    @Test
    fun `a fresh start follows the last session's track only if it is still shown, and GPS stays on while tracks are shown`() = runTest {
        val ctx = FakeContext(tmp)
        val c = TrackController(GpxRepository(ctx))
        c.add(File(tmp, "ACT.gpx").apply { writeText(twoDays()) })
        assertTrue(c.anyShown)
        c.follow("ACT.gpx#1")
        c.setVisible(listOf("ACT.gpx#1"), false)
        assertTrue(c.anyShown, "Day 1 is still shown")

        val hidden = TrackController(GpxRepository(ctx))
        hidden.reload()
        assertNull(hidden.lastSessionKey(), "hidden: not followed again")

        c.setVisible(listOf("ACT.gpx#1"), true)
        val shown = TrackController(GpxRepository(ctx))
        shown.reload()
        assertEquals("ACT.gpx#1", shown.lastSessionKey())

        c.setVisible(listOf("ACT.gpx#0", "ACT.gpx#1"), false)
        assertTrue(!c.anyShown)
        assertTrue(!keepGpsInBackground(tracksNeedGps = false, simulating = false, modulesNeedGps = false))
        assertTrue(keepGpsInBackground(tracksNeedGps = true, simulating = false, modulesNeedGps = false))
        assertTrue(keepGpsInBackground(tracksNeedGps = false, simulating = true, modulesNeedGps = false))
        assertTrue(keepGpsInBackground(tracksNeedGps = false, simulating = false, modulesNeedGps = true))
    }

    @Test
    fun `reloading keeps unchanged files as they are and reads changed ones again`() = runTest {
        val ctx = FakeContext(tmp)
        val c = TrackController(GpxRepository(ctx))
        c.add(File(tmp, "ACT.gpx").apply { writeText(twoDays()) })
        c.follow("ACT.gpx#0")
        val followed = c.activeTrack
        // Importing another file must not hand the navigation a "new" track (it would analyse it again)
        c.add(File(tmp, "Other.gpx").apply { writeText(twoDays().replace("Day", "Leg")) })
        assertEquals(listOf("ACT.gpx", "Other.gpx"), c.entries.map { it.file.name })
        assertSame(followed, c.activeTrack)
        // The file changed on disk: read again
        val stored = c.entries.first().file
        stored.writeText(twoDays().replace("Day 1", "First day"))
        stored.setLastModified(stored.lastModified() + 2_000)
        c.reload()
        assertEquals("First day", c.activeTrack?.name)
        // Deleted outside Ivan: gone from the list
        c.entries.last().file.delete()
        c.reload()
        assertEquals(listOf("ACT.gpx"), c.entries.map { it.file.name })
    }

    @Test
    fun `the track followed before a replay comes back after it, also when Ivan died during the replay`() = runTest {
        val ctx = FakeContext(tmp)
        val c = TrackController(GpxRepository(ctx))
        c.add(File(tmp, "ACT.gpx").apply { writeText(twoDays()) })
        c.follow("ACT.gpx#1", reversed = true)

        // The replay follows the ride's tracks; only the first change keeps the track followed before
        c.keepForReplay(); c.follow("ACT.gpx#0")
        c.keepForReplay(); c.follow(null)
        assertNull(c.activeKey)

        // Process death: a new start finds the kept track and follows it again – once
        val again = TrackController(GpxRepository(ctx))
        assertNull(again.activeKey, "the replay had changed the persisted track")
        val followed = mutableListOf<Pair<String?, Boolean>>()
        again.restoreAfterReplay { k, r -> followed += k to r; again.follow(k, r) }
        assertEquals(listOf<Pair<String?, Boolean>>("ACT.gpx#1" to true), followed)
        assertEquals("ACT.gpx#1", again.activeKey); assertTrue(again.activeReversed)
        again.restoreAfterReplay { k, r -> followed += k to r }
        assertEquals(1, followed.size, "nothing kept any more")
        assertNull(GpxRepository(ctx).beforeReplay)
    }

    @Test
    fun `a replay started while nothing was followed ends with nothing followed`() = runTest {
        val ctx = FakeContext(tmp)
        val c = TrackController(GpxRepository(ctx))
        c.add(File(tmp, "ACT.gpx").apply { writeText(twoDays()) })
        c.keepForReplay(); c.follow("ACT.gpx#0")
        c.restoreAfterReplay()
        assertNull(c.activeKey)
        // Without a replay a start changes nothing
        c.follow("ACT.gpx#1")
        TrackController(GpxRepository(ctx)).restoreAfterReplay()
        assertEquals("ACT.gpx#1", GpxRepository(ctx).activeKey)
    }

    @Test
    fun `the map shows visible tracks, the followed one even when hidden, and waypoints of files with a shown track`() {
        val dir = File(tmp, "gpx").apply { mkdirs() }
        fun entry(name: String, tracks: Int, waypoints: List<String>) = GpxRepository.Entry(File(dir, name), app.ivan.core.gpx.GpxFile(
            name = null,
            tracks = List(tracks) { app.ivan.testing.straightTrack(name = "$name $it") },
            waypoints = waypoints.map { app.ivan.core.gpx.Waypoint(46.0, 14.0, it, null) },
        ))
        val act = entry("ACT.gpx", 2, listOf("Fuel"))
        val pois = entry("POIs.gpx", 0, listOf("Camp"))
        val tet = entry("TET.gpx", 1, listOf("Pass"))
        val all = listOf(act, pois, tet)

        val (items, wps) = mapContent(all, hidden = emptySet(), activeKey = null)
        assertEquals(listOf("ACT.gpx#0", "ACT.gpx#1", "TET.gpx#0"), items.map { it.key })
        assertEquals(listOf("Fuel", "Camp", "Pass"), wps.map { it.name })
        // Colors stay with file and track index, whatever is hidden
        val tetColor = items.last().color
        val (fewer, fewerWps) = mapContent(all, hidden = setOf("ACT.gpx#0", "ACT.gpx#1", "TET.gpx#0"), activeKey = "ACT.gpx#1")
        assertEquals(listOf("ACT.gpx#1"), fewer.map { it.key }, "hidden but followed: shown")
        assertEquals(listOf("Fuel", "Camp"), fewerWps.map { it.name }, "TET hidden: its waypoints too; a waypoint-only file always")
        assertEquals(tetColor, mapContent(all, setOf("ACT.gpx#0"), null).first.last().color)
    }
}
