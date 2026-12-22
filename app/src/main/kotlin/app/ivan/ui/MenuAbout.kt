package app.ivan.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.ivan.BuildConfig
import app.ivan.R
import app.ivan.module.ui.Card
import app.ivan.module.ui.PageHeader

@Composable
internal fun AboutPage(onBack: (() -> Unit)?) {
    PageHeader("About", onBack)
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Card {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(painterResource(R.drawable.ivan_logo), "Ivan logo", Modifier.height(88.dp))
                    Column(Modifier.padding(start = 18.dp)) {
                        Text("Ivan – the navigator", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                        Text("Version ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text(
                    "Off-road motorcycle navigation with offline maps and GPX tracks. Free software (GPL-3.0): github.com/dbuelow/ivan-navigator",
                    style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
        Card {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Maps", style = MaterialTheme.typography.titleSmall)
                AboutText(
                    "Maps by OpenAndroMaps – free, made by volunteers and financed by donations. If you ride with them, " +
                        "please support the project: openandromaps.org/en/donate",
                )
                AboutText(
                    "Maps by OpenAndroMaps: CC BY-NC-ND 4.0 (creativecommons.org/licenses/by-nc-nd/4.0), " +
                        "openandromaps.org/en/license. Map data © OpenStreetMap contributors (ODbL).",
                )
                AboutText(
                    "Uses Elevate map theme by Tobias Kühn, openandromaps.org/en/legend/elevate-mountain-hike-theme – " +
                        "included unmodified and complete. Licenses: CC BY-NC-SA 4.0 (non-commercial), CC BY-ND 4.0 " +
                        "(commercial, unmodified): openandromaps.org/wp-content/users/tobias/licenses.txt",
                )
                AboutText("$OVERVIEW_CREDITS Optional, not part of Ivan – only downloaded when you choose it.")
                AboutText("Ivan is free and is never sold.")
            }
        }
        Card {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Other components", style = MaterialTheme.typography.titleSmall)
                AboutText(
                    "Map engine Mapsforge (LGPL-3.0) · Font Inter (SIL Open Font License 1.1) · Elevation data: " +
                        "Mapzen Terrain Tiles on AWS (SRTM, EU-DEM, GMTED and others)",
                )
            }
        }
    }
}

@Composable
private fun AboutText(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
