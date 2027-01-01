package app.ivan.module

import android.content.Context
import androidx.compose.ui.graphics.vector.ImageVector
import app.ivan.core.nav.SatelliteReport
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking

private object PlainModule : IvanModule() {
    override val id = "plain"
    override val title = "Plain"
    override val description = ""
    override val icon: ImageVector get() = error("not drawn")
}

private object PlainHost : ModuleHost {
    override val context: Context get() = error("unused")
    override val debugBuild = false
    override fun startGps() = Unit
    override fun redrawMap() = Unit
    override fun addTrack(file: File) = ""
    override fun replay(steps: List<ReplayStep>, speed: Double) = Unit
    override fun stopReplay() = Unit
    override val replaying = MutableStateFlow(false)
}

class ModuleDefaultsTest {
    @Test
    fun `a module that has nothing for the ride log adds nothing`() = runBlocking {
        PlainModule.onSatellites(SatelliteReport.NONE)
        assertNull(PlainModule.logValues)
        assertEquals(emptyList(), PlainHost.logValues.toList())
    }
}
