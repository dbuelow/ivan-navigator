# Third-party components and data

Ivan itself is licensed under the GNU General Public License v3.0 (see `LICENSE`). The components below keep their own
licenses.

## Bundled in the app

| Component | Use | License |
|-----------|-----|---------|
| [Mapsforge](https://github.com/mapsforge/mapsforge) 0.30.0 | Map engine (rendering of `*.map` files) | LGPL-3.0 |
| [Elevate](https://www.openandromaps.org/en/legend/elevate-mountain-hike-theme) map theme by Tobias Kühn | Map style, `app/src/main/assets/Elevate.zip`, unmodified. Its full license text is in `read_me_elevate.txt` inside the archive. | CC BY-NC-SA 4.0 – **non-commercial use only** |
| [Inter](https://rsms.me/inter/) font by The Inter Project Authors | UI font, `module-api/src/main/res/font/inter.ttf` (subset to Latin) | SIL Open Font License 1.1 (`module-api/licenses/Inter-OFL.txt`) |
| [AndroidSVG](https://github.com/BigBadaboom/androidsvg) 1.4 | SVG symbols of the map theme | Apache-2.0 |
| AndroidX / Jetpack Compose, Kotlin, kotlinx.coroutines | App framework | Apache-2.0 |
| Geoid grid `core/src/main/resources/app/ivan/core/geoid-1deg.bin` | Sea-level heights before Android 14; sampled from Android's `AltitudeConverter` (EGM2008) | Apache-2.0 (Android Open Source Project) |

Because of the Elevate theme, the app as a whole (APK) may only be passed on for non-commercial use.

## Data downloaded at runtime (on the user's request)

| Data | Source | License / terms |
|------|--------|-----------------|
| Maps (`*.map`) | [OpenAndroMaps](https://www.openandromaps.org) via the GWDG mirror | Map data © OpenStreetMap contributors, [ODbL](https://opendatacommons.org/licenses/odbl/). OpenAndroMaps is free for private use and financed by donations. |
| Elevation tiles (`*.hgt`) | [Mapzen Terrain Tiles](https://registry.opendata.aws/terrain-tiles/) on AWS Open Data | Attribution as listed by the [data sources](https://github.com/tilezen/joerd/blob/master/docs/attribution.md) (SRTM, EU-DEM, GMTED and others) |

Ivan names all of these in the app ("About" and the download pages).
