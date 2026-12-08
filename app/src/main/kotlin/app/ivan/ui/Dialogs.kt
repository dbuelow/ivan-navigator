package app.ivan.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.ivan.core.gpx.Waypoint
import java.util.Locale

/** Full waypoint text (TET waypoints carry phone numbers and notes in name/description). */
@Composable
fun WaypointDialog(w: Waypoint, distanceText: String?, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text(w.name?.replace('_', ' ') ?: "Waypoint") },
        text = {
            Column {
                w.description?.let { Text(it, Modifier.padding(bottom = 8.dp)) }
                distanceText?.let { Text(it) }
                Text(coords(w.lat, w.lon))
            }
        },
    )
}

/** Long press on the map: distance straight and along the active track, coordinates. */
@Composable
fun LocationInfoDialog(lat: Double, lon: Double, straightM: Double?, alongM: Double?, offTrackM: Double?, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text("Location") },
        text = {
            Column {
                straightM?.let { Text("Straight line: ${distance(it)}") }
                when {
                    alongM == null -> {}
                    alongM >= 0 -> Text("Along the track: ${distance(alongM)} ahead")
                    else -> Text("Along the track: ${distance(-alongM)} behind")
                }
                offTrackM?.takeIf { it >= 20 }?.let { Text("${distance(it)} from the track") }
                Text(coords(lat, lon), Modifier.padding(top = 8.dp))
            }
        },
    )
}

fun coords(lat: Double, lon: Double) = String.format(Locale.US, "%.5f, %.5f", lat, lon)
