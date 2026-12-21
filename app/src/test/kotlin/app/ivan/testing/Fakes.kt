package app.ivan.testing

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import app.ivan.core.gpx.Track
import app.ivan.core.gpx.TrackPoint
import java.io.File

/** SharedPreferences in memory – enough for code that reads and writes plain values. */
class FakePrefs : SharedPreferences {
    val values = HashMap<String, Any?>()

    override fun getAll(): Map<String, *> = HashMap(values)
    override fun getString(key: String, defValue: String?) = values[key] as String? ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: Set<String>?) = (values[key] as Set<String>?)?.toSet() ?: defValues
    override fun getInt(key: String, defValue: Int) = values[key] as Int? ?: defValue
    override fun getLong(key: String, defValue: Long) = values[key] as Long? ?: defValue
    override fun getFloat(key: String, defValue: Float) = values[key] as Float? ?: defValue
    override fun getBoolean(key: String, defValue: Boolean) = values[key] as Boolean? ?: defValue
    override fun contains(key: String) = key in values
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val changes = HashMap<String, Any?>()
        private val removed = HashSet<String>()
        private var clear = false
        override fun putString(key: String, value: String?) = apply { changes[key] = value }
        override fun putStringSet(key: String, values: Set<String>?) = apply { changes[key] = values?.toSet() }
        override fun putInt(key: String, value: Int) = apply { changes[key] = value }
        override fun putLong(key: String, value: Long) = apply { changes[key] = value }
        override fun putFloat(key: String, value: Float) = apply { changes[key] = value }
        override fun putBoolean(key: String, value: Boolean) = apply { changes[key] = value }
        override fun remove(key: String) = apply { removed += key }
        override fun clear() = apply { clear = true }
        override fun commit(): Boolean { apply(); return true }
        override fun apply() {
            if (clear) values.clear()
            removed.forEach { values.remove(it) }
            // Android: putting null removes the key
            changes.forEach { (k, v) -> if (v == null) values.remove(k) else values[k] = v }
        }
    }
}

/** A Context with real folders below [root] and in-memory preferences. */
class FakeContext(val root: File) : ContextWrapper(null) {
    val prefs = HashMap<String, FakePrefs>()
    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = prefs.getOrPut(name) { FakePrefs() }
    override fun getFilesDir() = File(root, "files").apply { mkdirs() }
    override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
    override fun getExternalCacheDir() = File(root, "external-cache").apply { mkdirs() }
    override fun getExternalFilesDir(type: String?) = File(root, "external").apply { mkdirs() }
    override fun getApplicationContext(): Context = this
    override fun getPackageName() = "app.ivan"
}

/** A straight track north from (46, 14): [n] points [stepM] apart, optional elevations. */
fun straightTrack(n: Int = 11, stepM: Double = 100.0, name: String = "T", ele: (Int) -> Double? = { null }): Track =
    Track(name, List(n) { TrackPoint(46.0 + it * stepM / 111_195.0, 14.0, ele(it)) })

fun gpxXml(name: String = "Test", points: List<Pair<Double, Double>> = listOf(46.0 to 14.0, 46.01 to 14.0)) =
    """<?xml version="1.0" encoding="UTF-8"?>
<gpx version="1.1" creator="t" xmlns="http://www.topografix.com/GPX/1/1"><trk><name>$name</name><trkseg>
${points.joinToString("\n") { (la, lo) -> """<trkpt lat="$la" lon="$lo"/>""" }}
</trkseg></trk></gpx>"""
