package app.ivan.download

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DownloadQueueTest {
    private val a = DownloadRequest.Terrain("A", listOf("N46E013"))
    private val b = DownloadRequest.Terrain("B", listOf("N46E014"))

    @Test
    fun `downloads run in order, a waiting one can be cancelled`() {
        val q = DownloadQueue()
        q.add(a); q.add(b)
        assertEquals(a, q.next())
        assertEquals(b, q.cancel(b.id))
        assertFalse(q.isCancelled(a.id))
        assertFalse(q.isNotEmpty())
        assertNull(q.next())
    }

    @Test
    fun `a cancel right after a download was taken counts (Review 21 B5)`() {
        val q = DownloadQueue()
        q.add(a)
        q.next()
        assertNull(q.cancel(a.id), "running, not waiting")
        assertTrue(q.isCancelled(a.id))
        // Started again: not cancelled any more
        q.add(a); q.next()
        assertFalse(q.isCancelled(a.id))
        q.add(b); q.clear()
        assertFalse(q.isNotEmpty())
    }
}
