package app.ivan.location

import android.app.Application
import android.content.Context
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import app.ivan.core.nav.GpsFix
import app.ivan.core.nav.SatelliteReport
import app.ivan.screen.hasGps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowLocationManager

/** The GNSS glue in Robolectric: fixes are converted and cleaned, satellites reported, start/stop idempotent. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class GpsLocationTest {
    private val app = RuntimeEnvironment.getApplication()
    private val manager = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val fixes = mutableListOf<GpsFix>()

    private fun location(lat: Double, lon: Double, block: Location.() -> Unit = {}) = Location(LocationManager.GPS_PROVIDER).apply {
        latitude = lat; longitude = lon; time = 1_800_000_000_000L; block()
    }

    /** Delivers [l] 200 ms after the previous one (the listener asked for at most 10 fixes a second). */
    private fun send(l: Location) {
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(200))
        l.elapsedRealtimeNanos = android.os.SystemClock.elapsedRealtimeNanos()
        shadowOf(manager).simulateLocation(l); shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `fixes are converted with speed, bearing, accuracy and sea-level altitude`() {
        val gps = GpsLocation(app)
        gps.start { fixes += it }
        send(location(46.05, 14.5) { speed = 12.5f; bearing = 90f; accuracy = 4f; altitude = 600.0; mslAltitudeMeters = 552.0 })
        val f = fixes.single()
        assertEquals(46.05, f.lat, 0.0); assertEquals(14.5, f.lon, 0.0)
        assertEquals(12.5, f.speedMps!!, 1e-6); assertEquals(90.0, f.bearingDeg!!, 1e-6); assertEquals(4.0, f.accuracyM!!, 1e-6)
        assertEquals(552.0, f.altitudeM!!, 1e-6)
        assertEquals(1_800_000_000_000L, f.timeMillis)
        gps.stop()
    }

    @Test
    fun `the vertical accuracy comes with the altitude it belongs to`() {
        val gps = GpsLocation(app)
        gps.start { fixes += it }
        send(location(46.0, 14.0) { altitude = 600.0; mslAltitudeMeters = 552.0; mslAltitudeAccuracyMeters = 24f; verticalAccuracyMeters = 9f })
        send(location(46.0, 14.0) { altitude = 600.0; mslAltitudeMeters = 552.0; verticalAccuracyMeters = 9f })
        send(location(46.0, 14.0) { altitude = 600.0; verticalAccuracyMeters = 9f })
        send(location(46.0, 14.0) { altitude = 600.0 })
        send(location(46.0, 14.0) { verticalAccuracyMeters = 9f })
        assertEquals(listOf(24.0, null, 9.0, null, null), fixes.map { it.verticalAccuracyM })
        gps.stop()
    }

    @Test
    @Config(shadows = [NoGpsReceiver::class])
    fun `a device without a GPS receiver doesn't end Ivan`() {
        val gps = GpsLocation(app)
        gps.start { fixes += it }
        gps.start { fixes += it } // coming back to the front
        gps.stop()
        assertTrue(fixes.isEmpty())
        shadowOf(manager).removeProvider(LocationManager.GPS_PROVIDER)
        assertEquals(false, hasGps(manager))
    }

    /** What Android does there (LocationManagerService) – Robolectric's own shadow accepts any provider. */
    @Implements(LocationManager::class)
    class NoGpsReceiver : ShadowLocationManager() {
        @Implementation
        override fun requestLocationUpdates(provider: String, minTime: Long, minDistance: Float, listener: LocationListener, looper: Looper?) {
            throw IllegalArgumentException("provider \"$provider\" does not exist")
        }
    }

    @Test
    fun `missing values stay unknown, impossible ones are cleaned, unusable positions dropped`() {
        val gps = GpsLocation(app)
        gps.start { fixes += it }
        send(location(46.0, 14.0))
        send(location(46.0, 14.0) { speed = Float.NaN; accuracy = Float.POSITIVE_INFINITY })
        send(location(91.0, 14.0))
        assertEquals(2, fixes.size)
        for (f in fixes) { assertNull(f.speedMps); assertNull(f.bearingDeg); assertNull(f.accuracyM); assertNull(f.altitudeM) }
        gps.stop()
    }

    @Test
    fun `a second start keeps the running session, stop ends it and clears the satellites`() {
        val gps = GpsLocation(app)
        gps.start { fixes += it }
        val started = LocationHub.gpsStartedAtMs
        gps.start { error("a second listener must not be registered") }
        assertEquals(started, LocationHub.gpsStartedAtMs)
        send(location(46.0, 14.0))
        assertEquals(1, fixes.size)

        val status = GnssStatus.Builder()
            .addSatellite(GnssStatus.CONSTELLATION_GPS, 1, 30f, 45f, 90f, true, true, true, false, 0f, false, 0f)
            .addSatellite(GnssStatus.CONSTELLATION_GPS, 2, 20f, 45f, 90f, false, true, false, false, 0f, false, 0f)
            .build()
        shadowOf(manager).simulateGnssStatus(status)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(SatelliteReport(found = 2, ready = 1, bestCn0 = 25.0, used = 1, usedCn0 = 30.0), LocationHub.satellites?.second)

        gps.stop()
        assertNull(LocationHub.satellites)
        send(location(46.0, 14.0))
        assertEquals("no fixes after stop", 1, fixes.size)
        gps.stop() // twice is harmless
        assertTrue(shadowOf(manager).getLocationRequests(LocationManager.GPS_PROVIDER).isEmpty())
    }
}
