# Ivan – the navigator: modules

Ivan has a stable core – map, tracks, navigation, cockpit – and optional **feature modules** on top.
The rider switches modules on in Menu → Modules; all are off by default. A module that is off runs no
code and shows nothing.

## Gradle modules

```
:core               pure Kotlin logic (GPX, matching, geoid) – no Android
:module-api         what a feature module may use: IvanModule, ModuleHost, MapOverlay/MapFrame,
                    StatusChip, shared menu building blocks (app.ivan.module.ui: Card, Tile, TileGrid, SettingRow, LinkRow, Segments, PageHeader, IvanIcons, theme with the Inter font, km)
:app                the core app; Modules.kt lists the built-in modules and switches them
:modules:recording  ride recording (first module)
:modules:ridelog    ride log for field tests (debug module)
:modules:autostart  Ivan opens by itself after the device started (hardwired navigation tablets)
:modules:engine     engine data from an OBD Bluetooth adapter (read only)
```

A feature module depends on `:module-api` only (which brings `:core`), never on `:app` – the build
fails if it reaches into the core. The core does not know any module except for the one list in
`app/.../modules/Modules.kt`.

## Where a module may appear (fixed places)

| Place | API | Example (recording) |
|---|---|---|
| Card on the menu start page | `MenuCard()` | start/stop |
| Row in Menu → Modules – the whole row is its switch; on, the feature works at once | `title`, `description` (one line), `icon` | "Ride recording" |
| Under its row while on: what it needs then, short | `Inline(host, openDetail)` | start/stop + "Recordings · 3 · 142 km ›" |
| Own list page, opened from `Inline` | `detailTitle`, `Detail()` | the recordings |
| Marker in the status line | `statusChip` | red "● REC" (also pushes the corner cards down on narrow phones) |
| Values on the map, top left below the status line | `mapLine` | engine data: "Coolant 82 °C · 14.1 V" |
| Switches for them in Menu → Display, while on | `displayTitle`, `DisplaySettings()` | engine data: one switch per value |
| Ivan comes on the screen or leaves it | `onVisible()` | engine data: connected only while visible |
| Layer on the map (above tracks, below the track ridden on) | `mapOverlay` | red breadcrumb |
| Text of the GPS notification | `notificationText` | "Recording ride · 42.3 km" |
| GPS stays on in the background | `keepsGpsRunning` | while recording |
| Every GPS fix | `onFix()` | writes points |
| Navigation result per fix | `onNavigation()` | ride log: match, off-track … |
| Track ridden on changed – Ivan picked another one or it was set (and once when switched on) | `onTrack()` | ride log: track line + track copy |
| Satellites found and used, about once a second – also before the first fix | `onSatellites()` | ride log: reception |
| What the module measures, for the ride log | `logValues` (read through `ModuleHost.logValues`) | engine data: all values while a ride is logged |
| Drawing statistics (once a minute while visible) | `wantsFrameStats` + `onFrames()` | ride log |
| Own manifest entries (receiver, permissions) – enabled only while on | `onEnable()`/`onDisable()` switch the component | start with the device: boot receiver |

Modules with `debug = true` (testing, field tests) are listed in the "Developer" section of Menu → Modules, collapsed
until the rider opens it (also in release builds, for field tests).
A module that records something uses `RecordControl()` (MenuKit) under its row: green Start, red label and
Stop while running – the same for every module. Shared helpers for module files: `shareFile()` and `rememberSaveAs()` (module-api); each module that shares files
declares its own FileProvider subclass and authority (e.g. `${applicationId}.ridelog`).

## Ride log and replay

The ride log (debug module) writes `Android/data/app.ivan/files/ridelog/ride-log_<day>.jsonl` – format in
`core/.../ridelog/RideLogFormat.kt` – plus a copy of every track ridden on in `ridelog/tracks/<fingerprint>.gpx`.
GPS inputs are logged at full precision, so a replay feeds the navigation exactly the same fixes:

    adb pull /sdcard/Android/data/app.ivan/files/ridelog testdata/ridelogs
    ./gradlew :core:replay                      # or --args="<logs or folders> [--gpx <folder>]"

Besides the fixes it holds lines a replay skips: `sats` (reception, once a second), `engine` (engine data on every change,
while the module is on and connected), `device` and `frames`. `rx` is the same clock in all of them.

Subfolders count (the pull above creates `testdata/ridelogs/ridelog/`); each folder is replayed as one history.

It reports, per result field (off-track, wrong direction, snapping, curves, distances …), where the current
code now decides differently than on the road.

Switched on, the ride log writes nothing until "Start" under its row; then it records while GPS runs, until "Stop" (a
replay works either way), "Logs & replay" opens the list. To *watch*
a logged ride, that list has a Replay button per file (1×/5×/20×): `ModuleHost.replay()` plays the
fixes instead of GPS (marked simulated, not recorded or logged) and follows the logged tracks – found in the track list
by fingerprint, or added from the log's copy. A bar on the map shows the ride's time of day; its slider jumps to any
point (pauses shortened to 3 s; the track followed there is followed, the navigation starts afresh) and a button
changes the speed. During a replay Ivan doesn't pick tracks by itself; when it ends (or "Stop replay"), the track ridden on before returns. The core test `RideLogReplayTest` also prints a report for
logs in `testdata/ridelogs` (gitignored – they contain positions).

Switched on the first time, the module brings a **Demo ride** (`modules/ridelog/src/main/assets/demo/`): a 77-minute
synthetic ride on a loop of about 56 km in the Achterhoek (Netherlands), almost half of it unpaved, with a short stop and a
wrong turn – to try Replay without a ride of one's own. It needs the Netherlands map (Menu → Maps); without it the
menu says so. Deleted, it stays deleted. The route is made from OpenStreetMap data (© OpenStreetMap contributors,
ODbL) along ways open to motorcycles, not checked on site. A newer demo in an update replaces one that is still there.

## Engine data

Reads values from the bike's engine control unit through a Bluetooth adapter with an ELM327 command set (classic
Bluetooth, serial port profile). `Elm327.kt` speaks to the adapter, `EngineReader.kt` asks round by round and reconnects,
`EngineValue.kt` holds the values: standard OBD-II mode 01 only, so it isn't tied to one bike. Which ones a bike offers is
asked at the start. **Read only:** it never clears trouble codes and writes nothing to the bike. `FakeTuareg` in the tests
answers like the bike it was built with (Aprilia Tuareg 660).

Modules never change the core's pages (Ride, Tracks, Maps & terrain, Display) beyond their own section in Display. New places are added to
the API only when a concrete module needs one.

## Lifecycle

- `onEnable(host)`: when switched on and at every app start while on (the recording continues an
  interrupted ride here).
- `onDisable()`: when switched off – finish what is running, keep the user's data. If switching off
  ends something, `disableWarning()` returns the question shown first.
- Errors thrown by a module are logged by `Modules` and never stop navigation.

## Adding a module

1. `modules/<name>/build.gradle.kts` like `modules/recording` (Android library, depends on `:module-api`),
   include it in `settings.gradle.kts`, add `implementation(project(":modules:<name>"))` to `:app`.
2. One `object <Name>Module : IvanModule()` with a stable `id`.
3. Add it to `Modules.all`.
