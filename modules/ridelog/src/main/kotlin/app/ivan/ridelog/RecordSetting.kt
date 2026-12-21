package app.ivan.ridelog

import android.content.SharedPreferences

/**
 * Whether the ride log logs (Start/Stop under its row): on whenever the user switches the module on, kept as set after
 * that – stopped leaves only Replay.
 */
internal class RecordSetting(private val prefs: SharedPreferences) {
    var on: Boolean
        get() = prefs.getBoolean(KEY, true)
        set(value) { prefs.edit().putBoolean(KEY, value).apply() }

    /** The user switched the module on: it records. */
    fun switchedOn() { on = true }

    private companion object {
        const val KEY = "record"
    }
}
