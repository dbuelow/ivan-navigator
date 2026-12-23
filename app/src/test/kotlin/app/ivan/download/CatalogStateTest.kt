package app.ivan.download

import app.ivan.core.download.CatalogMap
import app.ivan.core.download.OamCatalog
import app.ivan.ui.mb
import java.net.UnknownHostException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class CatalogStateTest {
    private fun map(name: String, modified: Long = 0) = CatalogMap("europe", name, "https://x/europe/$name.zip", 1, modified)

    @Test
    fun `a folder loads once and keeps its maps`() = runTest {
        var calls = 0
        val c = CatalogState(this, { calls++; listOf(map("Slovenia")) }, StandardTestDispatcher(testScheduler))
        c.load("europe"); c.load("europe")
        assertIs<CatalogState.Group.Loading>(c.groups["europe"])
        advanceUntilIdle()
        assertEquals(listOf("Slovenia"), (c.groups["europe"] as CatalogState.Group.Loaded).maps.map { it.name })
        c.load("europe"); advanceUntilIdle()
        assertEquals(1, calls)
    }

    @Test
    fun `a failed load says why and can be retried`() = runTest {
        var fail = true
        val c = CatalogState(this, { if (fail) throw UnknownHostException() else listOf(map("A")) }, StandardTestDispatcher(testScheduler))
        c.load("europe"); advanceUntilIdle()
        assertTrue((c.groups["europe"] as CatalogState.Group.Failed).message.startsWith("No connection"))
        fail = false
        c.retry("europe"); advanceUntilIdle()
        assertIs<CatalogState.Group.Loaded>(c.groups["europe"])
    }

    @Test
    fun `a load cancelled midway is not left loading for good`() = runBlocking {
        // Review 11, A2: the load ran in the page's scope – leaving the page cancelled it after "Loading" was set
        val scope = CoroutineScope(Job())
        val release = CompletableDeferred<Unit>()
        val c = CatalogState(scope, { runBlocking { release.await() }; listOf(map("A")) })
        c.load("europe")
        assertIs<CatalogState.Group.Loading>(c.groups["europe"])
        scope.coroutineContext[Job]!!.cancelChildren()
        release.complete(Unit)
        scope.coroutineContext[Job]!!.children.forEach { it.join() }
        assertNull(c.groups["europe"], "back to not loaded")
        val again = CatalogState(CoroutineScope(Job()), { listOf(map("A")) })
        again.load("europe")
    }

    @Test
    fun `checking for updates counts newer server versions of installed maps`() = runTest {
        val day = 86_400_000L
        val c = CatalogState(this, { f -> if (f == "europe") listOf(map("Slovenia", 10 * day), map("Austria", 10 * day), map("Italy", 10 * day)) else emptyList() },
            StandardTestDispatcher(testScheduler))
        c.checkUpdates(mapOf("Slovenia" to 5 * day, "Austria" to 10 * day - 1000))
        assertTrue(c.checking)
        advanceUntilIdle()
        assertFalse(c.checking)
        assertEquals(CatalogState.UpdateCheck(1), c.lastCheck, "Slovenia is newer, Austria only by less than a day, Italy not installed")
        assertIs<CatalogState.Group.Loaded>(c.groups["europe"])
        assertEquals(OamCatalog.ALL_GROUPS.size - 1, OamCatalog.ALL_GROUPS.count { c.groups[it.first] == null }, "empty folders stay unloaded")
    }

    @Test
    fun `without a connection the check says so instead of up to date (Review 21 A2)`() = runTest {
        val c = CatalogState(this, { throw UnknownHostException("x") }, StandardTestDispatcher(testScheduler))
        c.checkUpdates(mapOf("Slovenia" to 1L)); advanceUntilIdle()
        val text = updateText(c.lastCheck!!)
        assertTrue(text.startsWith("Couldn't check. No connection to the map server"), text)
        assertFalse(c.checking)
    }

    @Test
    fun `regions that could not be checked are named`() = runTest {
        val day = 86_400_000L
        val c = CatalogState(this, { f -> if (f == "world") error("HTTP 500") else listOf(map("Slovenia", 10 * day)).filter { f == "europe" } }, StandardTestDispatcher(testScheduler))
        c.checkUpdates(mapOf("Slovenia" to day)); advanceUntilIdle()
        assertEquals("1 update available – couldn't check World overview", updateText(c.lastCheck!!))
        assertEquals("All maps up to date", updateText(CatalogState.UpdateCheck(0)))
        assertEquals("2 updates available", updateText(CatalogState.UpdateCheck(2)))
        assertEquals("No updates found – couldn't check 4 regions", updateText(CatalogState.UpdateCheck(0, listOf("a", "b", "c", "d"), "x")))
    }

    @Test
    fun `texts and keys`() {
        assertEquals("Slovenia", catalogKey(map("Slovenia")))
        assertEquals("Slovenia", catalogKey("Slovenia_oam.osm.map"))
        assertEquals("Own", catalogKey("Own.map"))
        // Overviews: the zip and the bare file name the same key as the unpacked file
        val world = app.ivan.core.download.CatalogMap(OamCatalog.WORLD, "World", OamCatalog.WORLD_URL + "OAM-World-1-8-J80.zip", 1, 1)
        assertEquals("OAM-World-1-8-J80", catalogKey(world))
        assertEquals("OAM-W1-7-EP8-12-J80", catalogKey(world.copy(url = OamCatalog.WORLD_URL + "OAM-W1-7-EP8-12-J80.mbtiles")))
        assertEquals("OAM-World-1-8-J80", catalogKey("OAM-World-1-8-J80.mbtiles"))
        assertFalse(isUpdate(map("A", 5), null))
        assertEquals("28 MB", mb(28_400_000)); assertEquals("1.2 GB", mb(1_234_000_000))
        assertEquals("500 kB", mb(500_000)); assertEquals("1 kB", mb(12)); assertEquals("1 MB", mb(1_000_000)); assertEquals("0 MB", mb(0))
        assertTrue(connectionError(java.net.SocketTimeoutException()).startsWith("No connection"))
        assertEquals("Couldn't load: HTTP 500", connectionError(IllegalStateException("HTTP 500")))
    }
}
