package app.ivan.engine

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.core.content.edit
import app.ivan.module.IvanModule
import app.ivan.module.ModuleHost
import app.ivan.module.StatusChip
import app.ivan.module.ui.IvanIcons
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/**
 * Module "Engine data": coolant temperature, voltage, … from an OBD adapter (ELM327-compatible, paired in Android's
 * Bluetooth settings), in the panel and on its own page. Reads only. Connected only while Ivan is visible: an adapter
 * on permanent power falls asleep when nobody asks – otherwise it would drain a small motorcycle battery.
 */
// Holds only the application context – no leak
@SuppressLint("StaticFieldLeak")
object EngineModule : IvanModule() {
    override val id = "engine"
    override val title = "Engine data"
    override val description = "Coolant temperature, voltage and more from an OBD adapter (Bluetooth)"
    override val icon = IvanIcons.Cockpit

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var context: Context? = null
    private var visible = false

    /** Opens the connection – replaced in tests. */
    var open: (Context, String) -> AdapterLink = Bluetooth::open

    private val _data = MutableStateFlow(EngineData())
    val data: StateFlow<EngineData> = _data.asStateFlow()

    private val _shown = MutableStateFlow(EngineValue.entries.filter { it.shownAtFirst }.toSet())
    /** Values shown in the panel (Menu → Display). */
    val shown: StateFlow<Set<EngineValue>> = _shown.asStateFlow()

    private val _warnAt = MutableStateFlow<Int?>(null)
    /** Coolant temperature (°C) from which it is red in the panel; null = no warning. */
    val warnAt: StateFlow<Int?> = _warnAt.asStateFlow()

    private val _adapter = MutableStateFlow<Adapter?>(null)
    /** The adapter the rider chose. */
    val adapter: StateFlow<Adapter?> = _adapter.asStateFlow()

    /** The page with all values is open: read them all. */
    @Volatile internal var pageOpen = false

    override val mapLine: StateFlow<List<StatusChip>> =
        combine(_data, _shown, _warnAt, ::mapLine).stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Ride logs being written: read all values for them. */
    private val logs = AtomicInteger()

    override val logValues: Flow<Map<String, Double>> =
        _data.map { d -> d.values.entries.associate { (v, x) -> v.name.lowercase() to x } }.distinctUntilChanged()
            .onStart { logs.incrementAndGet() }.onCompletion { logs.decrementAndGet() }

    override fun onEnable(host: ModuleHost) {
        val c = host.context
        context = c
        val p = prefs(c)
        _shown.value = EngineValue.entries.filter { p.getBoolean(key(it), it.shownAtFirst) }.toSet()
        _adapter.value = p.getString(ADDRESS, null)?.let { Adapter(p.getString(NAME, null) ?: it, it) }
        _warnAt.value = p.getInt(WARN_AT, 0).takeIf { it > 0 }
        _data.value = EngineData(maxCoolant = if (MAX_COOLANT in p) p.getFloat(MAX_COOLANT, 0f).toDouble() else null)
        restart()
    }

    override fun onVisible(visible: Boolean) {
        if (visible == this.visible) return
        this.visible = visible
        restart(if (visible) 0 else GRACE_MS)
    }

    override fun onDisable() {
        context = null
        restart()
        _data.value = EngineData()
    }

    internal fun setShown(v: EngineValue, on: Boolean) {
        _shown.update { if (on) it + v else it - v }
        context?.let { prefs(it).edit { putBoolean(key(v), on) } }
    }

    internal fun setWarnAt(celsius: Int?) {
        _warnAt.value = celsius
        _data.update { it.copy(hot = isHot(it.values[EngineValue.COOLANT], celsius, before = false)) }
        context?.let { prefs(it).edit { putInt(WARN_AT, celsius ?: 0) } }
    }

    /** What to read now: everything for the open page or a ride log, else what the map shows and the warning needs. */
    private fun wanted(): Set<EngineValue> = when {
        pageOpen || logs.get() > 0 -> EngineValue.entries.toSet()
        _warnAt.value != null -> _shown.value + EngineValue.COOLANT
        else -> _shown.value
    }

    /** Another adapter, or none ([a] null) – maybe another bike, so the highest temperature starts afresh. */
    internal fun choose(a: Adapter?) {
        val c = context ?: return
        prefs(c).edit { putString(ADDRESS, a?.address); putString(NAME, a?.name) }
        _adapter.value = a
        _data.value = EngineData()
        restart(forget = true)
    }

    /**
     * Connects if there is something to connect to, or ends the connection after [endAfterMs] (a moment outside Ivan,
     * e.g. in Android's settings, doesn't cost it). The old connection is closed before a new one is opened; [forget]
     * drops what it read.
     */
    internal fun restart(endAfterMs: Long = 0, forget: Boolean = false) {
        val old = job
        val c = context
        val a = _adapter.value
        val connect = c != null && a != null && visible
        if (connect && old?.isActive == true && endingSoon) { endingSoon = false; ending?.cancel(); return }
        ending?.cancel(); endingSoon = false
        if (!connect && endAfterMs > 0) {
            endingSoon = true
            ending = scope.launch { delay(endAfterMs); end(old) }
            return
        }
        job = scope.launch {
            end(old)
            if (forget) { _data.value = EngineData(); c?.let { prefs(it).edit { remove(MAX_COOLANT) } } }
            if (connect) {
                launch {
                    _data.map { it.maxCoolant }.distinctUntilChanged().collect { t -> if (t != null) prefs(c).edit { putFloat(MAX_COOLANT, t.toFloat()) } }
                }
                val r = EngineReader(_data, ::wanted, { _warnAt.value }) { open(c, a.address) }
                reader = r
                r.run()
            }
        }
    }

    /** The reader of the newest connection – only one runs at a time. */
    @Volatile private var reader: EngineReader? = null

    /** Set while the connection runs on for a moment after Ivan was left. */
    private var endingSoon = false
    private var ending: Job? = null

    private suspend fun end(running: Job?) {
        // Also when another restart came meanwhile: two connections at a time would disturb each other
        withContext(NonCancellable) {
            running?.cancel()
            reader?.interrupt()
            running?.join()
        }
        _data.update { it.copy(state = EngineState.OFF, values = emptyMap(), hot = false) }
    }

    private fun prefs(c: Context): SharedPreferences = c.getSharedPreferences("engine", Context.MODE_PRIVATE)
    private fun key(v: EngineValue) = "show_${v.name.lowercase()}"
    private const val ADDRESS = "adapter"
    private const val NAME = "adapterName"
    private const val WARN_AT = "warnCoolant"
    private const val MAX_COOLANT = "maxCoolant"
    private const val GRACE_MS = 10_000L

    @Composable
    override fun Inline(host: ModuleHost, openDetail: () -> Unit) = EngineInline(host.context, openDetail)

    override val detailTitle = "Engine data"

    @Composable
    override fun Detail(host: ModuleHost) = EnginePage()

    override val displayTitle = "Engine data in the panel"

    @Composable
    override fun DisplaySettings(host: ModuleHost) = EngineDisplaySettings()
}
