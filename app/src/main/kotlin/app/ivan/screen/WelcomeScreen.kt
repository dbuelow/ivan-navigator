package app.ivan.screen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ivan.core.download.OamCatalog
import app.ivan.download.DownloadJob
import app.ivan.download.DownloadRequest
import app.ivan.download.Phase
import app.ivan.module.ui.InterDisplay
import app.ivan.module.ui.IvanColors
import app.ivan.module.ui.IvanIcons
import app.ivan.module.ui.accentColors
import app.ivan.ui.DownloadPage
import app.ivan.ui.DownloadUi

/**
 * Welcome screen without any map: one task (get a map), one large primary action (download a region) and one
 * alternative (pick a *.map file). Steps 2 and 3 only show what comes next. Wide screens (bike tablet in landscape)
 * put the intro left and the actions right; narrow ones stack everything and scroll.
 */
@Composable
internal fun WelcomeScreen(onAddMaps: () -> Unit, downloads: DownloadUi) {
    var showDownload by rememberSaveable { mutableStateOf(false) }
    // Coming from the overview card: its group is open at once
    var openOverview by rememberSaveable { mutableStateOf(false) }
    if (showDownload) {
        // A full page, not a sheet: in landscape a sheet is narrower than the screen and the welcome screen shows beside it
        BackHandler { showDownload = false }
        Column(
            Modifier.fillMaxSize().background(IvanColors.Night).safeDrawingPadding().padding(horizontal = 24.dp, vertical = 16.dp),
        ) { DownloadPage(downloads, if (openOverview) setOf(OamCatalog.WORLD) else emptySet()) { showDownload = false } }
        return
    }
    val onDownload = { openOverview = false; showDownload = true }
    val onOverview = { openOverview = true; showDownload = true }
    val hasOverview = downloads.overviews.isNotEmpty()
    BoxWithConstraints(Modifier.fillMaxSize().background(IvanColors.Night).safeDrawingPadding()) {
        if (welcomeIsWide(maxWidth.value, maxHeight.value)) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 36.dp, vertical = 24.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(32.dp), verticalAlignment = Alignment.Top) {
                    Column(Modifier.width(300.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
                        Intro()
                        Steps(vertical = true)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        DownloadCard(onDownload, stackFacts = false, welcomeDownload(downloads.jobs))
                        OverviewCard(onOverview, hasOverview)
                        MapFileCard(onAddMaps, inline = true)
                    }
                }
                Credits(Modifier.padding(top = 18.dp))
            }
        } else {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 28.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Intro()
                Steps(vertical = false)
                DownloadCard(onDownload, stackFacts = true, welcomeDownload(downloads.jobs))
                OverviewCard(onOverview, hasOverview)
                MapFileCard(onAddMaps, inline = false)
                Credits(Modifier.padding(top = 8.dp))
            }
        }
    }
}

/** Two columns only where both fit side by side: the X72 in landscape (960×540 dp), tablets; not phones in landscape. */
internal fun welcomeIsWide(widthDp: Float, heightDp: Float): Boolean = widthDp >= 760f && widthDp > heightDp

/** A map download seen from the welcome screen: [progress] null = no figure yet (waiting, unpacking) or [failed]. */
internal data class WelcomeDownload(val text: String, val progress: Float?, val failed: Boolean = false) {
    val running get() = !failed
}

/**
 * The map download to show on the welcome screen after leaving the download page: the running one (and how many
 * more wait), otherwise the last failed one; null if there is none. Elevation downloads don't count – no map yet.
 */
internal fun welcomeDownload(jobs: List<DownloadJob>): WelcomeDownload? {
    val maps = jobs.filter { it.request is DownloadRequest.OamMap }
    val active = maps.filter { it.active }
    if (active.isEmpty()) return maps.lastOrNull { it.phase == Phase.FAILED }?.let { WelcomeDownload("Download failed: ${it.request.title}", null, failed = true) }
    val job = active.firstOrNull { it.phase != Phase.QUEUED } ?: active.first()
    val share = if (job.phase == Phase.DOWNLOADING && job.total > 0) (job.done.toFloat() / job.total).coerceIn(0f, 1f) else null
    val what = when (job.phase) {
        Phase.QUEUED -> "Waiting: ${job.request.title}"
        Phase.UNPACKING -> "Unpacking ${job.request.title}"
        else -> "Downloading ${job.request.title}" + (share?.let { " · ${(it * 100).toInt()} %" } ?: "")
    }
    val more = active.size - 1
    return WelcomeDownload(if (more > 0) "$what · $more more" else what, share)
}

private val Body = Color(0xFFC9D8DD)
private val StepLine = Color(0xFF3A5864)

@Composable
private fun Intro() {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier.size(40.dp).background(IvanColors.Tile, CircleShape).border(2.dp, accentColors.accent, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(IvanIcons.TrackUp, null, tint = accentColors.accent, modifier = Modifier.size(24.dp)) }
            Text("IVAN · THE NAVIGATOR", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp, color = IvanColors.Muted)
        }
        Text(
            "Let’s get you a map", fontFamily = InterDisplay, fontWeight = FontWeight.ExtraBold, fontSize = 38.sp, lineHeight = 42.sp,
            color = IvanColors.Text, modifier = Modifier.semantics { heading() },
        )
        Text("Ivan works fully offline. It needs one map of the area you ride in – once.", fontSize = 18.sp, lineHeight = 25.sp, color = Body)
    }
}

/** Step 1 (now) highlighted, 2 and 3 only for orientation. */
@Composable
private fun Steps(vertical: Boolean) {
    val steps = listOf(
        Triple("1", "Get a map", "now"),
        Triple("2", if (vertical) "Import a GPX track" else "GPX track", if (vertical) "optional · in the menu" else "optional"),
        Triple("3", "Ride", if (vertical) "no signal needed" else null),
    )
    if (vertical) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { steps.forEachIndexed { i, s -> Step(s, i == 0, Modifier.fillMaxWidth(), true) } }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { steps.forEachIndexed { i, s -> Step(s, i == 0, Modifier.weight(1f), false) } }
    }
}

@Composable
private fun Step(step: Triple<String, String, String?>, current: Boolean, modifier: Modifier, row: Boolean) {
    val (number, title, note) = step
    val box = if (current) modifier.background(IvanColors.Raised, RoundedCornerShape(14.dp)) else modifier
    val badge = @Composable {
        val m = Modifier.size(32.dp)
        Box(
            if (current) m.background(accentColors.accent, CircleShape) else m.border(2.dp, StepLine, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                number, fontSize = 17.sp, fontWeight = if (current) FontWeight.ExtraBold else FontWeight.Bold,
                color = if (current) accentColors.onAccent else IvanColors.Muted,
            )
        }
    }
    val texts = @Composable {
        Column {
            Text(title, fontSize = 17.sp, fontWeight = if (current) FontWeight.Bold else FontWeight.SemiBold, color = if (current) IvanColors.Text else Body)
            if (note != null) Text(note, fontSize = 14.sp, color = IvanColors.Muted)
        }
    }
    if (row) {
        Row(box.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            badge(); texts()
        }
    } else {
        Column(box.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { badge(); texts() }
    }
}

@Composable
private fun DownloadCard(onDownload: () -> Unit, stackFacts: Boolean, download: WelcomeDownload?) {
    WelcomeCard(BorderStroke(2.dp, accentColors.accent)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(IvanIcons.Save, null, tint = accentColors.accent, modifier = Modifier.size(40.dp))
            Text(
                "Download a map", fontFamily = InterDisplay, fontWeight = FontWeight.ExtraBold, fontSize = 27.sp,
                color = IvanColors.Text, modifier = Modifier.weight(1f).semantics { heading() },
            )
            Text(
                "RECOMMENDED", fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp, color = accentColors.onAccent,
                modifier = Modifier.background(accentColors.accent, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
        Text("Pick a country or region. Free OpenAndroMaps with trails and tracks, ready for off-road.", fontSize = 18.sp, lineHeight = 25.sp, color = Body)
        val facts = @Composable {
            Fact(IvanIcons.Wifi, "Wi-Fi recommended")
            Fact(IvanIcons.Info, "Size shown before you download")
        }
        if (stackFacts) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { facts() }
        else Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) { facts() }
        // A download started on the download page goes on in the background: show it here, the button leads back to it
        download?.let { DownloadStatus(it) }
        Button(
            onClick = onDownload, shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp).heightIn(min = 76.dp),
        ) {
            Text(if (download?.running == true) "Show download" else "Choose a region", fontSize = 23.sp, fontWeight = FontWeight.ExtraBold)
            Icon(IvanIcons.Chevron, null, modifier = Modifier.padding(start = 6.dp).size(30.dp))
        }
    }
}

@Composable
private fun DownloadStatus(d: WelcomeDownload) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            d.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2,
            color = if (d.failed) IvanColors.Attention else IvanColors.Text,
        )
        if (d.running) {
            val m = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))
            if (d.progress != null) LinearProgressIndicator(progress = { d.progress }, modifier = m, drawStopIndicator = {})
            else LinearProgressIndicator(modifier = m)
        }
    }
}

@Composable
private fun Fact(icon: ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(icon, null, tint = IvanColors.Muted, modifier = Modifier.size(18.dp))
        Text(text, fontSize = 15.sp, color = IvanColors.Muted)
    }
}

/** A tip, not a step: the optional world overview for a fast far-out view (installed: just says so). */
@Composable
private fun OverviewCard(onOpen: () -> Unit, installed: Boolean) {
    WelcomeCard(null, padding = 18.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Icon(IvanIcons.Map, null, tint = Body, modifier = Modifier.size(34.dp))
            Column(Modifier.weight(1f)) {
                Text("Tip: world overview", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = IvanColors.Text, modifier = Modifier.semantics { heading() })
                Text(
                    if (installed) "Installed – shown when you zoom far out"
                    else "Optional, about 330 MB: a fast view of whole countries when zoomed far out",
                    fontSize = 15.sp, color = IvanColors.Muted,
                )
            }
            if (!installed) OutlinedButton(
                onClick = onOpen, shape = RoundedCornerShape(16.dp), border = BorderStroke(2.dp, Color(0xFF5E7C87)),
                modifier = Modifier.heightIn(min = 60.dp),
            ) { Text("Show", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = IvanColors.Text) }
        }
    }
}

/** The alternative: a *.map file already on the device. [inline] = button right of the text (wide layout). */
@Composable
private fun MapFileCard(onAddMaps: () -> Unit, inline: Boolean) {
    val button = @Composable { m: Modifier ->
        OutlinedButton(
            onClick = onAddMaps, shape = RoundedCornerShape(16.dp), border = BorderStroke(2.dp, Color(0xFF5E7C87)),
            modifier = m.heightIn(min = 60.dp),
        ) { Text("Pick file", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = IvanColors.Text) }
    }
    WelcomeCard(null, padding = if (inline) 18.dp else 22.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Icon(IvanIcons.Folder, null, tint = Body, modifier = Modifier.size(34.dp))
            Column(Modifier.weight(1f)) {
                Text("I already have a map file", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = IvanColors.Text, modifier = Modifier.semantics { heading() })
                Text("A *.map file on this device or SD card", fontSize = 15.sp, color = IvanColors.Muted)
            }
            if (inline) button(Modifier)
        }
        if (!inline) button(Modifier.fillMaxWidth())
    }
}

@Composable
private fun WelcomeCard(border: BorderStroke?, padding: Dp = 24.dp, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(22.dp), color = IvanColors.Tile, border = border ?: BorderStroke(1.dp, IvanColors.Line),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(padding), verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
    }
}

@Composable
private fun Credits(modifier: Modifier = Modifier) {
    Text(
        "Map data © OpenStreetMap contributors · Maps OpenAndroMaps (CC BY-NC-ND 4.0) · Map theme Elevate by Tobias Kühn",
        style = MaterialTheme.typography.bodySmall, color = IvanColors.Muted, textAlign = TextAlign.Center,
        modifier = modifier.fillMaxWidth(),
    )
}
