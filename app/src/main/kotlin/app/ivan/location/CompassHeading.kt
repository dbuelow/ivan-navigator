package app.ivan.location

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.Surface
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Heading from the device compass (rotation vector sensor), for track-up while standing –
 * the GPS course only exists while moving.
 *
 * "Forward" is the direction the screen's top edge points to, projected onto the ground, plus the
 * direction the back of the device faces – so it works lying flat as well as upright on the handlebar.
 * Magnetic → true north via the declination at the last position. Smoothed on the circle.
 */
class CompassHeading(context: Context) : SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val sensor: Sensor? = sensors?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val display: Display? = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)

    /** False on devices without a compass (magnetometer). */
    val available: Boolean get() = sensor != null

    private val _heading = MutableStateFlow<Double?>(null)
    /** Degrees clockwise from true north, null while stopped or not yet known. */
    val heading: StateFlow<Double?> = _heading.asStateFlow()

    private val r = FloatArray(9)
    private var declination = 0f
    private var sx = Double.NaN
    private var sy = Double.NaN
    private var running = false

    fun start() {
        if (running || sensor == null) return
        running = sensors?.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI) == true
    }

    fun stop() {
        if (running) sensors?.unregisterListener(this)
        running = false
        sx = Double.NaN; sy = Double.NaN
        _heading.value = null
    }

    fun setLocation(lat: Double, lon: Double, altitudeM: Double?) {
        declination = GeomagneticField(lat.toFloat(), lon.toFloat(), (altitudeM ?: 0.0).toFloat(), System.currentTimeMillis()).declination
    }

    override fun onSensorChanged(event: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(r, event.values)
        // Columns of r = device axes in world coordinates (x = east, y = north, z = up)
        val (ue, un) = when (display?.rotation) {
            Surface.ROTATION_90 -> r[0] to r[3]     // device turned left: its right edge is "up" on screen
            Surface.ROTATION_180 -> -r[1] to -r[4]
            Surface.ROTATION_270 -> -r[0] to -r[3]
            else -> r[1] to r[4]
        }
        val fe = (ue - r[2]).toDouble()  // screen-up minus screen normal (= back of the device)
        val fn = (un - r[5]).toDouble()
        if (hypot(fe, fn) < 0.2) return  // ill-defined (e.g. screen facing straight down)
        val rad = atan2(fe, fn) + Math.toRadians(declination.toDouble())
        val k = 0.15
        if (sx.isNaN()) { sx = cos(rad); sy = sin(rad) } else { sx += k * (cos(rad) - sx); sy += k * (sin(rad) - sy) }
        _heading.value = (Math.toDegrees(atan2(sy, sx)) + 360.0) % 360.0
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
