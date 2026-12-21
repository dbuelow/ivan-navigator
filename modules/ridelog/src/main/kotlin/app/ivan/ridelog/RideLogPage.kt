package app.ivan.ridelog

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.ivan.module.ModuleHost
import app.ivan.module.ReplayStep
import app.ivan.module.rememberSaveAs
import app.ivan.module.shareFile
import app.ivan.ui.Card
import app.ivan.ui.DangerButton
import app.ivan.ui.Divider
import app.ivan.ui.Hint
import app.ivan.ui.IvanIcons
import app.ivan.ui.LinkRow
import app.ivan.ui.SectionTitle
import app.ivan.ui.Segments
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilledTonalButton
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MIME = "application/x-ndjson"
private val SPEEDS = listOf(1, 5, 20)

/** The logs of this device (with their sizes), read off the main thread after the log thread's pending writes. */
@Composable
private fun rememberLogs(version: Int): List<Pair<File, Long>>? {
    val context = LocalContext.current
    val files by produceState<List<Pair<File, Long>>?>(null, version) {
        // After the demo ride's install on the log thread (module just switched on)
        value = withContext(Dispatchers.IO) { RideLog.awaitWritten(); RideLog.list(context).map { it to it.length() } }
    }
    return files
}

/** The LOG marker's color, also on "Logging". */
internal val LogColor = Color(0xFF9FB4BD)

/**
 * Under the module's row while it is on: logging with Start/Stop (as the ride recording; logging starts when the module
 * is switched on) and the way to the logs.
 */
@Composable
internal fun RideLogInline(openDetail: () -> Unit) {
    val context = LocalContext.current
    val recording by RideLogModule.recording.collectAsState()
    val files = rememberLogs(if (recording) 1 else 0)
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            if (recording) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(IvanIcons.Record, null, tint = LogColor, modifier = Modifier.size(14.dp))
                    Text(" Logging", style = MaterialTheme.typography.titleMedium, color = LogColor, fontWeight = FontWeight.Bold)
                }
                Text(LOGGING_NOTE, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text("Not logging", style = MaterialTheme.typography.titleMedium)
                Text(NOT_LOGGING_NOTE, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val big = Modifier.heightIn(min = 56.dp)
        if (recording) {
            Button(onClick = { RideLogModule.setRecording(context, false) }, modifier = big) {
                Icon(IvanIcons.Stop, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Stop")
            }
        } else {
            Button(onClick = { RideLogModule.setRecording(context, true) }, modifier = big) {
                Icon(IvanIcons.Record, null, Modifier.size(16.dp)); Spacer(Modifier.width(8.dp)); Text("Start")
            }
        }
    }
    Divider()
    LinkRow("Logs & replay", files?.let { ridesSummary(it.size, it.sumOf { f -> f.second }) }, openDetail)
}

internal const val LOGGING_NOTE = "While GPS runs: positions, track matching, battery, screen smoothness – one file per day, 30 days kept"
internal const val NOT_LOGGING_NOTE = "Nothing is written – Replay still works"

/** The module's list page: the logged rides – each to replay, share, save or delete – and the replay speed. */
@Composable
internal fun RideLogPage(host: ModuleHost) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val replaying by host.replaying.collectAsState()
    val recording by RideLogModule.recording.collectAsState()
    // Kept while Ivan runs – the page is left and opened again between replays
    var speed by remember { mutableIntStateOf(RideLogModule.replaySpeed) }
    var version by remember { mutableIntStateOf(0) }
    val files = rememberLogs(version)
    val saveAs = rememberSaveAs(MIME)
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RidesCard(
            files, recording, replaying, speed,
            onSpeed = { speed = it; RideLogModule.replaySpeed = it },
            onStop = { host.stopReplay() },
            onReplay = { f ->
                scope.launch {
                    val steps = withContext(Dispatchers.IO) { runCatching { RideLogSteps.read(f) }.getOrDefault(emptyList()) }
                    if (steps.none { it is ReplayStep.Fix }) Toast.makeText(context, "No positions in this log", Toast.LENGTH_SHORT).show()
                    else host.replay(steps, speed.toDouble())
                }
            },
            onShare = { f -> shareFile(context, f, "${context.packageName}.ridelog", MIME, "Share ride log") },
            onSave = { f -> saveAs(f) },
            onDelete = { f -> RideLog.delete(context, f); version++ },
        )
        Hint(storageHint(RideLog.isInternal(context), context.packageName))
    }
}

/** The logged rides with everything done with them: replay (and its speed), share, save, delete. */
@Composable
private fun RidesCard(
    files: List<Pair<File, Long>>?, recording: Boolean, replaying: Boolean, speed: Int,
    onSpeed: (Int) -> Unit, onStop: () -> Unit,
    onReplay: (File) -> Unit, onShare: (File) -> Unit, onSave: (File) -> Unit, onDelete: (File) -> Unit,
) {
    val list = files ?: return
    SectionTitle(ridesSummary(list.size, list.sumOf { it.second }))
    Card {
        if (list.isEmpty()) {
            Text(emptyLogHint(recording), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
            return@Card
        }
        Segments("Replay speed", SPEEDS, speed, { "$it×" }) { onSpeed(it) }
        if (replaying) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("A ride is playing on the map", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Button(onClick = onStop, modifier = Modifier.heightIn(min = 52.dp)) { Text("Stop replay") }
            }
        }
        list.forEach { (f, bytes) ->
            Divider()
            LogRow(f, bytes, onReplay = { onReplay(f) }, onShare = { onShare(f) }, onSave = { onSave(f) }, onDelete = { onDelete(f) })
        }
        Text(
            "Replay plays the ride on the map instead of GPS – close the menu to watch; the bar on the map jumps to any " +
                "point. Replays are not recorded.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 14.dp),
        )
    }
}

/** "2 logs · 1.6 MB". */
internal fun ridesSummary(logs: Int, bytes: Long): String = (if (logs == 1) "1 log" else "$logs logs") + " · " + size(bytes)

/** Second line of a log in the list: its size; for the demo ride also what it is and what it needs. */
internal fun logNote(f: File, bytes: Long): String =
    if (DemoRide.isDemo(f)) "${size(bytes)} · sample ride in the Netherlands, needs the Netherlands map · route © OpenStreetMap contributors"
    else size(bytes)

/** No log yet: what to do. */
internal fun emptyLogHint(recording: Boolean): String =
    if (recording) "Nothing logged yet – the log fills while GPS is running." else "Nothing logged yet – “Start” under Ride log logs your rides."

@Composable
private fun LogRow(f: File, bytes: Long, onReplay: () -> Unit, onShare: () -> Unit, onSave: () -> Unit, onDelete: () -> Unit) {
    var confirm by remember(f) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(f.nameWithoutExtension.removePrefix("ride-log_"), style = MaterialTheme.typography.bodyLarge)
            Text(logNote(f, bytes), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (confirm) {
            TextButton(onClick = { confirm = false }) { Text("Cancel") }
            DangerButton("Delete", onDelete)
        } else {
            FilledTonalButton(onClick = onReplay, contentPadding = PaddingValues(start = 12.dp, end = 16.dp), modifier = Modifier.heightIn(min = 52.dp)) {
                Icon(IvanIcons.Play, null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp)); Text("Replay")
            }
            IconButton(onClick = onShare, modifier = Modifier.size(56.dp)) { Icon(IvanIcons.Share, "Share") }
            IconButton(onClick = onSave, modifier = Modifier.size(56.dp)) { Icon(IvanIcons.Save, "Save as …") }
            IconButton(onClick = { confirm = true }, modifier = Modifier.size(56.dp)) {
                Icon(IvanIcons.Delete, "Delete log", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

internal fun size(bytes: Long): String = when {
    bytes >= 1_000_000 -> String.format(Locale.US, "%.1f MB", bytes / 1e6)
    else -> String.format(Locale.US, "%d kB", (bytes + 999) / 1000)
}

/** Where the logs are and who can reach them (internal on Android 10, see [RideLog.dir]). */
internal fun storageHint(internal: Boolean, packageName: String): String =
    (if (internal) "Kept in Ivan's internal storage – not reachable over USB or by other apps; save or share a ride to get it. "
    else "Folder: Android/data/$packageName/files/ridelog – reachable over USB, not by other apps. ") +
        "The files contain your positions: share them only with whom you trust."
