# Changelog

What changed for riders. The full notes are on the [releases page](../../releases).

## 0.5.0 – 2027-01-01

- One panel for everything you read while riding, in place of the cards and the split view. Choose its parts and its place
  (left, right, top, bottom; landscape and portrait each keep their own) in Menu → Display.
- A tap on the panel extends it: more detail, with the map beside it.
- The map buttons have the look of the panel: one bar at the edge. The line for the time left glides.
- Next curve, distance left and points ahead can be switched off. GPS problems and the way back to the track always show.
- An import no longer fails when a track is deleted at the same moment.
- The ride log also holds the satellites with their signal and, with an OBD adapter connected, all engine data.

## 0.4.2 – 2026-12-28

- S-bends: two curves close together are announced as two, each with its real angle.
- Off the track, arrow and distance always lead to the nearest point of the track.
- Zooming in and out on the world overview no longer uses up the memory.
- A map that changed on the server while its download waited for free storage is loaded again instead of failing.
- "Import" and "Add map" say so when the device has no file picker.
- The ride log stays in one piece when the device's clock is wrong.
- Phones and large fonts: map names have room, "zoom" stays one word.

## 0.4.1 – 2026-12-23

- Downloads try again when the map server is busy, and a map damaged on the way is refused instead of installed.
- A GPX file imported twice at the same moment is one track.
- A place opened on the map keeps its distance along the track up to date while you ride.
- Names and descriptions with formatting in a GPX file are read completely.
- When the storage runs out while a map is unpacked, the download stays: free some space, tap Resume.
- Elevation data also north of 60° (Norway, Sweden, Finland), and its download goes on after a short failure of the server.
- The ride log says when it can't write (storage full) and goes on by itself.
- Engine data: another adapter connects at once.
- Ivan also starts on devices without a GPS receiver.
- A ride log that can't be read says so, and small downloads show their size in kB.

## 0.4.0 – 2026-12-23

- **Engine data** (new module): coolant temperature, battery voltage, intake air temperature, engine speed and the bike's own
  speed on the map, from an OBD adapter with classic Bluetooth. Every value has its switch in Display, and you can
  set a coolant temperature from which it turns red. Read only.
- Buttons such as "Map size" are no longer cut off on small screens with a large font.

## 0.3.8 – 2026-12-22

- **Ride log** no longer logs as soon as it is switched on, only after "Start" – like the ride recording.

## 0.3.7 – 2026-12-22

- **Menu:** swipe sideways between the pages; on a sub-page a swipe to the right goes back.
- **Turning the map with two fingers:** it now follows the fingers. Before, it turned only about half as far.
- **Dragging the map** always stops following your position, on every device.
- **Ride log:** switching it off also ends a running replay.
- **Show compass** (Display): a needle on the map while the compass turns it.
- **Zoom level** (Display): shown for a moment when you zoom with the keys.
- **Map displays** all sit at the edges now: the status line moved from the top center to the top left. On small screens
  and with a large system font nothing is cut off or overlaps any more.
- **Elevation** also shows on phones in portrait.
- **World overview:** zooms out to level 2 instead of 1, and your position stays in the middle.
- **Display:** "Map size" and "Text size" (before: "Label size") now say what they do.
- **About** redesigned: every project Ivan builds on, with license and links, and a part on safety and liability. The safety
  notice also shows once at the first start.
- **Documentation:** user guide, architecture and this changelog.

## 0.3.6 – 2026-12-22

- Recording says so when the storage is full and goes on once there is space.
- The map update check says when it couldn't reach the server.
- Less CPU and graphics memory for drawing the map.
- Distances to fuel and waypoints are no longer cut off on narrow screens.

## 0.3.5 – 2026-12-22

- Display page in a new order: what you change on tour comes first.

## 0.3.4 – 2026-12-21

- Optional world overview for zooming far out.
- The small overview map of the whole track is gone.

## 0.3.3 – 2026-12-21

- Map buttons at the bottom center in every view.

## 0.3.2 – 2026-12-21

- Menu in sections: Ride, Tracks, Maps & terrain, Display, Modules.
- Modules are switched with their whole row.

## 0.3.1 – 2026-12-20

- Changing map settings keeps the track you ride on.
- Implausible altitudes and positions right after the GPS start are held back.
- Calmer auto-zoom. Recordings can be reached over USB (Android 11 and newer).

## 0.3.0 – 2026-12-18

- No more "Follow" button: Ivan picks the shown track you ride on.

## 0.2.3 – 2026-12-17

- Demo ride in the ride log module, a hint when the map for a track is missing, fix for loop tracks.

## 0.2.2 – 2026-12-17

- Progress of the GPS search.

## 0.2.1 – 2026-12-16

- Split riding view with the guide beside the map.

## 0.2.0 – 2026-12-16

- New look for the map screen and the menu, welcome screen for the first start.

## 0.1.0 to 0.1.5 – 2026-12-09 to 2026-12-16

- First releases: offline maps, GPX tracks, ride recording, start with the device; fixes for damaged files and faulty GPS
  data.
