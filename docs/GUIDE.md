# Ivan – the navigator: user guide

For version 0.5.0. The menu texts are in English, as in the app.

**Before you ride:** Ivan is an aid. Maps, tracks and the GPS position can be wrong, outdated or incomplete. Traffic rules,
signs, closures, nature reserves and private land always come first. Set Ivan up while standing, not while riding. You use
it at your own risk, see [Safety and liability](../README.md#safety-and-liability).

- [First start](#first-start)
- [The map](#the-map)
- [Tracks](#tracks)
- [Riding](#riding)
- [The menu](#the-menu)
- [Maps & terrain](#maps--terrain)
- [Display](#display)
- [Modules](#modules)
- [Your files](#your-files)
- [When something is odd](#when-something-is-odd)

## First start

1. Install the APK from [Releases](../../../releases) (Android 10 or newer). Android asks you to allow installing from
   this source.
2. Read and confirm the safety notice. It shows once.
3. **Get a map.** "Choose a region" lists the OpenAndroMaps regions with their size; Wi-Fi is recommended. If you already
   have a `*.map` file on the device, "Pick file" uses it.
4. Allow the location permission – "precise", otherwise Ivan can't navigate. Notifications are used for GPS in the
   background and for downloads.
5. Import a GPX track (optional): Menu → Tracks → Import, or open a GPX or ZIP file with Ivan from another app.

After that Ivan needs no network. It goes online only for downloads you start.

## The map

| You do | Ivan does |
|---|---|
| Tap the map | Shows the buttons for 10 seconds: Menu, Track up / North up, Center, − zoom + |
| Drag, pinch, twist with two fingers | Moves, zooms, turns the map and stops following your position |
| Volume keys | Zoom in and out, also with gloves or in the rain |
| Long-press a place | Shows its distance: straight line and along the track |
| Tap a waypoint | Shows its name, text and distance |

- **Center** goes back to your position. It is yellow while the map was moved by hand. While you ride, Ivan also goes back
  by itself 10 seconds after your last touch.
- **Track up** turns the map in the direction you ride, with your position in the lower third. **North up** keeps north on
  top. If you turned the map by hand, the first tap on North up turns it back.
- The direction comes from GPS and exists only while moving. To turn the map while standing, switch on
  "Compass when standing" (Menu → Display); the device needs a compass.

## Tracks

There is no "Follow" button. Show the tracks you may want to ride, and Ivan picks the one you ride on:

- Ride onto a shown track and after a few seconds Ivan follows it, in the direction you ride. "Now on: …" says which one.
- At the end of a track, Ivan takes over the next shown one, for example the next day of an ACT.
- Where tracks run side by side, Ivan stays on yours. If you turn onto another shown track, it first warns (off track) and
  switches after about 20 seconds or 300 m.
- More than 1 km away from the track, Ivan follows nothing.

Menu → Tracks:

- **On map** switches a file or a single track on and off. Ivan only picks from the tracks on the map.
- **Info** shows length, climb, start and end, and what continues at the end.
- Tap a file with several tracks to open it. **Long-press** a file to delete it.
- From 6 tracks on there is a search and a filter.

While tracks are shown, GPS keeps running with the screen off. Hide all tracks to save the battery.

## Riding

Everything you read while riding is in one panel at the edge of the map; you choose its parts and its place in Menu → Display.
**A tap on the panel** extends it: more detail, with the map beside it. Another tap makes it compact again.

On a track:

- **Next curve** with its distance and how sharp it is
- **Distance left**, and the distance to the next waypoint, fuel station, gate, barrier or ford
- **Climb ahead** and the elevation profile, if there is elevation data
- **Off track:** a line, an arrow and the distance back to the track
- **Wrong direction:** a red banner; "Reverse track" turns the track around

Fuel stations, gates, fords and the surface come from the map. They are only as good as the OpenStreetMap data, so never
rely on a fuel station being open or even there.

**GPS:** without a position Ivan shows how the search is going. After a long time switched off, or indoors, it can take
minutes. "No permission" and "location off" can be tapped to open the right settings.

## The menu

Swipe sideways to go through Ride, Tracks, Maps & terrain, Display and Modules, or use the tiles. On a sub-page a swipe to
the right goes back. Start the swipe a little inside the screen: from the very edge Android takes it as "Back".
On wide screens the sections stay on the left and the page opens beside them. ⓘ opens About, ✕ closes the menu.

The start page shows the track you are on, with its length, climb, fuel, surface and obstacles, and four shortcuts: day / night, auto-zoom, compass and contrast.

## Maps & terrain

<img src="screenshots/maps.jpg" width="270" alt="Maps and terrain: installed maps, world overview and terrain data">

- **Download maps:** [OpenAndroMaps](https://www.openandromaps.org) by region. Several maps are shown together, also across
  borders. The same page checks for updates.
- **World overview** (optional, from about 330 MB): a picture map for zooming far out, down to zoom level 2. Without it Ivan
  zooms out to level 5, slowly with many maps. It is always north up.
- **Terrain** next to a map loads the elevation data of its area: hillshading, and elevation for tracks without it.
  "Choose" uses a folder with your own `*.hgt` files instead.

OpenAndroMaps is free and financed by donations. If you ride with these maps, please
[support the project](https://www.openandromaps.org/en/donate).

## Display

<img src="screenshots/display.jpg" width="270" alt="Display page: panel, panel position, day and night, options while riding">
<img src="screenshots/compass.jpg" width="540" alt="Map turned by the compass, with the needle at the top right">

All switches are off at first, except next curve, distance left and points ahead.

| Setting | What it does |
|---|---|
| **Panel** | Compact, or extended with more detail. The same as a tap on the panel |
| **Panel position** | Left, right, top or bottom. Landscape and portrait each keep their own |
| **Day / night** | Map colors; Auto switches at sunset and sunrise |
| **High contrast** | Stronger colors for bright sunlight |
| **Auto-zoom** | Close when slow, wider when fast. Zooming by hand pauses it for 10 seconds, or longer while you stand |
| **Compass when standing** | Track up also while stopped, with the device's compass. Metal and magnets nearby, such as a tank bag, disturb it |
| **Show compass** | A needle on the map (red = north) while the compass turns it |
| **Clock and battery** | Also the altitude, except in a compact panel at the left or right |
| **Speed** | With the surface. A GPS problem takes its place, even if speed is off |
| **Engine data** | One switch per value and the coolant warning; only while the [module](#engine-data) is on |
| **Next curve** | Off the track, the way back takes its place, even if the curve is off |
| **Distance left** | With a bar for the share done |
| **Points ahead** | The nearest one; extended, the next gate, barrier or ford, fuel, waypoint and climb |
| **Elevation** | Profile of the next 10 km |
| **Zoom level** | Shows the level for a moment when you zoom with the keys |
| **Track by surface** | Colors the track: paved, gravel, unpaved, trail |
| **Map size** | Everything on the map: roads, symbols, names and tracks. Larger is easier to read but shows less area |
| **Text size** | Only the names on the map, on top of the map size |
| **Hide POI symbols** | Fuel, parking, food and the like; roads, barriers and names stay |
| **Accent color** | Menu, buttons and the panel |

Where there is little room, the panel leaves out its last parts first. Speed and the way back always stay.

## Modules

Extras beyond navigation, all off by default. The whole row is the switch.

- **Ride recording** records your ride as GPX, also with the screen off. Share or save it, or add it as a track. A
  recording goes on after a restart until you stop it.
- **Engine data** shows values from the bike in the panel, see [below](#engine-data).
- **Start with the device** opens Ivan when the device starts, for tablets wired to the bike. It needs Android's "Display
  over other apps" permission.
- **Ride log** (in "Developer") is for testing Ivan. It brings a demo ride in the Netherlands you can replay at home, and logs your
  own rides after "Start" (positions, satellites, engine data if connected) – in the background only while a track is shown.

### Engine data

Coolant temperature, battery voltage, intake air temperature, engine speed and the bike's own speed, read from the
diagnostic socket. You need an OBD adapter with **classic Bluetooth** (ELM327 compatible) and, on most motorcycles, a cable
that fits the bike's socket. Tried so far only with an Aprilia Tuareg 660 and a vLinker MC+; adapters with Bluetooth LE or
Wi-Fi only don't work.

1. Plug in the adapter and switch the ignition on.
2. Pair the adapter in Android's Bluetooth settings. A vLinker may show up there twice: take "vLinker MC-Android".
3. Menu → Modules → Engine data: switch it on, allow "Nearby devices" and choose the adapter.
4. Menu → Display → Engine data: choose what is in the panel. Coolant and voltage are on at first.

**Coolant warning** (also in Display, off at first): from the temperature you choose, the coolant is red in the panel, even if
its switch is off, until it has cooled down by 3 °C. Engines differ: ride until the engine is properly warm, look at "Highest
so far" and choose a value 5–10 °C above it. It adds to the bike's own warning light and doesn't replace it.

The voltage turns yellow when it is low: below 13.0 V with the engine running, below 12.0 V otherwise. "All
values" under the module's row shows everything at once, with the highest coolant temperature. Which values there are depends
on the bike.

Ivan only reads: it writes nothing to the bike and clears no trouble codes. It is connected only while Ivan is on the
screen. **On many bikes the socket has power with the ignition off too: unplug the adapter when you park for longer.**

## Your files

Everything stays on your device, in `Android/data/app.ivan/files` (reachable over USB, but not for other apps):

| Folder | Content |
|---|---|
| `maps` | Maps and the world overview |
| `dem` | Elevation data |
| `recordings` | Recorded rides (from Android 11; before that in Ivan's internal storage) |
| `ridelog` | Ride logs, if started (from Android 11) |

Imported tracks are kept in Ivan's internal storage. **Uninstalling Ivan deletes all of this** – save your recordings
first. An update keeps everything.

## When something is odd

| You see | Try |
|---|---|
| Empty, grey map | No map covers this area: Menu → Maps & terrain. After a jump it takes a moment to draw |
| "No map for this track" | Download the region the track lies in |
| Map doesn't turn | Track up must be on. While standing it needs "Compass when standing" |
| Map turns the wrong way while standing | Move the device in a figure of eight to calibrate the compass, and keep magnets away |
| Map doesn't follow | Tap Center |
| Ivan doesn't pick up a track | Is it "On map"? You have to ride along it, not just stand on it |
| No engine data | Ignition on, adapter plugged in and paired? Is another app or phone connected to it? |
| GPS keeps searching | Clear view of the sky; check that the location permission is "precise" |

Anything else: please open an [issue](../../../issues). Don't attach tracks or logs of your rides there, they contain your
positions.

<sub>Screenshots: demo route from OpenStreetMap data, © OpenStreetMap contributors (ODbL); map by OpenAndroMaps
(CC BY-NC-ND 4.0) with the Elevate theme by Tobias Kühn.</sub>
