package app.ivan.recording

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ivan.module.PositionFiles
import app.ivan.module.ModuleHost
import app.ivan.module.rememberSaveAs
import app.ivan.module.shareFile
import app.ivan.ui.Card
import app.ivan.ui.DangerButton
import app.ivan.ui.Divider
import app.ivan.ui.Hint
import app.ivan.ui.IvanColors
import app.ivan.ui.IvanIcons
import app.ivan.ui.LinkRow
import app.ivan.ui.SectionTitle
import app.ivan.ui.km
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** A finished ride recording in the list. */
private class RecordingFile(val file: File, val lengthM: Double, val modifiedMs: Long) {
    /** "Ride_2026-12-03_1630" → "Ride 2026-12-03 16:30" */
    val title: String get() = file.nameWithoutExtension
        .replace(Regex("""^Ride_(\d{4}-\d{2}-\d{2})_(\d{2})(\d{2})"""), "Ride $1 $2:$3").replace('_', ' ')
}

/** Start/stop on the menu start page – a card of its own. */
@Composable
internal fun RecordingCard(host: ModuleHost) {
    Card { RecordingControl(host, idleTitle = "Ride recording") }
}

/** Start/stop: idle with [idleTitle], recording with distance and duration. */
@Composable
private fun RecordingControl(host: ModuleHost, idleTitle: String) {
    val context = LocalContext.current
    val c by TrackRecorder.stats.collectAsState()
    // Clock for the duration (only while recording)
    val nowMs by produceState(System.currentTimeMillis(), c != null) {
        while (c != null) { value = System.currentTimeMillis(); delay(1000) }
    }
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            val s = c
            if (s == null) {
                Text(idleTitle, style = MaterialTheme.typography.titleMedium)
                Text(
                    "Records the ridden track as GPX – also with the screen off",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(IvanIcons.Record, null, tint = RecordRed, modifier = Modifier.size(14.dp))
                    Text(" Recording", style = MaterialTheme.typography.titleMedium, color = RecordRed, fontWeight = FontWeight.Bold)
                }
                Text(
                    if (s.resuming) "continuing …" else "${km(s.distanceM)} · ${duration(nowMs - s.startedAtMs)}",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val big = Modifier.heightIn(min = 56.dp)
        if (c == null) {
            Button(
                onClick = { TrackRecorder.start(); host.startGps(); host.redrawMap() }, modifier = big,
                colors = ButtonDefaults.buttonColors(containerColor = RecordRed, contentColor = IvanColors.Night),
            ) {
                Icon(IvanIcons.Record, null, Modifier.size(16.dp)); Spacer(Modifier.width(8.dp)); Text("Start")
            }
        } else {
            Button(onClick = {
                val f = TrackRecorder.stop()
                host.redrawMap()
                Toast.makeText(context, if (f != null) "Recording saved" else "Nothing recorded yet – discarded", Toast.LENGTH_SHORT).show()
            }, modifier = big) {
                Icon(IvanIcons.Stop, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Stop")
            }
        }
    }
}

/** The finished recordings (newest first) with their lengths; [version] reads them again. */
@Composable
private fun rememberRecordings(version: Int): List<RecordingFile>? {
    val context = LocalContext.current
    val recording by TrackRecorder.recording.collectAsState()
    val files by produceState<List<RecordingFile>?>(null, version, recording) {
        value = withContext(Dispatchers.IO) {
            TrackRecorder.list(context).map { f -> RecordingFile(f, runCatching { TrackRecorder.lengthM(context, f) }.getOrDefault(0.0), f.lastModified()) }
        }
    }
    return files
}

/** "3 · 142.0 km", or that there is none yet. */
private fun recordingsSummary(list: List<RecordingFile>): String =
    if (list.isEmpty()) "None yet" else "${list.size} · ${km(list.sumOf { it.lengthM })}"

/** Under the module's row while it is on: start/stop and the way to the recordings. */
@Composable
internal fun RecordingInline(host: ModuleHost, openDetail: () -> Unit) {
    RecordingControl(host, idleTitle = "Not recording")
    Divider()
    LinkRow("Recordings", rememberRecordings(0)?.let(::recordingsSummary), openDetail)
}

/** The module's list page: the finished recordings. */
@Composable
internal fun RecordingPage(host: ModuleHost) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    val files = rememberRecordings(version)
    val saveAs = rememberSaveAs("application/gpx+xml")
    val actions = RowActions(
        share = { f -> shareFile(context, f, "${context.packageName}.files", "application/gpx+xml", "Share recording") },
        save = saveAs,
        addAsTrack = { f ->
            scope.launch {
                val r = withContext(Dispatchers.IO) { runCatching { host.addTrack(f) } }
                r.onSuccess { Toast.makeText(context, "Added to the tracks: $it", Toast.LENGTH_SHORT).show() }
                    .onFailure { Toast.makeText(context, "Could not add: ${it.message}", Toast.LENGTH_LONG).show() }
            }
        },
        delete = { f -> TrackRecorder.delete(context, f); version++ },
    )

    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val list = files ?: return@Column
        if (list.isEmpty()) {
            Hint("No recordings yet. A recording continues in the background and after a restart until you stop it.")
            return@Column
        }
        SectionTitle("Recordings · ${list.size} · ${km(list.sumOf { it.lengthM })}")
        Card {
            list.forEachIndexed { i, r ->
                if (i > 0) Divider()
                RecordingRow(r, actions)
            }
        }
        Hint(storageHint(PositionFiles.isInternal(context), context.packageName))
    }
}

/** Where the recordings are and who can reach them. */
internal fun storageHint(internal: Boolean, packageName: String): String =
    if (internal) "Kept in Ivan's internal storage – not reachable over USB or by other apps; save or share a recording to get it."
    else "Folder: Android/data/$packageName/files/recordings – reachable over USB, not by other apps."

private class RowActions(
    val share: (File) -> Unit,
    val save: (File) -> Unit,
    val addAsTrack: (File) -> Unit,
    val delete: (File) -> Unit,
)

@Composable
private fun RecordingRow(r: RecordingFile, actions: RowActions) {
    var confirmDelete by remember(r.file) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp)) {
        Text(r.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            "${km(r.lengthM)} · ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(r.modifiedMs))}",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (confirmDelete) {
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
                DangerButton("Delete") { actions.delete(r.file) }
            } else {
                TextButton(onClick = { actions.addAsTrack(r.file) }, modifier = Modifier.heightIn(min = 56.dp)) { Text("Add as track") }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { actions.share(r.file) }, modifier = Modifier.size(56.dp)) { Icon(IvanIcons.Share, "Share") }
                IconButton(onClick = { actions.save(r.file) }, modifier = Modifier.size(56.dp)) { Icon(IvanIcons.Save, "Save as …") }
                IconButton(onClick = { confirmDelete = true }, modifier = Modifier.size(56.dp)) {
                    Icon(IvanIcons.Delete, "Delete recording", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private fun duration(ms: Long): String {
    val min = (ms / 60_000).coerceAtLeast(0)
    return "%d:%02d h".format(Locale.US, min / 60, min % 60)
}
