package app.ivan.screen

import android.content.Context
import android.content.Intent
import android.net.Uri

/** What a tap on the GPS problem opens: the app's permission settings, or Android's location settings; null = nothing to do. */
internal fun gpsFixAction(gps: GpsStatus): ((Context) -> Unit)? = when {
    !gps.hasReceiver -> null
    !gps.hasPermission -> { c -> c.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", c.packageName, null))) }
    !gps.locationOn -> { c -> c.startActivity(Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
    else -> null
}

/** What the rider has to do about the GPS, null while it just searches. */
internal fun gpsProblem(gps: GpsStatus): String? = when {
    !gps.hasReceiver -> "not on this device"
    !gps.hasPermission -> "no permission – tap"
    !gps.locationOn -> "location off – tap"
    else -> null
}

/** Below the signal bars: "11 satellites found", or "11 found" where that does not fit on one line. */
internal fun satellitesFound(found: Int, short: Boolean): String = if (short) "$found found" else "$found satellites found"
