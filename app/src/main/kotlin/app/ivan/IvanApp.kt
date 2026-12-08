package app.ivan

import android.app.Application
import org.mapsforge.map.android.graphics.AndroidGraphicFactory

class IvanApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AndroidGraphicFactory.createInstance(this)
        // Switch on the feature modules that were on (e.g. a recording continues)
        app.ivan.modules.Modules.init(this)
        // Load the geoid grid (GPS height → sea level) before the first fix needs it
        kotlin.concurrent.thread(name = "geoid") { app.ivan.core.Geoid.heightM(0.0, 0.0) }
    }
}
