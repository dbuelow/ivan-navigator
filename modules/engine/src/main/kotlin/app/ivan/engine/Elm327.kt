package app.ivan.engine

import java.io.IOException

/** The connection to an adapter. */
interface AdapterLink : AutoCloseable {
    /** Connects; [close] from another thread ends it at once, as it does with [readToPrompt]. */
    @Throws(IOException::class)
    fun connect() {}

    @Throws(IOException::class)
    fun write(text: String)

    /** Everything up to the adapter's prompt ">"; an [IOException] if it doesn't come within [timeoutMs]. */
    @Throws(IOException::class)
    fun readToPrompt(timeoutMs: Long): String
}

/**
 * Talks to an ELM327-compatible OBD adapter. Reads current values only (service 01): no trouble codes, no vehicle
 * number, nothing is ever written to the bike.
 */
internal class Elm327(private val link: AdapterLink) {
    private var pids = emptySet<Int>()

    /** The values this bike offers – known after [connectEngine]. */
    val supported: Set<EngineValue> get() = EngineValue.entries.filter { it.pid in pids || it == EngineValue.VOLTAGE }.toSet()

    /** Short answers without echo, spaces and headers; the protocol is found by the adapter (not stored in it). */
    fun init() {
        for (c in listOf("ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATTP0")) ask(c)
    }

    /** True if the engine control unit answers; false with the ignition off. Finding the protocol takes seconds. */
    fun connectEngine(): Boolean {
        val found = mutableSetOf<Int>()
        for (base in 0..0x40 step 0x20) {
            val d = query(base, SEARCH_MS) ?: break
            if (d.size < 4) break
            for (i in 0 until 32) if (d[i / 8] shr (7 - i % 8) and 1 == 1) found += base + i + 1
            if (base + 0x20 !in found) break
        }
        if (found.isNotEmpty()) pids = found
        return found.isNotEmpty()
    }

    /** The current value, null if the bike doesn't answer it. */
    fun read(v: EngineValue): Double? = when {
        v.pid in pids -> query(v.pid)?.let(v::decode)
        // The adapter measures the voltage at the socket itself
        v == EngineValue.VOLTAGE -> adapterVoltage(ask("ATRV"))
        else -> null
    }

    private fun query(pid: Int, timeoutMs: Long = ANSWER_MS): IntArray? = answer(ask("01%02X".format(pid), timeoutMs), pid)

    private fun ask(command: String, timeoutMs: Long = ANSWER_MS): String {
        link.write("$command\r")
        return link.readToPrompt(timeoutMs)
    }

    internal companion object {
        const val ANSWER_MS = 4_000L
        const val SEARCH_MS = 20_000L

        /** Data bytes of the answer to service 01 [pid] ("4105 7B" → 7B); null for "NO DATA", errors and anything else. */
        fun answer(text: String, pid: Int): IntArray? {
            val head = "41%02X".format(pid)
            for (line in text.uppercase().split('\r', '\n')) {
                // "SEARCHING..." can stand on the same line
                val hex = line.replace(" ", "").substringAfterLast('.')
                if (!hex.startsWith(head)) continue
                val data = hex.drop(head.length)
                if (data.isEmpty() || data.length % 2 != 0 || data.any { it !in "0123456789ABCDEF" }) continue
                return IntArray(data.length / 2) { data.substring(it * 2, it * 2 + 2).toInt(16) }
            }
            return null
        }

        /** "12.9V" → 12.9 */
        fun adapterVoltage(text: String): Double? = Regex("""(\d{1,2}\.\d)\s*V""").find(text)?.groupValues?.get(1)?.toDouble()
    }
}
