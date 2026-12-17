package app.ivan.gpx

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.ivan.screen.TrackController
import app.ivan.testing.TestDocs
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** GPX files picked with the system file picker (content URIs). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class GpxImportUriTest {
    @get:Rule val tmp = TemporaryFolder()
    private val app: Application = ApplicationProvider.getApplicationContext()

    private fun gpx(name: String) = """<?xml version="1.0"?><gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1">
<trk><name>$name</name><trkseg><trkpt lat="46.0" lon="14.0"/><trkpt lat="46.01" lon="14.0"/></trkseg></trk></gpx>"""

    @Before fun setUp() = TestDocs.register(tmp.newFolder("docs"))

    @Test
    fun `a picked file is copied under its display name and shows up in the list`() = runTest {
        File(TestDocs.dir, "TET Slovenia.gpx").writeText(gpx("Section 1"))
        val c = TrackController(GpxRepository(app))
        val imported = c.import(TestDocs.uri("TET Slovenia.gpx")).getOrThrow()
        assertEquals(listOf("TET Slovenia.gpx"), imported.map { it.file.name })
        assertEquals(listOf("TET Slovenia.gpx"), c.entries.map { it.file.name }, "the list is read again")
    }

    @Test
    fun `without a display name the last part of the URI is the name`() = runTest {
        File(TestDocs.dir, "day2.gpx").writeText(gpx("Day 2"))
        TestDocs.names = false
        val imported = GpxRepository(app).import(TestDocs.uri("day2.gpx"))
        assertEquals("day2.gpx", imported.single().file.name)
    }

    @Test
    fun `a file that is no GPX or can't be opened fails with the reason, the list stays`() = runTest {
        File(TestDocs.dir, "photo.gpx").writeText("JFIF not xml")
        val c = TrackController(GpxRepository(app))
        val bad = c.import(TestDocs.uri("photo.gpx"))
        assertTrue(bad.isFailure)
        val missing = c.import(TestDocs.uri("gone.gpx"))
        assertTrue(missing.isFailure)
        assertTrue(c.entries.isEmpty())
    }

    @Test
    fun `an unreadable file in the track folder is skipped, the others load`() {
        val repo = GpxRepository(app)
        val dir = File(app.filesDir, "gpx")
        File(dir, "a.gpx").writeText(gpx("A"))
        File(dir, "broken.gpx").writeText("<gpx><trk>")
        File(dir, "notes.txt").writeText("x")
        assertEquals(listOf("a.gpx"), repo.loadAll().map { it.file.name })
    }
}
