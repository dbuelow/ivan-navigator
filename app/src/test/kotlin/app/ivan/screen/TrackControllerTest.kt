package app.ivan.screen

import kotlin.test.assertSame
import app.ivan.gpx.GpxRepository
import app.ivan.testing.FakeContext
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
    fun `following, visibility, next stage and deleting`() = runTest {
        val ctx = FakeContext(tmp)
        val c = TrackController(GpxRepository(ctx))
        c.add(File(tmp, "ACT.gpx").apply { writeText(twoDays()) })
        assertEquals(listOf("ACT.gpx"), c.entries.map { it.file.name })

        c.follow("ACT.gpx#0")
        assertEquals("Day 1", c.activeTrack?.name)
        assertEquals("ACT.gpx#1", c.nextStage?.first)
        c.follow("ACT.gpx#1", reversed = true)
        assertEquals("ACT.gpx#0", c.nextStage?.first, "reversed: the stage before")
        c.follow("ACT.gpx#0", reversed = true)
        assertNull(c.nextStage)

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
        assertNull(c.activeTrack)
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
}
