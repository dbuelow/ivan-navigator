package app.ivan.engine

import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class EngineReaderTest {
    private val data = MutableStateFlow(EngineData())
    private var bike = FakeTuareg()
    private var reachable = true
    private var opened = 0
    private var wanted = setOf(EngineValue.COOLANT, EngineValue.VOLTAGE)

    private var warnAt: Int? = null

    private fun TestScope.reader() = backgroundScope.launch {
        EngineReader(data, { wanted }, { warnAt }) { opened++; if (reachable) bike else throw IOException("out of reach") }.run()
    }

    @Test
    fun `reads what is wanted, fast values twice a second, slow ones every two seconds`() = runTest {
        reader(); advanceTimeBy(100)
        assertEquals(EngineState.CONNECTED, data.value.state)
        assertEquals(12.0, data.value.values[EngineValue.COOLANT])
        bike.asked.clear(); advanceTimeBy(8_000)
        assertEquals(4, bike.asked.count { it == "0105" }); assertEquals(16, bike.asked.count { it == "010C" }, "for the voltage")
        assertFalse("010F" in bike.asked)
        // Another choice shows at once, without waiting for the slow round
        wanted = setOf(EngineValue.INTAKE); advanceTimeBy(600)
        assertEquals(setOf(EngineValue.INTAKE), data.value.values.keys)
        wanted = emptySet(); advanceTimeBy(600)
        assertEquals(EngineState.CONNECTED, data.value.state)
    }

    @Test
    fun `a failure of Android's Bluetooth counts as adapter not reached`() = runTest {
        var first = true
        backgroundScope.launch {
            EngineReader(data, { wanted }, { null }) { if (first) { first = false; throw SecurityException("BLUETOOTH_CONNECT") }; bike }.run()
        }
        advanceTimeBy(100); assertEquals(EngineState.NO_ADAPTER, data.value.state)
        advanceTimeBy(2_000); assertEquals(EngineState.CONNECTED, data.value.state)
    }

    @Test
    fun `interrupted, it ends without waiting for an answer`() = kotlinx.coroutines.runBlocking {
        val slow = object : AdapterLink {
            val asked = java.util.concurrent.CountDownLatch(1)
            val closed = java.util.concurrent.CountDownLatch(1)
            override fun write(text: String) = Unit
            override fun readToPrompt(timeoutMs: Long): String {
                asked.countDown(); closed.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS); throw IOException("closed")
            }
            override fun close() = closed.countDown()
        }
        val r = EngineReader(data, { wanted }, { null }) { slow }
        val job = launch(kotlinx.coroutines.Dispatchers.IO) { r.run() }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { slow.asked.await() }
        val start = System.nanoTime()
        job.cancel(); r.interrupt(); job.join()
        assertTrue((System.nanoTime() - start) / 1_000_000 < 1_000)
    }

    @Test
    fun `remembers the highest coolant temperature, also over a lost connection`() = runTest {
        bike.coolant = 96; reader(); advanceTimeBy(100)
        bike.coolant = 80; advanceTimeBy(3_000)
        assertEquals(80.0, data.value.values[EngineValue.COOLANT]); assertEquals(96.0, data.value.maxCoolant)
        bike.broken = true; advanceTimeBy(1_000)
        assertEquals(96.0, data.value.maxCoolant)
    }

    @Test
    fun `warns from the chosen temperature until it has cooled down by three degrees`() = runTest {
        fun at(celsius: Int): Boolean { bike.coolant = celsius; advanceTimeBy(2_100); return data.value.hot }
        reader(); assertFalse(at(130), "off"); assertFalse(at(90))
        warnAt = 110
        assertFalse(at(109)); assertTrue(at(110)); assertTrue(at(108)); assertFalse(at(107)); assertFalse(at(109))
        assertTrue(at(112))
        bike.ignition = false; advanceTimeBy(4_000)
        assertFalse(data.value.hot, "no old warning")
    }

    @Test
    fun `ignition off and on again - waits on the same connection`() = runTest {
        reader(); advanceTimeBy(100)
        bike.ignition = false; advanceTimeBy(4_000)
        assertEquals(EngineState.NO_ENGINE, data.value.state); assertTrue(data.value.values.isEmpty(), "no old values")
        bike.ignition = true; advanceTimeBy(6_000)
        assertEquals(EngineState.CONNECTED, data.value.state); assertEquals(1, opened)
    }

    @Test
    fun `adapter unplugged - connects again by itself, trying less and less often`() = runTest {
        reader(); advanceTimeBy(100)
        val first = bike
        first.broken = true; reachable = false; advanceTimeBy(1_000)
        assertTrue(first.closed); assertEquals(EngineState.NO_ADAPTER, data.value.state)
        assertNull(data.value.values[EngineValue.COOLANT])
        advanceTimeBy(120_000)
        assertTrue(opened in 5..8, "$opened tries in two minutes")
        reachable = true; bike = FakeTuareg(); advanceTimeBy(31_000)
        assertEquals(EngineState.CONNECTED, data.value.state)
    }
}
