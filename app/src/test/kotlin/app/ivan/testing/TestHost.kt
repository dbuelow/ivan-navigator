package app.ivan.testing

import android.content.Context
import app.ivan.module.ModuleHost
import app.ivan.module.ReplayStep
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import java.io.File

/** What a module sees of Ivan, recording the calls (module and page tests). */
class TestHost(override val context: Context, override val debugBuild: Boolean = false) : ModuleHost {
    override val replaying = MutableStateFlow(false)
    override val logValues = MutableSharedFlow<Pair<String, Map<String, Double>>>(replay = 1)
    val calls = mutableListOf<String>()
    var replayed: Pair<List<ReplayStep>, Double>? = null
    var addTrack: (File) -> String = { it.nameWithoutExtension }

    override fun startGps() { calls += "startGps" }
    override fun redrawMap() { calls += "redraw" }
    override fun addTrack(file: File): String { calls += "addTrack"; return addTrack.invoke(file) }
    override fun replay(steps: List<ReplayStep>, speed: Double) { replayed = steps to speed; replaying.value = true }
    override fun stopReplay() { calls += "stopReplay"; replaying.value = false }
}
