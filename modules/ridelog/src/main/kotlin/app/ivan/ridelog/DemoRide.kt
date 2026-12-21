package app.ivan.ridelog

import android.content.SharedPreferences
import android.util.Log
import java.io.File
import java.io.InputStream

/**
 * The demo ride shipped with Ivan: a ride log of 77 minutes on a loop in the Achterhoek (Netherlands), with the copy
 * of its track – to see what Replay does without a ride of one's own. Made from OpenStreetMap data (© OpenStreetMap
 * contributors, ODbL) by `ivan-private/tools/demo-route`. Installed once when the module is on; deleted it stays
 * deleted. A newer demo (other track) replaces one that is still there.
 */
internal object DemoRide {
    const val LOG = "ride-log_Demo ride.jsonl"
    /** Fingerprint of the demo track ([app.ivan.core.ridelog.RideLogFormat.fingerprint]) – the name of its copy. */
    const val FINGERPRINT = "3b4d5214-1257"
    const val ASSETS = "demo"
    /** The module's preferences (only the installed demo is stored). */
    const val PREFS = "ridelog"
    /** Fingerprint of the demo installed last (also kept when the user deleted it). */
    private const val KEY = "demo"

    fun isDemo(f: File) = f.name == LOG

    /** The track copy of the demo ride in the log folder [dir]. */
    fun trackCopy(dir: File) = File(dir, "tracks/$FINGERPRINT.gpx")

    /** Copies the demo ride into the log folder [dir], once: a demo the user deleted stays deleted. */
    fun installOnce(prefs: SharedPreferences, dir: File, open: (String) -> InputStream) {
        val installed = prefs.getString(KEY, null)
        if (installed == FINGERPRINT) return
        val log = File(dir, LOG)
        if (installed != null && !log.exists()) { prefs.edit().putString(KEY, FINGERPRINT).apply(); return }
        try {
            copy(open("$ASSETS/tracks/$FINGERPRINT.gpx"), trackCopy(dir))
            copy(open("$ASSETS/$LOG"), log)
            if (installed != null) File(dir, "tracks/$installed.gpx").delete()
            prefs.edit().putString(KEY, FINGERPRINT).apply()
        } catch (e: Exception) {
            Log.e("DemoRide", "installing the demo ride", e)
        }
    }

    private fun copy(input: InputStream, to: File) = input.use {
        to.parentFile?.mkdirs()
        val tmp = File(to.path + ".tmp")
        tmp.outputStream().use { out -> it.copyTo(out) }
        if (!tmp.renameTo(to)) { tmp.delete(); error("renaming $tmp") }
    }
}
