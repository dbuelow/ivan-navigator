package app.ivan.engine

import java.io.IOException

/** An adapter on a Tuareg 660: the answers read from the real one on 2026-12-23. */
internal class FakeTuareg : AdapterLink {
    var ignition = true
    var rpm = 1586
    var volts = 14.1
    var coolant = 12
    var broken = false
    /** Without voltage from the engine control unit (PID 42). */
    var plain = false
    val asked = mutableListOf<String>()
    var closed = false
    private var command = ""

    override fun write(text: String) {
        if (broken) throw IOException("gone")
        command = text.trim(); asked += command
    }

    override fun readToPrompt(timeoutMs: Long): String = when {
        command == "ATZ" -> "ATZ\r\r\rELM327 v2.2\r\r"
        command == "ATRV" -> "12.9V\r\r"
        command.startsWith("AT") -> "OK\r\r"
        !ignition -> if (command == "0100") "SEARCHING...\rUNABLE TO CONNECT\r\r" else "NO DATA\r\r"
        command == "0100" -> "SEARCHING...\r4100B81EF911\r\r"
        command == "0120" -> if (plain) "NO DATA\r\r" else "412080042001\r\r"
        command == "0140" -> "414043000001\r\r"
        command == "0105" -> "4105%02X\r\r".format(coolant + 40)
        command == "010F" -> "410F30\r\r"
        command == "010C" -> "410C%04X\r\r".format(rpm * 4)
        command == "010D" -> "410D00\r\r"
        command == "0142" -> "4142%04X\r\r".format((volts * 1000).toInt())
        else -> "NO DATA\r\r"
    }

    override fun close() { closed = true }
}
