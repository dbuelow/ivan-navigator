package app.ivan.screen

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.Closeable
import java.util.concurrent.CountDownLatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OpenOffMainTest {
    private class Maps : Closeable { var closed = false; override fun close() { closed = true } }

    @Test
    fun `maps opened for a screen that is gone are closed (Review 21 B4)`() = runBlocking {
        val maps = Maps(); val started = CompletableDeferred<Unit>(); val go = CountDownLatch(1)
        val job = launch(Dispatchers.Default) { openOffMain { started.complete(Unit); go.await(); maps } }
        started.await()
        job.cancel(); go.countDown(); job.cancelAndJoin()
        assertTrue(maps.closed)
    }

    @Test
    fun `otherwise they stay open`() = runBlocking {
        val maps = Maps()
        assertEquals(maps, openOffMain { maps })
        assertFalse(maps.closed)
    }
}
