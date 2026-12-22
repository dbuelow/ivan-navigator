package app.ivan.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ivan.module.IvanModule
import app.ivan.module.ModuleHost
import app.ivan.module.ui.Hint
import app.ivan.module.ui.IconSquare
import app.ivan.module.ui.IvanIcons
import app.ivan.module.ui.PageHeader
import app.ivan.module.ui.TileShape
import app.ivan.module.ui.accentColors
import app.ivan.module.ui.tileBorder

/** The module list, the open module page ([openId]) and whether the Developer section is expanded. */
class ModulesUi(
    val all: List<IvanModule>,
    val enabled: List<IvanModule>,
    val host: ModuleHost,
    val openId: String?,
    val onOpen: (String) -> Unit,
    val onToggle: (IvanModule, Boolean) -> Unit,
    val developer: MutableState<Boolean>,
)

/**
 * Menu → Modules: one block per module. Its row is its switch – on, the feature works at once; what it needs while on
 * (start/stop, a permission, the way to its list) shows right below the row. Debug modules sit in the "Developer"
 * section, collapsed until opened.
 */
@Composable
internal fun ModulesPage(ui: ModulesUi, onBack: (() -> Unit)?, onDetail: (String) -> Unit) {
    val toggle = rememberModuleToggle(ui)
    PageHeader("Modules", onBack)
    val (debug, features) = ui.all.partition { it.debug }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Hint("Extra features beyond navigation. Off, a module does nothing and shows nothing.")
        for (m in features) key(m.id) { ModuleBlock(m, m in ui.enabled, ui.host, toggle, onDetail) }
        if (debug.isNotEmpty()) {
            var open by ui.developer
            DeveloperHeader(open, debug.count { it in ui.enabled }) { open = !open }
            if (open) for (m in debug) key(m.id) { ModuleBlock(m, m in ui.enabled, ui.host, toggle, onDetail) }
        }
    }
}

/** "Developer" with what it is for and how many of its modules are on; a tap opens or closes the section. */
@Composable
private fun DeveloperHeader(open: Boolean, on: Int, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(min = 64.dp).clip(RoundedCornerShape(16.dp))
            .clickable(onClickLabel = if (open) "Collapse" else "Expand", onClick = onToggle)
            .semantics { stateDescription = if (open) "expanded" else "collapsed" }
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Developer", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                developerSubtitle(on), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            IvanIcons.Chevron, null, Modifier.size(28.dp).rotate(if (open) -90f else 90f),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Switching a module on or off; asks first if switching off ends something ([IvanModule.disableWarning]).
 */
@Composable
private fun rememberModuleToggle(ui: ModulesUi): (IvanModule, Boolean) -> Unit {
    var confirm by remember { mutableStateOf<Pair<IvanModule, String>?>(null) }
    confirm?.let { (m, text) ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Switch off “${m.title}”?") },
            text = { Text(text) },
            confirmButton = { TextButton(onClick = { confirm = null; ui.onToggle(m, false) }) { Text("Switch off") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
    return { m, want ->
        val warning = if (!want) m.disableWarning() else null
        if (warning != null) confirm = m to warning else ui.onToggle(m, want)
    }
}

/**
 * One module: its row (icon, name, what it does, switch – the whole row is the switch) and, while on, its own
 * controls below ([IvanModule.Inline]).
 */
@Composable
private fun ModuleBlock(m: IvanModule, on: Boolean, host: ModuleHost, toggle: (IvanModule, Boolean) -> Unit, onDetail: (String) -> Unit) {
    Surface(
        shape = TileShape, color = if (on) accentColors.soft else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = if (on) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)) else tileBorder(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 76.dp)
                    .toggleable(value = on, role = Role.Switch, onValueChange = { toggle(m, it) })
                    .padding(start = 14.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconSquare(m.icon)
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    Text(m.title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        m.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                Switch(checked = on, onCheckedChange = null)
            }
            if (on) {
                HorizontalDivider(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f))
                m.Inline(host) { onDetail(m.id) }
            }
        }
    }
}

/** A module's own page (its list) – only while it is on. */
@Composable
internal fun ModulePage(ui: ModulesUi, onBack: () -> Unit) {
    val m = ui.all.firstOrNull { it.id == ui.openId }
    val title = m?.detailTitle
    if (m == null || title == null || m !in ui.enabled) {
        PageHeader(m?.title ?: "Modules", onBack)
        Hint(if (m == null) "This module is not available." else "This module is off.")
        return
    }
    PageHeader(title, onBack)
    m.Detail(ui.host)
}
