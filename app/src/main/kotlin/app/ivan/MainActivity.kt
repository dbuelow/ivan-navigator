package app.ivan

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.core.content.IntentCompat
import androidx.core.os.BundleCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.ivan.location.LocationHub
import app.ivan.location.NavService
import app.ivan.module.ui.IvanDarkTheme
import app.ivan.modules.Modules
import app.ivan.screen.FrameMonitor
import app.ivan.screen.MapScreen
import app.ivan.screen.zoomKeys
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch

/**
 * The only screen. Handles what comes from outside – shared/opened GPX files, hardware keys, "Quit" from
 * the notification, full screen – and shows [MapScreen] (see package app.ivan.screen).
 */
class MainActivity : ComponentActivity() {

    /** GPX file opened/shared from another app that still has to be imported. */
    private val incomingGpx: MutableState<Uri?> = mutableStateOf(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // "Quit" in the notification goes to the (non-exported) service, which tells us to close
        lifecycleScope.launch { LocationHub.quit.collect { finishAndRemoveTask() } }
        // Drawing statistics for modules that ask for them (ride log) – only while Ivan is visible
        val frames = FrameMonitor(window)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                try { Modules.wantFrameStats.collect { if (it) frames.start() else frames.stop() } } finally { frames.stop() }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                Modules.onVisible(true)
                try { awaitCancellation() } finally { Modules.onVisible(false) }
            }
        }
        // Full screen: hide status/navigation bars, swipe to show them briefly
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        if (savedInstanceState == null) handleIntent(intent)
        // A file shared before a map exists waits until the map screen is there – also across recreation
        savedInstanceState?.let { BundleCompat.getParcelable(it, KEY_PENDING_GPX, Uri::class.java) }?.let { incomingGpx.value = it }
        setContent {
            IvanDarkTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    MapScreen(incomingGpx)
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        incomingGpx.value?.let { outState.putParcelable(KEY_PENDING_GPX, it) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    // Volume keys zoom the map (usable with gloves and in rain; Ivan makes no sounds anyway)
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_VOLUME_UP -> { zoomKeys.tryEmit(+1); true }
        KeyEvent.KEYCODE_VOLUME_DOWN -> { zoomKeys.tryEmit(-1); true }
        else -> super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean =
        keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || super.onKeyUp(keyCode, event)

    override fun onDestroy() {
        // App is really finishing (not just rotated/covered) → stop the GPS service too
        if (isFinishing) NavService.stop(this)
        super.onDestroy()
    }

    private fun handleIntent(intent: Intent?) {
        val uri = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        }
        // Only content:// – a file:// URI from another app could point at Ivan's own private files
        if (uri != null && uri.scheme == "content") incomingGpx.value = uri
    }

    private companion object {
        const val KEY_PENDING_GPX = "pendingGpx"
    }
}
