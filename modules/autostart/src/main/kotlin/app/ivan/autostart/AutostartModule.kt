package app.ivan.autostart

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.ivan.module.IvanModule
import app.ivan.module.ModuleHost
import app.ivan.ui.Card
import app.ivan.ui.Hint
import app.ivan.ui.IvanIcons
import kotlinx.coroutines.delay
import androidx.core.net.toUri

private const val TAG = "Autostart"

/**
 * Module "Start with the device": Ivan opens by itself once the device has started – for navigation tablets
 * wired to the bike, which start with the ignition (and without a battery after every stall).
 *
 * Android blocks apps from opening themselves in the background; the exception is an app the user allowed to
 * "display over other apps" – that is all this permission is used for. Switched off, the start receiver is
 * disabled in the system: no code runs at all.
 */
// Holds only the application context – no leak
@SuppressLint("StaticFieldLeak")
object AutostartModule : IvanModule() {
    override val id = "autostart"
    override val title = "Start with the device"
    override val description = "Ivan opens when the device starts"
    override val details = "Ivan opens by itself when the device starts – for tablets wired to the bike"
    override val icon = IvanIcons.Power

    private var context: Context? = null

    /**
     * On in this process – set at every app start while the module is on (before the start receiver runs).
     * Android keeps the receiver switched on even when Ivan's data is cleared (module off again).
     */
    @Volatile internal var active = false
        private set

    override fun onEnable(host: ModuleHost) {
        context = host.context
        active = true
        setReceiver(host.context, true)
    }

    override fun onDisable() {
        active = false
        context?.let { setReceiver(it, false) }
    }

    internal fun setReceiver(context: Context, on: Boolean) {
        val state = if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        context.packageManager.setComponentEnabledSetting(
            ComponentName(context, BootReceiver::class.java), state, PackageManager.DONT_KILL_APP,
        )
    }

    @Composable
    override fun Page(host: ModuleHost) {
        val context = host.context
        // Asked again every second while the page is open – the rider comes back from Android's settings
        var allowed by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
        LaunchedEffect(Unit) { while (true) { allowed = Settings.canDrawOverlays(context); delay(1000) } }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Hint(
                "After the device has started, Ivan opens by itself – with your shown tracks, ready to pick the one you ride onto. " +
                    "For navigation tablets wired to the bike: they start with the ignition.",
            )
            Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Display over other apps", style = MaterialTheme.typography.titleMedium)
                    if (allowed) {
                        Text("Allowed – Ivan opens after the start.", style = MaterialTheme.typography.bodyMedium)
                    } else {
                        Text(
                            "Not allowed yet. Android only lets Ivan open itself with this permission " +
                                "(Ivan draws nothing over other apps).",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
                        )
                        Button(onClick = { openPermission(context) }) { Text("Allow") }
                        Text(
                            "Android may show a list of all apps: choose Ivan there and switch it on, then come back.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
            Hint(
                "With a PIN, pattern or password Android starts apps only after the first unlock: Ivan opens " +
                    "a few seconds after you unlock. A bike tablet without a lock (or with swipe) goes straight to the map.",
            )
            Hint(
                "Whether the device switches itself on when power comes is a setting of the device itself " +
                    "(often called “power on with charger”), not of Ivan.",
            )
        }
    }

    private fun openPermission(context: Context) {
        val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:${context.packageName}".toUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure { Log.w(TAG, "overlay settings not available", it) }
    }
}

/** Opens Ivan after the device has started. Enabled only while the module is on. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (decide(intent.action, AutostartModule.active) { Settings.canDrawOverlays(context) }) {
            BootDecision.IGNORE -> Unit
            // Module off but the receiver left on (Ivan's data was cleared): switch it off for good
            BootDecision.SWITCH_OFF -> { Log.i(TAG, "module off – start receiver switched off"); AutostartModule.setReceiver(context, false) }
            BootDecision.NOT_ALLOWED -> Log.i(TAG, "not allowed to open after the start")
            BootDecision.OPEN -> {
                val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
                runCatching { context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { Log.w(TAG, "could not open Ivan after the start", it) }
            }
        }
    }

    internal enum class BootDecision { IGNORE, SWITCH_OFF, NOT_ALLOWED, OPEN }

    internal companion object {
        /** What to do with a broadcast: only the device start counts; [allowed] is asked only when it matters. */
        fun decide(action: String?, moduleOn: Boolean, allowed: () -> Boolean): BootDecision = when {
            action != Intent.ACTION_BOOT_COMPLETED -> BootDecision.IGNORE
            !moduleOn -> BootDecision.SWITCH_OFF
            !allowed() -> BootDecision.NOT_ALLOWED
            else -> BootDecision.OPEN
        }
    }
}
