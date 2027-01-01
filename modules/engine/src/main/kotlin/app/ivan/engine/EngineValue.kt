package app.ivan.engine

import androidx.compose.ui.graphics.Color
import app.ivan.module.StatusChip
import app.ivan.module.ui.IvanColors
import java.util.Locale
import kotlin.math.roundToInt

/** What Ivan reads from the engine control unit: standard OBD values (service 01), read only. */
enum class EngineValue(
    val pid: Int, private val bytes: Int, val title: String, val description: String,
    /** Changes quickly: asked twice a second, the others every two seconds. */
    val fast: Boolean = false,
    /** In the panel as soon as the module is on. */
    val shownAtFirst: Boolean = false,
) {
    COOLANT(0x05, 1, "Coolant", "Coolant temperature", shownAtFirst = true),
    VOLTAGE(0x42, 2, "Voltage", "Yellow when the battery isn't charged or is low", shownAtFirst = true),
    INTAKE(0x0F, 1, "Intake air", "Temperature of the air the engine takes in"),
    RPM(0x0C, 2, "Engine speed", "Revolutions per minute", fast = true),
    SPEED(0x0D, 1, "Speed from the bike", "Beside the GPS speed, marked OBD", fast = true);

    /** The value from the data bytes of the answer (SAE J1979), null if there are too few. */
    fun decode(d: IntArray): Double? = if (d.size < bytes) null else when (this) {
        COOLANT, INTAKE -> d[0] - 40.0
        VOLTAGE -> (d[0] * 256 + d[1]) / 1000.0
        RPM -> (d[0] * 256 + d[1]) / 4.0
        SPEED -> d[0].toDouble()
    }

    /** Number with unit; the spaces don't break. */
    fun format(v: Double): String = when (this) {
        COOLANT, INTAKE -> "${v.roundToInt()}\u00A0°C"
        VOLTAGE -> String.format(Locale.US, "%.1f\u00A0V", v)
        RPM -> "${(v / 50).roundToInt() * 50}\u00A0rpm" // steadier to read
        SPEED -> "${v.roundToInt()}\u00A0km/h"
    }

    /** In the compact panel: named only where unit and order don't say what it is. */
    internal fun short(v: Double): String = when (this) {
        INTAKE -> "Air\u00A0${format(v)}"
        SPEED -> "OBD\u00A0${format(v)}"
        COOLANT, VOLTAGE, RPM -> format(v)
    }
}

/** How far the connection to the engine is. */
enum class EngineState { OFF, CONNECTING, NO_ADAPTER, NO_ENGINE, CONNECTED }

/** The last values read; [supported] = what this bike offers, null until it answered once. */
data class EngineData(
    val state: EngineState = EngineState.OFF,
    val values: Map<EngineValue, Double> = emptyMap(),
    val supported: Set<EngineValue>? = null,
    /** Highest coolant temperature ever read with this adapter. */
    val maxCoolant: Double? = null,
    /** The coolant has reached the rider's warning temperature. */
    val hot: Boolean = false,
)

/** Warning temperatures to choose from (°C); engines differ, so there is no built-in one. Null = off. */
internal val COOLANT_WARNINGS = listOf(null, 100, 105, 110, 115, 120)
/** The warning ends this much below its temperature, so that it doesn't flicker. */
private const val COOLED_BY = 3

/** Whether to warn at [coolant] °C, [before] = warned until now. */
internal fun isHot(coolant: Double?, warnAt: Int?, before: Boolean): Boolean =
    coolant != null && warnAt != null && (coolant >= warnAt || before && coolant > warnAt - COOLED_BY)

/** Running engine above this: idle is well over it, the starter motor below. */
private const val RUNNING_RPM = 800.0
/** Running, the generator charges with about 14 V. */
private const val CHARGING_MIN_V = 13.0
/** Ignition on, engine off. */
private const val BATTERY_MIN_V = 12.0

/** The battery isn't charged while the engine runs, or is low while it doesn't. */
internal fun lowVoltage(volts: Double, rpm: Double?): Boolean =
    volts < BATTERY_MIN_V && (rpm == null || rpm == 0.0 || rpm > RUNNING_RPM) || volts < CHARGING_MIN_V && rpm != null && rpm > RUNNING_RPM

/**
 * The values in the panel: the [shown] values the bike offers, and the coolant in any case while it is too hot. "Engine –"
 * when the connection is lost after there was one – also if only the coolant warning ([warnAt]) is on, as it can't warn then.
 */
internal fun mapLine(d: EngineData, shown: Set<EngineValue>, warnAt: Int?): List<StatusChip> = when {
    shown.isEmpty() && warnAt == null || d.supported == null -> emptyList()
    d.state != EngineState.CONNECTED -> listOf(StatusChip("Engine –", IvanColors.Muted, warning = warnAt != null))
    else -> EngineValue.entries.filter { it in shown || it == EngineValue.COOLANT && d.hot }.mapNotNull { v ->
        d.values[v]?.let {
            val low = v == EngineValue.VOLTAGE && lowVoltage(it, d.values[EngineValue.RPM])
            val hot = v == EngineValue.COOLANT && d.hot
            StatusChip(
                v.short(it), if (hot) IvanColors.Danger else if (low) IvanColors.Attention else Color.White,
                name = v.title, value = v.format(it), warning = hot || low,
            )
        }
    }
}
