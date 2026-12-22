package app.ivan.ui

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.ivan.BuildConfig
import app.ivan.R
import app.ivan.module.ui.Card
import app.ivan.module.ui.Divider
import app.ivan.module.ui.IconSquare
import app.ivan.module.ui.IvanIcons
import app.ivan.module.ui.PageHeader
import app.ivan.module.ui.SectionTitle

/** Safety and liability, in About and once at the first start. */
internal val SAFETY_TEXTS = listOf(
    "Ivan is an aid. Maps, tracks and the GPS position can be wrong, outdated or incomplete – a way on the map does not " +
        "mean that you may ride it, or that you can.",
    "Traffic rules, signs, closures, nature reserves and private land always come first, and so does what you see in front " +
        "of you. Set Ivan up while standing, not while riding.",
    "You use Ivan at your own risk. It is free software and comes without any warranty, as far as the law permits " +
        "(GNU GPL v3, sections 15 and 16).",
)

private const val INDEPENDENT =
    "Ivan is an independent project. The projects named here do not run it, do not endorse it and are not responsible for it."

/** Ivan, then every project it builds on in a card of its own, then safety and liability. Two columns when wide. */
@Composable
internal fun AboutPage(onBack: (() -> Unit)?) {
    PageHeader("About", onBack)
    val ivan = @Composable {
        Card {
            Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.ivan_logo), "Ivan logo", Modifier.height(96.dp))
                Column(Modifier.padding(start = 18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Ivan – the navigator", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                    Text("Version ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Column(Modifier.padding(start = 18.dp, end = 18.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Off-road motorcycle navigation with offline maps and GPX tracks.", style = MaterialTheme.typography.bodyLarge)
                AboutText("No account, no ads, no tracking. Free software (GPL-3.0) – Ivan is free and is never sold.")
            }
            Divider()
            WebLink("Source code, guide and releases", "github.com/dbuelow/ivan-navigator")
        }
    }
    val safety = @Composable {
        SectionTitle("Safety & liability")
        Card {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SAFETY_TEXTS.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                AboutText(INDEPENDENT)
            }
        }
    }
    val projects = @Composable {
        SectionTitle("Built on the work of others")
        Project(
            IvanIcons.Map, "OpenAndroMaps", "The offline maps", "CC BY-NC-ND 4.0 (creativecommons.org/licenses/by-nc-nd/4.0)",
            "Free, made by volunteers and financed by donations. If you ride with these maps, please support the project.",
            listOf("Donate" to "openandromaps.org/en/donate", "License" to "openandromaps.org/en/license"),
        )
        Project(
            IvanIcons.Route, "OpenStreetMap", "The map data", "Open Database License (ODbL)",
            "Map data © OpenStreetMap contributors – people who map their area, also the trails.",
            listOf("Copyright" to "openstreetmap.org/copyright"),
        )
        Project(
            IvanIcons.Style, "Elevate", "The map style, by Tobias Kühn",
            "CC BY-NC-SA 4.0 (non-commercial), CC BY-ND 4.0 (commercial, unmodified)",
            "Uses Elevate map theme by Tobias Kühn, included unmodified and complete.",
            listOf(
                "Legend" to "openandromaps.org/en/legend/elevate-mountain-hike-theme",
                "Licenses" to "openandromaps.org/wp-content/users/tobias/licenses.txt",
            ),
        )
        Project(
            IvanIcons.Layers, "Mapsforge", "The map engine", "LGPL-3.0", "Draws the map from the files on this device.",
            listOf("Project" to "github.com/mapsforge/mapsforge"),
        )
    }
    val more = @Composable {
        SectionTitle("Also used")
        Card {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AboutText("$OVERVIEW_CREDITS Optional, not part of Ivan – only downloaded when you choose it.")
                AboutText("Elevation data: Mapzen Terrain Tiles on AWS (SRTM, EU-DEM, GMTED and others).")
                AboutText(
                    "Font Inter (SIL Open Font License 1.1) · AndroidSVG, AndroidX, Jetpack Compose, Kotlin and the geoid grid of the " +
                        "Android Open Source Project (Apache-2.0) · demo ride: route from OpenStreetMap data (ODbL).",
                )
            }
            Divider()
            WebLink("All components and licenses", "github.com/dbuelow/ivan-navigator/blob/main/THIRD_PARTY.md")
        }
    }
    val gap = Arrangement.spacedBy(10.dp)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 760.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = gap) { ivan(); safety() }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = gap) { projects(); more() }
            }
        } else {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = gap) { ivan(); projects(); more(); safety() }
        }
    }
}

/** One project Ivan builds on: name, what it is for, its license, a word on it, links ([links]: label to address). */
@Composable
private fun Project(icon: ImageVector, name: String, role: String, license: String, text: String, links: List<Pair<String, String>>) {
    Card {
        Row(Modifier.padding(start = 18.dp, end = 18.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            IconSquare(icon)
            Column(Modifier.padding(start = 14.dp)) {
                Text(name, style = MaterialTheme.typography.titleLarge)
                Text(role, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
        }
        Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            AboutText(license)
        }
        links.forEach { (label, address) -> Divider(); WebLink(label, address) }
    }
}

/** Opens [address] (without https://) in the browser; it is always readable, for devices without one or offline. */
@Composable
private fun WebLink(label: String, address: String) {
    val browser = LocalUriHandler.current
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .clickable {
                runCatching { browser.openUri("https://$address") }.onFailure { Toast.makeText(context, "No browser on this device", Toast.LENGTH_SHORT).show() }
            }
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            AboutText(address)
        }
        Icon(IvanIcons.Open, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AboutText(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Once, at the first start: [SAFETY_TEXTS]; goes only with its button. */
@Composable
internal fun SafetyNotice(onUnderstood: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Before you ride") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SAFETY_TEXTS.forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
            }
        },
        confirmButton = { Button(onClick = onUnderstood) { Text("Understood") } },
    )
}
