package app.ivan.ridelog

import android.content.SharedPreferences

/**
 * Whether rides are recorded. The module on alone only offers the page and Replay; recording is its own switch,
 * off when the user switches the module on. No stored value means the module was on before this switch existed
 * – it kept recording then, so it keeps recording now.
 */
internal class RecordSetting(private val prefs: SharedPreferences) {
    /** The user switched the module on: recording stays as it was last, off the first time. */
    fun switchedOn() {
        if (!prefs.contains(KEY)) prefs.edit().putBoolean(KEY, false).apply()
    }

    var on: Boolean
        get() = prefs.getBoolean(KEY, true)
        set(value) { prefs.edit().putBoolean(KEY, value).apply() }

    /** Stores the value read (also the "was on before the update" one), so it no longer depends on the default. */
    fun keep() {
        if (!prefs.contains(KEY)) on = true
    }

    companion object {
        const val PREFS = "ridelog"
        private const val KEY = "record"
    }
}
