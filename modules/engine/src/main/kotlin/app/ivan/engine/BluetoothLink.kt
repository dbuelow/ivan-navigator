package app.ivan.engine

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import java.io.IOException
import java.util.UUID

/** A paired Bluetooth device. */
data class Adapter(val name: String, val address: String)

/** Android's side: which devices are paired, and the serial connection to one of them. */
@SuppressLint("MissingPermission") // asked for by allowed() before
internal object Bluetooth {
    val permission: String? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Manifest.permission.BLUETOOTH_CONNECT else null

    fun allowed(context: Context): Boolean =
        permission == null || context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun adapter(context: Context) = context.getSystemService(BluetoothManager::class.java)?.adapter

    fun available(context: Context): Boolean = adapter(context) != null

    fun on(context: Context): Boolean = adapter(context)?.isEnabled == true

    /** Paired devices, those that look like an OBD adapter first. */
    fun paired(context: Context): List<Adapter> =
        if (!allowed(context)) emptyList()
        else adapter(context)?.bondedDevices.orEmpty().map { Adapter(it.name ?: it.address, it.address) }
            .sortedWith(compareBy({ !looksLikeObd(it.name) }, { it.name.lowercase() }))

    fun looksLikeObd(name: String): Boolean = OBD_NAME.containsMatchIn(name)

    /** Not connected yet: [AdapterLink.connect]. */
    fun open(context: Context, address: String): AdapterLink {
        val adapter = adapter(context)
        if (adapter == null || !adapter.isEnabled || !allowed(context)) throw IOException("Bluetooth not available")
        return SocketLink(adapter.getRemoteDevice(address).createInsecureRfcommSocketToServiceRecord(SERIAL_PORT))
    }

    /** Brands only at the start of a word: a "Helmet" is no ELM327. */
    private val OBD_NAME = Regex("""obd|\b(v-?link|elm|vgate|veepeak|carista|icar)""", RegexOption.IGNORE_CASE)
    /** The standard number of the Bluetooth serial port profile. */
    private val SERIAL_PORT: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
}

private class SocketLink(private val socket: BluetoothSocket) : AdapterLink {
    private val input by lazy { socket.inputStream }
    private val output by lazy { socket.outputStream }
    @Volatile private var closed = false

    override fun connect() = socket.connect()

    override fun write(text: String) {
        while (input.available() > 0) input.read() // left over from an answer that came too late
        output.write(text.toByteArray(Charsets.US_ASCII)); output.flush()
    }

    // The stream has no timeout of its own: look for data, sleep in between
    override fun readToPrompt(timeoutMs: Long): String {
        val end = SystemClock.elapsedRealtime() + timeoutMs
        val text = StringBuilder()
        while (true) {
            if (closed) throw IOException("closed")
            while (input.available() > 0) {
                val c = input.read()
                if (c == '>'.code) return text.toString()
                if (c > 0) text.append(c.toChar())
            }
            if (SystemClock.elapsedRealtime() > end) throw IOException("no answer from the adapter")
            Thread.sleep(POLL_MS)
        }
    }

    override fun close() { closed = true; socket.close() }

    private companion object { const val POLL_MS = 15L }
}
