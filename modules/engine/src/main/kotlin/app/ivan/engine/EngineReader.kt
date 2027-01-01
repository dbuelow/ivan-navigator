package app.ivan.engine

import kotlin.math.max
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * Keeps the connection and reads until it is cancelled: connects again by itself when the adapter is out of reach, and
 * waits for the ignition when only the engine doesn't answer. Blocking – runs on an I/O thread.
 */
internal class EngineReader(
    private val data: MutableStateFlow<EngineData>,
    /** What is needed now (shown in the panel or on the open page). */
    private val wanted: () -> Set<EngineValue>,
    /** The rider's coolant warning temperature, null = off. */
    private val warnAt: () -> Int?,
    private val open: () -> AdapterLink,
) {
    suspend fun run() {
        var failures = 0
        while (true) {
            state(EngineState.CONNECTING)
            try {
                open().use { link ->
                    current = link
                    currentCoroutineContext().ensureActive() // ended before [interrupt] could close it
                    link.connect()
                    val elm = Elm327(link).apply { init() }
                    failures = 0
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        if (elm.connectEngine()) {
                            data.update { it.copy(state = EngineState.CONNECTED, supported = elm.supported) }
                            readUntilSilent(elm)
                        }
                        state(EngineState.NO_ENGINE)
                        delay(ENGINE_RETRY_MS)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Out of reach – or Android's Bluetooth failed in a way of its own: nothing that may end Ivan
                currentCoroutineContext().ensureActive()
                state(EngineState.NO_ADAPTER)
            }
            delay(RETRY_MS[minOf(failures++, RETRY_MS.lastIndex)])
        }
    }

    @Volatile private var current: AdapterLink? = null

    /** After cancelling: ends a running connect or read at once instead of waiting for its time limit. */
    fun interrupt() { runCatching { current?.close() } }

    /** Returns when the engine has not answered several times in a row (ignition off). */
    private suspend fun readUntilSilent(elm: Elm327) {
        var round = 0
        var silent = 0
        while (silent < SILENT_ROUNDS) {
            val now = wanted() intersect elm.supported
            // The voltage is judged by whether the engine runs; it also shows that the engine still answers
            val ask = (if (EngineValue.VOLTAGE in now || now.isEmpty()) now + EngineValue.RPM else now) intersect elm.supported
            val due = ask.filter { it.fast || round % SLOW_EVERY == 0 || it !in data.value.values }
            val read = due.associateWith { elm.read(it) }
            // The adapter's own voltage comes also without the engine
            val answered = read.any { (v, x) -> x != null && v != EngineValue.VOLTAGE }
            if (due.any { it != EngineValue.VOLTAGE }) silent = if (answered) 0 else silent + 1
            data.update { d ->
                val values = d.values.filterKeys { it in ask } - read.keys + read.entries.mapNotNull { (v, x) -> x?.let { v to it } }
                val coolant = values[EngineValue.COOLANT]
                d.copy(
                    values = values, hot = isHot(coolant, warnAt(), d.hot),
                    maxCoolant = if (coolant != null) max(coolant, d.maxCoolant ?: coolant) else d.maxCoolant,
                )
            }
            round++
            delay(ROUND_MS)
        }
    }

    private fun state(s: EngineState) = data.update { it.copy(state = s, values = emptyMap(), hot = false) }

    internal companion object {
        const val ROUND_MS = 500L
        const val SLOW_EVERY = 4
        const val SILENT_ROUNDS = 4
        const val ENGINE_RETRY_MS = 5_000L
        /** Longer and longer: a rider without the adapter plugged in shouldn't pay for the search. */
        val RETRY_MS = longArrayOf(2_000, 5_000, 10_000, 30_000)
    }
}
