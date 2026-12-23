package app.ivan.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import app.ivan.core.GeoPoint
import app.ivan.core.distanceMeters
import app.ivan.core.gpx.Waypoint
import app.ivan.core.nav.NavState
import app.ivan.core.nav.TrackMatch
import app.ivan.core.nav.TrackMatcher
import app.ivan.map.IvanMap
import app.ivan.ui.LocationInfoDialog
import app.ivan.ui.WaypointDialog
import app.ivan.ui.distance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.mapsforge.core.model.LatLong

/** Open dialog: waypoint details (tap on a waypoint) or location info (long press). */
@Stable
internal class MapDialogs {
    var waypoint by mutableStateOf<Waypoint?>(null)
    var location by mutableStateOf<LatLong?>(null)
}

/** Connects the map's taps to the dialogs and the dock, and shows the open dialog. */
@Composable
internal fun MapDialogsHost(dialogs: MapDialogs, map: IvanMap, dock: DockState, nav: NavState?, tracks: TrackController) {
    DisposableEffect(map) {
        map.tracks.onWaypointTap = { dialogs.waypoint = it }
        map.tracks.onLongPressAt = { ll -> dialogs.location = ll; map.tracks.setPin(ll) }
        map.tracks.onMapTap = { dock.show() }
        onDispose { map.tracks.onWaypointTap = null; map.tracks.onLongPressAt = null; map.tracks.onMapTap = null }
    }

    dialogs.waypoint?.let { w ->
        val fix = nav?.fix
        val text = fix?.let { "${distance(distanceMeters(GeoPoint(it.lat, it.lon), GeoPoint(w.lat, w.lon)))} away (straight line)" }
        WaypointDialog(w, text) { dialogs.waypoint = null }
    }
    dialogs.location?.let { ll ->
        val fix = nav?.fix
        val straight = fix?.let { distanceMeters(GeoPoint(it.lat, it.lon), GeoPoint(ll.latitude, ll.longitude)) }
        // Distance along the active track: from the current position (which moves on, or comes only later) to the point
        // projected onto the track. Projecting onto a long track takes a moment – in the background, the dialog fills in
        val curAlong = nav?.match?.alongM
        val activeTrack = tracks.activeTrack
        val reversed = tracks.activeReversed
        val projection by produceState<TrackMatch?>(null, ll, activeTrack) {
            value = null
            val t = activeTrack ?: return@produceState
            value = withContext(Dispatchers.Default) { TrackMatcher(t).update(ll.latitude, ll.longitude, null, null) }
        }
        val point = projection
        val off = point?.distanceToTrackM
        val along = if (point == null || curAlong == null) null else if (reversed) curAlong - point.alongM else point.alongM - curAlong
        LocationInfoDialog(ll.latitude, ll.longitude, straight, along?.takeIf { (off ?: 0.0) < 500 }, off) {
            dialogs.location = null; map.tracks.setPin(null)
        }
    }
}
