# Ivan – the navigator: architecture

How the code is organized and why. Modules have their own page: [MODULES.md](../MODULES.md).

## Principles

- **Offline.** The network is used only for downloads the rider starts. No analytics, no crash reports.
- **The core stays small:** map, tracks, following a track. Everything else is a module, off by default.
- **Decisions are plain Kotlin.** What Ivan decides (matching, off track, curves, zoom …) lives in `:core` without Android,
  so it can be tested and replayed on a PC.
- **Files from outside are not trusted:** GPX, ZIP, map catalog and map files have limits and are fuzz-tested.
- **No device-specific code.** Sensors, screen sizes and GPS rates are detected while running.

## Gradle modules

```
:app ──────────► :module-api ──────► :core
  └► :modules:* ─► :module-api
```

| Module | Content |
|---|---|
| `:core` | GPX (`gpx`), navigation (`nav`), map catalog and elevation tiles (`download`), ride log format and replay (`ridelog`), geodesy, geoid, sun times |
| `:module-api` | What a feature module may use, and the shared look (`app.ivan.module.ui`) |
| `:app` | Map, screens, menu, GPS service, downloads, settings |
| `:modules:*` | Recording, engine data, start with the device, ride log |

Packages in `:app`:

| Package | Content |
|---|---|
| `location` | GPS service, `Navigation` (feeds the engine), `LocationHub` (the state everybody reads), compass, replay |
| `map` | `IvanMap` around Mapsforge, track and position layers, map files, terrain, world overview |
| `screen` | The riding screen: camera, overlays, dock, split guide, track control |
| `ui` | Menu pages and the cards on the map |
| `data` | What the map knows about a track: fuel, surface, obstacles, elevation – with a cache |
| `gpx`, `download`, `settings`, `modules` | Import and storage of tracks, downloads, settings, list of modules |

## From a GPS fix to the screen

```
GPS ─► NavService ─► Navigation ─► NavigationEngine (:core) ─► LocationHub.state ─► MapCamera ─► IvanMap
                          │                                          └────────────► cards, guide, notification
                          ├─► TrackSelector: which shown track is ridden
                          └─► modules: onFix, onNavigation
```

1. `NavService` is a foreground service, so navigation goes on with the screen off. It runs as long as something needs GPS:
   the visible app, shown tracks or a module.
2. `Navigation` cleans the fix (impossible speed, altitude just after the start) and calls the engine.
3. `NavigationEngine` matches the position to the track (`TrackMatcher`), smooths the heading and collects what is ahead.
   The result is one immutable `NavState`.
4. `PoseAnimation` moves the map evenly between two fixes, from 1 to 10 Hz. Frames only read the pose. If nothing moves, no
   frames are drawn.

## The map

Mapsforge draws the vector maps with the Elevate theme. Ivan adds:

- `OverlapAwareDataStore`: several maps at once without drawing overlapping areas twice
- Labels on a layer of their own, so they stay upright when the map turns
- `WorldOverview`: a raster map (MBTiles) that replaces the vector maps when zoomed far out
- A drawing buffer 1.2 times the screen diagonal: enough to turn without empty corners; more costs CPU on every frame
- `TouchGestureHandler.DELTA_TIME = -1`: Mapsforge otherwise drops turns less than 25 ms apart, and the map turns less far
  than the fingers

## User interface

Jetpack Compose with one activity. Values that change on every frame, such as the map's rotation, are read only while
drawing, so they don't rebuild the screen. While the menu covers the map, the map stands still.

Decisions and texts of the screens are plain functions beside the composables, for example `MenuText.kt`, with unit tests.

## Tests

| What | Where |
|---|---|
| Navigation, GPX, formats | Unit tests in `:core` |
| Screens and the whole riding screen | Compose tests with Robolectric in `:app`, no device needed |
| Untrusted files | Fuzz tests, deeper with `-Pfuzz.iterations=20000` |
| Real rides | `./gradlew :core:replay` compares logged rides with the current code |

The build fails below the minimum coverage of each module (`./gradlew coverage`). GitHub runs tests, coverage, lint and a
debug build on every push.

Dependencies are pinned by checksum in `gradle/verification-metadata.xml`.
