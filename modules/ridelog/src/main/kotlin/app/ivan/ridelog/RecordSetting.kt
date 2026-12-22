package app.ivan.ridelog

import android.content.SharedPreferences

/**
 * Whether the ride log logs (Start/Stop under its row): only after "Start", like the ride recording. Kept across app
 * starts until "Stop" or until the module is switched off and on – not logging leaves only Replay.
 */
internal class RecordSetting(private val prefs: SharedPreferences) {
    var on: Boolean
        get() = prefs.getBoolean(KEY, false)
        set(value) { prefs.edit().putBoolean(KEY, value).apply() }

    /** The user switched the module on: it waits for "Start". */
    fun switchedOn() { on = false }

    private companion object {
        const val KEY = "record"
    }
}
