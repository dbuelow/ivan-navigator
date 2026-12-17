package app.ivan.map

import android.app.Application
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.ivan.testing.TestDocs
import app.ivan.testing.writeTinyMap
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Maps picked with the system file picker: content URIs with lasting read access. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MapStoragePickerTest {
    @get:Rule val tmp = TemporaryFolder()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private fun doc(name: String) = TestDocs.uri(name)
    private fun persisted() = app.contentResolver.persistedUriPermissions.map { it.uri }

    @Before fun setUp() {
        TestDocs.register(tmp.newFolder("docs"))
    }

    @Test
    fun `a picked map is kept with lasting access, listed with name, size and bounds, opened and removed again`() {
        val map = writeTinyMap(File(TestDocs.dir, "Slovenia.map"), 45.5, 13.5, 46.5, 15.0)
        File(TestDocs.dir, "notes.map").writeText("not a map")
        val s = MapStorage(app)

        val (added, rejected) = s.add(listOf(doc("Slovenia.map"), doc("notes.map")))
        assertEquals(listOf("Slovenia.map"), added)
        assertEquals(listOf("notes.map"), rejected, "not a map file: rejected, not kept")
        assertEquals(listOf(doc("Slovenia.map")), persisted())

        // A second instance (next start) still knows it
        val e = MapStorage(app).entries().single()
        assertEquals("Slovenia.map", e.name); assertEquals(map.length(), e.sizeBytes); assertEquals(doc("Slovenia.map"), e.uri)
        assertContentEquals(doubleArrayOf(45.5, 13.5, 46.5, 15.0), e.bounds!!.map { Math.round(it * 1e6) / 1e6 }.toDoubleArray())

        s.openAll().use { assertEquals(1, it.stores.size) }

        s.remove(e)
        assertTrue(s.entries().isEmpty()); assertTrue(persisted().isEmpty(), "access given back")
        assertTrue(map.exists(), "the user's own file stays")
    }

    @Test
    fun `local and picked maps are listed together by name, and a picked map that went away is skipped when opening`() {
        val s = MapStorage(app)
        writeTinyMap(File(s.mapsDir, "b-local.map"), 46.0, 14.0, 46.2, 14.2)
        writeTinyMap(File(TestDocs.dir, "A picked.map"), 45.0, 13.0, 45.2, 13.2)
        TestDocs.sizes = false
        s.add(listOf(doc("A picked.map")))

        val entries = s.entries()
        assertEquals(listOf("A picked.map", "b-local.map"), entries.map { it.name })
        assertEquals(0, entries[0].sizeBytes, "no size from the provider")
        assertEquals(46.0, entries[1].bounds!![0], 1e-6)
        s.openAll().use { assertEquals(2, it.stores.size) }

        File(TestDocs.dir, "A picked.map").delete()
        val gone = s.entries().first()
        assertEquals("A picked.map", gone.name, "the name from the URI when the provider has none")
        assertEquals(null, gone.bounds)
        s.openAll().use { assertEquals(1, it.stores.size) }
    }

    @Test
    fun `a picker that grants no lasting access is rejected, so the map isn't gone after a restart`() {
        writeTinyMap(File(TestDocs.dir, "x.map"), 45.0, 13.0, 45.2, 13.2)
        val s = MapStorage(app)
        // An URI of an unknown provider: neither readable nor persistable
        val (added, rejected) = s.add(listOf("content://elsewhere/x.map".toUri()))
        assertTrue(added.isEmpty()); assertEquals(listOf("content://elsewhere/x.map"), rejected)
        assertTrue(s.entries().isEmpty())
    }
}
