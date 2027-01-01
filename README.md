# Ivan – the navigator

Off-road motorcycle navigation for Android: offline maps, GPX tracks it follows by itself, large controls for gloves.
No account, no cloud, no ads, no tracking, no sounds.

<p>
  <img src="docs/screenshots/map.jpg" width="270" alt="Map with the track ridden on, speed, status line, curve, navigation and elevation cards">
  <img src="docs/screenshots/split.jpg" width="270" alt="Split riding view in portrait: the guide with curve, fields and progress above the map">
  <img src="docs/screenshots/menu.jpg" width="270" alt="Menu with the track ridden on, its figures and quick switches">
</p>
<p>
  <img src="docs/screenshots/split-landscape.jpg" width="820" alt="Split riding view in landscape: the guide on the left, the map on the right">
</p>
<sub>Screenshots: the Demo ride that comes with the Ride log module (Netherlands; route from OpenStreetMap data,
© OpenStreetMap contributors, ODbL), map by OpenAndroMaps (CC BY-NC-ND 4.0).</sub>

**Documentation:** [User guide](docs/GUIDE.md) · [Changelog](CHANGELOG.md) · [Architecture](docs/ARCHITECTURE.md) ·
[Modules](MODULES.md) · [Third-party components and licenses](THIRD_PARTY.md)

## What it does

- **Offline map** – [OpenAndroMaps](https://www.openandromaps.org) (Mapsforge format) with the Elevate theme: track
  grades, contour lines, hillshading. Several maps at once (across borders). Download regions in the app or add
  `*.map` files you already have. Optional world overview (OpenAndroMaps raster map, from 330 MB): zoomed far out it
  is shown instead of the maps – fast, north up.
- **GPX tracks** (TET, ACT, your own) – no "Follow" button: show the tracks you want, ride onto one and Ivan picks
  it up by itself, also the next one at a junction or the next day of an ACT. Distance to the track end and the tracks
  that continue there, arrow back to the track when off it, wrong-direction warning, next curve, gates, barriers and
  fords, the next fuel station, climb ahead, reverse direction. GPX and ZIP import, also via "share with Ivan".
- **Built for riding** – track-up or north-up, auto-zoom by speed, night map, high contrast, dark "Ivan Night" look,
  portrait and landscape (bike mount), one panel with what you choose, at the edge you choose, compact or extended by a tap,
  screen stays on, GPS keeps running in the background, 1–10 Hz receivers.
- **Optional modules**, all off by default: ride recording (GPX export), engine data from an OBD Bluetooth adapter (read
  only), start with the device (hardwired navigation tablets), ride log (debug). See [MODULES.md](MODULES.md).

## Install

Download the APK from [Releases](../../releases) and install it (Android 10 or newer; allow installing from this
source). Ivan needs the location permission; notifications are used for the background GPS and downloads.
Only the Engine data module asks for "Nearby devices" (Bluetooth), to talk to the OBD adapter.

Ivan goes online only for downloads you start: the map list and maps from the OpenAndroMaps mirror (GWDG) and
elevation tiles from AWS Open Data. Nothing else is sent anywhere – no analytics, no crash reports.

Ivan is young (0.3.x). It is tested with unit, screen and fuzz tests, on phones, a tablet and real rides. Main test device:
a HUGEROCK X72 navigation tablet (Android 16, 5 Hz GNSS); the long field test is still ahead. Reports of anything odd are
welcome (see below).

## Safety and liability

Ivan is an aid. Maps, tracks and the GPS position can be wrong, outdated or incomplete – a way on the map does not mean that
you may ride it, or that you can. Traffic rules, signs, closures, nature reserves and private land always come first, and so
does what you see in front of you. Set Ivan up while standing, not while riding.

You use Ivan at your own risk. It is free software and comes without any warranty, as far as the law permits (sections 15
and 16 of the [license](LICENSE)).

Ivan is an independent project. The projects it builds on (OpenAndroMaps, OpenStreetMap, Elevate, Mapsforge and others) do
not run it, do not endorse it and are not responsible for it.

## Build

Requirements: JDK 17+, Android SDK (compileSdk 37).

```sh
./gradlew assembleDebug        # debug build (includes "Simulate ride")
./gradlew test lint            # unit tests and lint
./gradlew assembleRelease      # release build
```

The unit tests include fuzz tests for untrusted files (GPX, ZIP, map catalog, map files) with a few hundred
mutated inputs each; a deeper run: `./gradlew test -Pfuzz.iterations=20000`.

The release build is signed only if `keystore/keystore.properties` exists (not in the repository):

```properties
storeFile=../keystore/your-release.jks
storePassword=…
keyAlias=…
keyPassword=…
```

Dependencies are checked against the checksums in `gradle/verification-metadata.xml`. After changing a dependency,
update them with `./gradlew --write-verification-metadata sha256 assembleDebug assembleRelease test lint`.

Project layout: `:core` (pure Kotlin: GPX, track matching, navigation), `:module-api`, `:app`, `:modules:*` –
details in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) and [MODULES.md](MODULES.md).

## Feedback and test data

Ivan is tested on real rides, but every rider, bike and region is different – feedback of any kind is welcome:
bug reports and ideas as [issues](../../issues), improvements as pull requests (for larger changes please open an
issue first: Ivan stays a lean offline track navigator).

Especially helpful are **GPX tracks** you ride and **ride logs** (Menu → Modules → Developer → Ride log → Start, see
[MODULES.md](MODULES.md)): they let me replay your ride and check track matching, warnings and performance on other
devices and in other terrain. These files contain your positions, so please don't attach them to a public issue –
open an issue saying what you have, and we agree on a private way to send it. Your data is treated confidentially:
used only for testing Ivan, never published or passed on, and deleted whenever you ask.

You are also welcome to dig in yourself: the Ride log page replays a logged ride on the map (slider, 1×/5×/20×),
and `./gradlew :core:replay` runs your logs against the current code and reports every point where the navigation
now decides differently – handy for finding a problem and for checking a fix (see
[MODULES.md](MODULES.md#ride-log-and-replay)). An issue or pull request based on such a finding is very welcome;
describe the spot (time of day, km along the track) instead of attaching the log if you'd rather keep your
positions private.

## License

Ivan is free software under the [GNU General Public License v3.0](LICENSE).

It bundles third-party components with their own licenses – among them the Elevate map theme by Tobias Kühn, included
unmodified (CC BY-NC-SA 4.0 / CC BY-ND 4.0). OpenAndroMaps maps are licensed CC BY-NC-ND 4.0; map data © OpenStreetMap
contributors (ODbL). The optional world overview is by Michael Bechtold (OpenAndroMaps), CC BY-SA. See
[THIRD_PARTY.md](THIRD_PARTY.md).
OpenAndroMaps is free and financed by donations – if you use its maps, consider
[supporting it](https://www.openandromaps.org/en/donate).
