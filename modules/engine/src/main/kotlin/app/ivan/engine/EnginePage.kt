package app.ivan.engine

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import app.ivan.module.ui.Card
import app.ivan.module.ui.Divider
import app.ivan.module.ui.Hint
import app.ivan.module.ui.LinkRow
import app.ivan.module.ui.Segments
import app.ivan.module.ui.SettingRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** What stands between the switch and the first value. */
internal enum class Setup { NO_BLUETOOTH, PERMISSION, BLUETOOTH_OFF, ADAPTER, READY }

internal fun setupStep(context: Context, chosen: Boolean): Setup = when {
    !Bluetooth.available(context) -> Setup.NO_BLUETOOTH
    !Bluetooth.allowed(context) -> Setup.PERMISSION
    !Bluetooth.on(context) -> Setup.BLUETOOTH_OFF
    !chosen -> Setup.ADAPTER
    else -> Setup.READY
}

/** The state of the connection in a few words. */
internal fun stateText(s: EngineState): String = when (s) {
    EngineState.CONNECTED -> "Connected"
    EngineState.NO_ENGINE -> "Adapter connected – waiting for the engine (ignition on?)"
    EngineState.NO_ADAPTER -> "Adapter not reached – plugged in? Trying again"
    EngineState.CONNECTING, EngineState.OFF -> "Connecting …"
}

/** Under the module's row: the next step until an adapter is chosen, then the connection and the way to all values. */
@Composable
internal fun EngineInline(context: Context, openDetail: () -> Unit) {
    val adapter by EngineModule.adapter.collectAsState()
    val data by EngineModule.data.collectAsState()
    var step by remember(adapter) { mutableStateOf(setupStep(context, adapter != null)) }
    var paired by remember { mutableStateOf(Bluetooth.paired(context)) }
    // Asked again every second while shown – the rider comes back from Android's settings
    LaunchedEffect(adapter) { while (true) {
        delay(1000)
        // Off the main thread: Android asks the Bluetooth process, once per device for its name
        val (s, p) = withContext(Dispatchers.IO) { setupStep(context, adapter != null) to Bluetooth.paired(context) }
        step = s; paired = p
    } }
    var denied by rememberSaveable { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        denied = !ok
        step = setupStep(context, adapter != null)
        if (ok) { paired = Bluetooth.paired(context); EngineModule.restart() }
    }
    when (step) {
        Setup.NO_BLUETOOTH -> Note("This device has no Bluetooth.")
        Setup.PERMISSION -> Step(
            if (denied) "Bluetooth is not allowed – allow “Nearby devices” for Ivan in Android's settings."
            else "Needs the permission “Nearby devices” to talk to the adapter. Ivan uses it for nothing else.",
            if (denied) "Settings" else "Allow",
        ) {
            if (denied) openSettings(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()))
            else Bluetooth.permission?.let(ask::launch)
        }
        Setup.BLUETOOTH_OFF -> Step("Bluetooth is off.", "Settings") { openSettings(context, Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
        Setup.ADAPTER -> Column {
            if (paired.isNotEmpty()) Note("Which one is the OBD adapter?")
            for (a in paired) { LinkRow(a.name, if (Bluetooth.looksLikeObd(a.name)) "Looks like an OBD adapter" else "Paired device") { EngineModule.choose(a) }; Divider() }
            Step("Not in the list? Pair it in Android's Bluetooth settings, with the ignition on, then come back.", "Pair") {
                openSettings(context, Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            }
        }
        Setup.READY -> Column {
            Note(stateText(data.state), good = data.state == EngineState.CONNECTED)
            Divider()
            LinkRow("All values", adapter?.name, openDetail)
        }
    }
}

/** All values live, and the adapter. */
@Composable
internal fun EnginePage() {
    val data by EngineModule.data.collectAsState()
    val adapter by EngineModule.adapter.collectAsState()
    DisposableEffect(Unit) { EngineModule.pageOpen = true; onDispose { EngineModule.pageOpen = false } }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Card {
            Note(if (adapter == null) "No adapter chosen – choose one under Modules." else stateText(data.state), good = data.state == EngineState.CONNECTED)
            for (v in EngineValue.entries) {
                Divider()
                ValueRow(v.title, data.values[v]?.let(v::format) ?: if (data.supported?.contains(v) == false) "not offered by this bike" else "–")
            }
            data.maxCoolant?.let { Divider(); ValueRow("Highest coolant temperature", EngineValue.COOLANT.format(it)) }
        }
        adapter?.let { a ->
            Card {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Adapter", style = MaterialTheme.typography.titleMedium)
                        Text(a.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OutlinedButton(onClick = { EngineModule.choose(null) }, modifier = Modifier.heightIn(min = 56.dp)) { Text("Change") }
                }
            }
        }
        Hint("Ivan only reads: it writes nothing to the bike and clears no trouble codes. It is connected only while Ivan is on the screen.")
        Hint("On many bikes the diagnostic socket has power with the ignition off too. Unplug the adapter when you park for longer.")
        Hint("Which values are in the panel: Menu → Display.")
    }
}

/** One switch per value and the coolant warning (Menu → Display, while the module is on). */
@Composable
internal fun EngineDisplaySettings() {
    val shown by EngineModule.shown.collectAsState()
    val data by EngineModule.data.collectAsState()
    EngineValue.entries.forEachIndexed { i, v ->
        if (i > 0) Divider()
        val offered = data.supported?.contains(v) != false
        SettingRow(v.title, if (offered) v.description else "Not offered by this bike", v in shown) { EngineModule.setShown(v, it) }
    }
    if (data.supported?.contains(EngineValue.COOLANT) != false) {
        val warnAt by EngineModule.warnAt.collectAsState()
        Divider()
        Segments(
            "Coolant warning (°C)", COOLANT_WARNINGS, warnAt, { it?.toString() ?: "Off" },
            note = "From here on the coolant is red in the panel, even if it is switched off above. Highest so far: " +
                (data.maxCoolant?.let(EngineValue.COOLANT::format) ?: "–"),
        ) { EngineModule.setWarnAt(it) }
    }
}

@Composable
private fun ValueRow(title: String, value: String) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).padding(end = 12.dp))
        Text(value, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Note(text: String, good: Boolean = false) {
    Text(
        text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp),
        color = if (good) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun Step(text: String, button: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(end = 12.dp))
        Button(onClick = onClick, modifier = Modifier.heightIn(min = 56.dp)) { Text(button) }
    }
}

private fun openSettings(context: Context, intent: Intent) {
    runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
