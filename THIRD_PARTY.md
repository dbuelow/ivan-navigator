# Third-party components and data

Ivan itself is licensed under the GNU General Public License v3.0 (see `LICENSE`). The components below keep their own
licenses.

## Bundled in the app

| Component | Use | License |
|-----------|-----|---------|
| [Mapsforge](https://github.com/mapsforge/mapsforge) 0.30.0 | Map engine (rendering of `*.map` files) | LGPL-3.0 |
| [Elevate](https://www.openandromaps.org/en/legend/elevate-mountain-hike-theme) map theme by Tobias Kühn | Map style, `app/src/main/assets/Elevate.zip`, unmodified. Its full license text is in `read_me_elevate.txt` inside the archive. | [CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/) for non-commercial use; [CC BY-ND 4.0](https://creativecommons.org/licenses/by-nd/4.0/) for commercial use of the unmodified theme ([licenses.txt](https://www.openandromaps.org/wp-content/users/tobias/licenses.txt)). OpenAndroMaps lists it under [CC BY-NC-ND 4.0](https://www.openandromaps.org/en/license). |
| [Inter](https://rsms.me/inter/) font by The Inter Project Authors | UI font, `module-api/src/main/res/font/inter.ttf` (subset to Latin) | SIL Open Font License 1.1 (`module-api/licenses/Inter-OFL.txt`) |
| [AndroidSVG](https://github.com/BigBadaboom/androidsvg) 1.4 | SVG symbols of the map theme | Apache-2.0 |
| AndroidX / Jetpack Compose, Kotlin, kotlinx.coroutines | App framework | Apache-2.0 |
| Demo ride `modules/ridelog/src/main/assets/demo/` (route `tracks/*.gpx` and the ride log on it) | Sample ride on the Ride log page | Route made from [OpenStreetMap](https://www.openstreetmap.org/copyright) data, © OpenStreetMap contributors, [ODbL 1.0](https://opendatacommons.org/licenses/odbl/); the route and the ride log are available under the ODbL as well. The positions of the ride are synthetic. |
| Geoid grid `core/src/main/resources/app/ivan/core/geoid-1deg.bin` | Sea-level heights before Android 14; sampled from Android's `AltitudeConverter` (EGM2008) | Apache-2.0 (Android Open Source Project) |

Ivan is free and never sold. If you pass on Ivan or a fork of it, keep these licenses: Elevate stays unmodified and
complete (the whole ZIP), and nothing may be charged for the OpenAndroMaps maps.

## Data downloaded at runtime (on the user's request)

| Data | Source | License / terms |
|------|--------|-----------------|
| Maps (`*.map`) | [OpenAndroMaps](https://www.openandromaps.org) via the GWDG mirror | Maps by OpenAndroMaps: [CC BY-NC-ND 4.0](https://creativecommons.org/licenses/by-nc-nd/4.0/) ([license page](https://www.openandromaps.org/en/license)). Map data © OpenStreetMap contributors, [ODbL](https://opendatacommons.org/licenses/odbl/). OpenAndroMaps is free and financed by donations. |
| World overview (`*.mbtiles`, optional) | [OpenAndroMaps general maps](https://www.openandromaps.org/en/downloads/general-maps) via the GWDG mirror (`openandromaps/world/`) | By Michael Bechtold, [CC BY-SA](https://creativecommons.org/licenses/by-sa/4.0/) (general-maps page and the file's metadata). Zoom 8 and in rendered from OpenAndroMaps maps (CC BY-NC-ND 4.0) with an adapted Elevate theme (CC BY-NC-SA 4.0); map data © OpenStreetMap contributors, ODbL. Low zooms from Natural Earth (public domain), [OpenTopoMap](https://opentopomap.org) (CC BY-SA), tile.openstreetmap.de (CC BY-SA), GIScience Heidelberg (korona.geog.uni-heidelberg.de: roads, hillshading), GEBCO bathymetry and a NASA GISS image. Used unmodified (night and contrast filters work on the screen only). |
| Elevation tiles (`*.hgt`) | [Mapzen Terrain Tiles](https://registry.opendata.aws/terrain-tiles/) on AWS Open Data | Attribution as listed by the [data sources](https://github.com/tilezen/joerd/blob/master/docs/attribution.md) (SRTM, EU-DEM, GMTED and others) |

Ivan names all of these in the app ("About" and the download pages).
