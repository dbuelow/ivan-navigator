package app.ivan.location

import android.annotation.SuppressLint
import android.content.Context
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import app.ivan.core.Geoid
import app.ivan.core.nav.GpsFix
import app.ivan.core.nav.SatelliteReport
import app.ivan.modules.Modules

/** Location straight from the GNSS receiver (GPS_PROVIDER), without Google services. */
class GpsLocation(context: Context) {
    private val manager = context.getSystemService(LocationManager::class.java)
    private var listener: LocationListener? = null
    private var satellites: GnssStatus.Callback? = null

    @SuppressLint("MissingPermission") // permission is checked before the service is started
    fun start(onFix: (GpsFix) -> Unit) {
        // Already running (Ivan came back to the front): keep it – a restart would end the GPS session ("lost" → "searching")
        if (listener != null) return
        // Full implementation: before Android 11 the other methods are abstract (a lambda would crash
        // with AbstractMethodError on the first status change)
        val l = object : LocationListener {
            // Impossible values (NaN speed from mock-location apps …) are cleaned, an unusable position dropped
            override fun onLocationChanged(location: Location) { location.toFix().sanitized()?.let(onFix) }
            @Deprecated("Deprecated in Android 10") override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
        }
        // As fast as the receiver can (most phones 1 Hz, navigation tablets 5–10 Hz); the navigation detects the rate
        try {
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, MIN_INTERVAL_MS, 0f, l, Looper.getMainLooper())
        } catch (e: IllegalArgumentException) {
            // A device without a GPS receiver (WLAN tablet) has no such provider – the map and replays work all the same
            Log.w("GpsLocation", "no GPS on this device", e)
            return
        }
        listener = l
        LocationHub.gpsStarted()
        startSatellites()
    }

    fun stop() {
        listener?.let { manager.removeUpdates(it) }
        listener = null
        satellites?.let { runCatching { manager.unregisterGnssStatusCallback(it) } }
        satellites = null
        LocationHub.publishSatellites(null)
    }

    /**
     * Satellite status for the search display (how many found, signal, orbit data where the device reports it).
     * Optional: a device that sends none simply keeps showing "searching …".
     */
    @SuppressLint("MissingPermission")
    private fun startSatellites() {
        val cb = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatus) {
                val n = status.satelliteCount
                val report = SatelliteReport.of(
                    List(n) { status.getCn0DbHz(it).toDouble() }, List(n) { status.hasEphemerisData(it) }, List(n) { status.usedInFix(it) },
                )
                LocationHub.publishSatellites(report)
                Modules.onSatellites(report)
            }
            override fun onStopped() = LocationHub.publishSatellites(null)
        }
        val ok = runCatching { manager.registerGnssStatusCallback(cb, Handler(Looper.getMainLooper())) }.getOrDefault(false)
        if (ok) satellites = cb
    }

    /**
     * Height above sea level. GPS heights are above the WGS84 ellipsoid (about 48 m more in Slovenia):
     * Android 14+ often delivers the sea-level height itself, otherwise the built-in geoid grid converts.
     */
    private fun Location.seaLevelAltitude(): Double? = when {
        Build.VERSION.SDK_INT >= 34 && hasMslAltitude() -> mslAltitudeMeters
        hasAltitude() -> altitude - Geoid.heightM(latitude, longitude)
        else -> null
    }

    /** Vertical accuracy of [seaLevelAltitude], where the device reports one. */
    private fun Location.seaLevelAltitudeAccuracy(): Double? = when {
        Build.VERSION.SDK_INT >= 34 && hasMslAltitude() -> if (hasMslAltitudeAccuracy()) mslAltitudeAccuracyMeters.toDouble() else null
        hasAltitude() && hasVerticalAccuracy() -> verticalAccuracyMeters.toDouble()
        else -> null
    }

    private companion object {
        /** Shortest time between fixes asked for (10 Hz). */
        const val MIN_INTERVAL_MS = 100L
    }

    private fun Location.toFix() = GpsFix(
        lat = latitude,
        lon = longitude,
        speedMps = if (hasSpeed()) speed.toDouble() else null,
        bearingDeg = if (hasBearing()) bearing.toDouble() else null,
        accuracyM = if (hasAccuracy()) accuracy.toDouble() else null,
        timeMillis = time,
        altitudeM = seaLevelAltitude(),
        receivedAtMs = SystemClock.elapsedRealtime(),
        verticalAccuracyM = seaLevelAltitudeAccuracy(),
    )
}
