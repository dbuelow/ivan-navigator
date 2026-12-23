package app.ivan.screen

import android.content.Context
import android.content.Intent
import android.net.Uri
import app.ivan.core.nav.GpsSearch
import app.ivan.core.nav.GpsSearchView
import app.ivan.settings.Settings

/** What a tap on the GPS problem opens: the app's permission settings, or Android's location settings; null = nothing to do. */
internal fun gpsFixAction(gps: GpsStatus): ((Context) -> Unit)? = when {
    !gps.hasReceiver -> null
    !gps.hasPermission -> { c -> c.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", c.packageName, null))) }
    !gps.locationOn -> { c -> c.startActivity(Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
    else -> null
}

/** The GPS problem in a few words – while searching or lost with what is found so far. */
internal fun gpsProblem(gps: GpsStatus): String = when {
    !gps.hasReceiver -> "not on this device"
    !gps.hasPermission -> "no permission – tap"
    !gps.locationOn -> "location off – tap"
    else -> gpsSearchLine(lost = gps.lost, gps.search)
}

/** The GPS pill of the guide in full: "GPS searching · 2 of 4 ready", "GPS position found", "GPS location off – tap". */
internal fun gpsPillText(gps: GpsStatus): String = if (gps.justFound) "GPS position found" else "GPS ${gpsProblem(gps)}"

/** Its short form where the full one does not fit: "GPS 2 of 4", "GPS found", "GPS off – tap". */
internal fun gpsPillShort(gps: GpsStatus): String = when {
    gps.justFound -> "GPS found"
    !gps.hasReceiver -> "No GPS"
    !gps.hasPermission -> "GPS – tap"
    !gps.locationOn -> "GPS off – tap"
    else -> gpsSearchShort(gps.lost, gps.search)
}

/** Searching or lost in a few letters: "GPS lost", "GPS weak", "GPS 2 of 4", "GPS 11 found", "GPS searching". */
internal fun gpsSearchShort(lost: Boolean, v: GpsSearchView): String = when {
    lost -> "GPS lost"
    v.found == 0 -> "GPS searching"
    v.weak -> "GPS weak"
    v.ready != null -> "GPS ${v.ready} of ${GpsSearch.NEEDED}"
    else -> "GPS ${v.found} found"
}

/** Below the signal bars: "11 satellites found", or "11 found" where that does not fit on one line. */
internal fun satellitesFound(found: Int, short: Boolean): String = if (short) "$found found" else "$found satellites found"
