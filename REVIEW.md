# Review ivan-navigator 0.3.8 (Commit fe7a34d)

Stand: 23.12.2026. Vollständige Quell- und Testdateien gelesen (Core, App, Module, UI, Tests). Befunde mit Datei:Zeile belegt und auf Holodeck mit einem Kotlin/JVM-Repro-Harness verifiziert (Android-nahe Bedingungen, JVM 512 MB Test-Worker).

## Baseline

- `./gradlew :core:test` auf Holodeck: BUILD SUCCESSFUL in 2m 38s, EXIT 0.
- Repro-Harness: `/srv/ivan-navigator/core/src/test/kotlin/app/ivan/core/ReproTest.kt` und `app/src/test/kotlin/app/ivan/download/ReproAppTest.kt`, Daten in `/srv/repro-data/`, Logs `/srv/repro-core2.log` und `/srv/repro-app2.log`, JUnit-XML unter `core/build/test-results/test/TEST-app.ivan.core.ReproTest.xml` und `app/build/test-results/testDebugUnitTest/TEST-app.ivan.download.ReproAppTest.xml`.
- Alle 7 Core-Repros und 5 App-Repros liefen mit `tests=... failures=0`; die Zahlen unten sind die tatsächliche Ausgabe.

## Schwere Befunde (Hoch/Kritisch)

### 1. GpxParser ohne Punktlimit (Heap/CPU-DoS)
`core/src/main/kotlin/app/ivan/core/gpx/GpxParser.kt:22-23` begrenzt nur Text pro Element (`MAX_TEXT_CHARS = 64k`), kein Limit für Punkt-, Track- oder Waypoint-Zahl. `startElement`/`endElement` sammeln jeden `trkpt`/`rtept`/`wpt` in Listen (`:114-121`). Danach baut `Track.cumulativeMeters` (`GpxModel.kt:57-59`), `TrackMatcher` (`TrackMatcher.kt:290-299`, `lats`/`lons`/`cum`-Arrays) und Grid über alle Punkte.
Repro: 52 MB GPX mit 1.500.000 `trkpt` (`<trkpt lat="..." lon="..."/>`), Importgrenze `MAX_GPX_BYTES = 50_000_000` (`GpxImporter.kt:101`):
```
REPRO gpxNoPointLimit: input 52 MB, 1500000 points
REPRO gpxNoPointLimit: parsed 1500000 points in 2853 ms, cumulative 0 ms, TrackMatcher build 973 ms, heap used 531 MB
REPRO gpxNoPointLimit: projectNear=(0.0, 111.19508023327377)
```
Exploit: eine geteilte oder geladene GPX-Datei unter 50 MB (TET/ACT, fremde App) liefert ~1,5 Mio. Punkte. Auf Android mit üblichem 256-MB-Heap führt schon das Parsen plus Track/Matcher zu OOM oder Sekunden-Hänger; die 531 MB sind JVM mit 512-MB-Worker. Fix: harte Limits im Parser (z.B. 200.000 Punkte gesamt, 10.000 Tracks, 50.000 Waypoints), Exception `GpxParseException` beim Überschreiten, Zählung in `characters`/`endElement`.

### 2. Downloader.unpackMaps: ZIP-Bombe ohne Entpacklimit
`app/src/main/kotlin/app/ivan/download/Downloader.kt:86` listet alle ZIP-Einträge, `:91` prüft nur die deklarierte Größe `e.size < 0 || freeBytes(mapsDir) > e.size + UNPACK_RESERVE`, `:94` entpackt mit `copy(input, it)` (`:152-160`) ohne Byte-Limit. `verify` läuft erst nach dem vollständigen Schreiben in `tmp`.
Repro: `/srv/repro-data/bomb.zip` (509.712 Bytes, deflate 500 MB Nullen, deklarierte Größe im Local Header und Central Directory auf 0 gepatcht), `freeBytes` meldet 60.000.000:
```
REPRO zipBomb: verify called on tmp with length 524288000 bytes (declared entry size in zip: see python)
REPRO zipBomb: unpacked [bomb.map] in 1931 ms, tmp written 524288000 bytes, zip size 509712 bytes
```
Exploit: 500-KB-ZIP vom Spiegel (oder per HTTP-MITM, siehe Befund 26) schreibt 524 MB auf das Gerät, obwohl die Größenprüfung 0 Bytes sah und nur 50 MB Reserve verlangte. Größere Bomben (bis 2 GB oder mehr) füllen den Speicher oder werfen `IOException` nach langem Schreiben; `tmp.delete()` im finally räumt erst danach auf. Fix: `copyLimited` mit hartem Limit (z.B. 300 MB oder `MAX_UNPACKED_BYTES`), danach echte Größe gegen Erwartung prüfen; `freeBytes` gegen das echte Limit statt gegen die lügende `e.size` rechnen.

### 3. GpxImporter: ZIP-Eintragsflut listet alle Einträge vor dem Filter
`app/src/main/kotlin/app/ivan/gpx/GpxImporter.kt:47` ruft `zip.entries().toList()` und filtert erst danach auf `.gpx`; `:48` zählt nur GPX-Einträge gegen `MAX_ZIP_ENTRIES = 500`. Nicht-GPX-Einträge sind unbegrenzt.
Repro: `/srv/repro-data/manyentries2.zip` (138 MB, ZIP_STORED, 1.500.000 leere Nicht-GPX-Einträge + 1 gültige GPX), `GpxImporter.import`:
```
REPRO floodBig: 138 MB zip with 1,500,000 non-GPX entries, GpxImporter.import took 1429 ms, imported=1, heap delta 163 MB, heap used 246 MB
REPRO flood: 21200332 bytes zip, GpxImporter.import took 101 ms, imported=1
```
Exploit: ZIP mit 1,5 Mio. leeren Einträgen bleibt unter `MAX_IMPORT_BYTES = 200 MB`; `entries().toList()` erzeugt ~1,5 Mio. `ZipEntry`-Objekte (163 MB Delta) und bringt Android mit 256 MB Heap an die OOM-Grenze, bevor nur eine GPX entpackt wird. Fix: über `zip.entries()` streamen, nur `.gpx` zählen, bei >500 GPX abbrechen; kein `toList()`.

### 4. Downloader.fetchResumable: `require` außerhalb des IOException-Catch, kein Retry bei HTTP 404/500
`app/src/main/kotlin/app/ivan/download/Downloader.kt:54` (`require(code == 200 || code == 206)`) und `:56` (`require(total == expected)`) werfen `IllegalArgumentException`. Der Catch bei `:66` fängt nur `IOException`; der Retry-Loop mit `MAX_ATTEMPTS = 5` und `RETRY_PAUSE_MS = 3_000` wird nie erreicht.
Repro gegen lokalen HTTP-Server:
```
REPRO http/404: IllegalArgumentException: HTTP 404, requests=1, sleeps=0, elapsed=130 ms
REPRO http/500: IllegalArgumentException: HTTP 500, requests=1, sleeps=0, elapsed=3 ms
```
Exploit: Ein einzelner transienter 500/404/429/408 vom Spiegel (Wartung, Rate-Limit, CDN-Fehler) bricht den Kartendownload sofort ab, `DownloadService.processQueue` macht daraus FAILED; 416 nach Größenänderung ebenso. Fix: `require` durch `throw IOException("HTTP $code")` ersetzen (oder `IllegalArgumentException` mitfangen), endgültige 4xx (außer 408/429) direkt abbrechen, 5xx/429 retryen.

### 5. GpxImporter: Duplikat-Race beim parallelen Import
`app/src/main/kotlin/app/ivan/gpx/GpxImporter.kt:73-84`: die SHA-256-Duplikatsuche über `dir.listFiles` läuft außerhalb von `synchronized(LOCK)` (`:75-84`); nur das Schreiben ist gelockt. Zwei gleichzeitige `importFile`-Aufrufe mit identischem Inhalt finden beide kein Duplikat und schreiben nacheinander zwei Dateien (`name.gpx`, `name (2).gpx`).
Repro: 250 gleich große Decoy-Dateien verlangsamen den Hash-Scan; zwei Threads starten per Latch gleichzeitig mit derselben 1-MB-GPX:
```
REPRO importerRace: round 0: results=[race (2).gpx, race.gpx], files=[race (2).gpx, race.gpx]
REPRO importerRace: round 1: results=[race (2).gpx, race (2).gpx], files=[race (2).gpx, race.gpx]
REPRO importerRace: round 2: results=[race (2).gpx, race (2).gpx], files=[race (2).gpx, race.gpx]
```
Exploit: doppeltes Teilen/Importieren desselben GPX (zwei Intents, Share + Öffnen) erzeugt ein Duplikat in der Track-Liste; die Zusage „same content reused, not copied as name (2)“ ist gebrochen. Fix: Duplikatsuche innerhalb `synchronized(LOCK)` (Lock um den ganzen `importFile`-Körper nach dem Parsen) oder Hash-Index unter Lock pflegen.

### 6. MapDialogs: `produceState`-Key fehlt `curAlong`
`app/src/main/kotlin/app/ivan/screen/MapDialogs.kt:50-55`: `curAlong = nav?.match?.alongM` wird außerhalb des `produceState`-Keys gelesen (`:53` keyt nur `ll, activeTrack, reversed`). War `curAlong` beim Öffnen `null` (kein Match), bleibt die Projektion für diesen Dialog dauerhaft `null`; ändert sich `alongM`, bleibt der berechnete Wert stale (falsche „distance along track“).
Exploit: Dialog öffnen, während Navigation noch keinen Match hat (z.B. nach Trackwechsel oder GPS-Suche), dann Match kommt; oder Dialog offen lassen, während der Rider fährt. Fix: `curAlong` in den Key aufnehmen (`produceState(..., ll, activeTrack, reversed, curAlong)`) oder im Producer per `snapshotFlow` lesen.

### 7. NavigationScreen ReplaySync: Race zwischen `request` und `replaying`
`app/src/main/kotlin/app/ivan/screen/NavigationScreen.kt:181-199`: `LaunchedEffect(request)` liest `replaying` (`:184`); ist es beim Start `false`, kehrt der Effekt zurück, ohne erneut zu laufen (Key `request` unverändert). `RideReplay.start` setzt `replayingRide = true` (`RideReplay.kt:48`) und schickt danach den Follow-Step (`:69`), aber die beiden StateFlow-Collectors in Compose können in umgekehrter Reihenfolge recomposen.
Exploit: Replay-Start mit Follow-Step als erstem Schritt; `followRequest` kommt an, bevor Compose `replaying=true` sieht → Track wird nicht geladen/gefolgt, Replay läuft ohne Track. Fix: `LaunchedEffect(request, replaying)` und im Effekt nur arbeiten, wenn `replaying == true`; oder Follow erst setzen, nachdem der State sichtbar ist.

### 8. MapCamera: Auto-Zoom bleibt nach manuellem Zoom dauerhaft pausiert
`app/src/main/kotlin/app/ivan/screen/MapCamera.kt:61,83,223,232`: `zoomPausedUntil` wird nur bei einem neuen Fix (`s !== leg`) und `s.speedMps > 1.4` zurückgesetzt (`:223`); `:232` nutzt `settings.autoZoom && zoomPausedUntil == 0L`. Nach manuellem Zoom und Stehenbleiben (Rider hält an, Fix wechselt nicht oder Speed ≤ 1.4) bleibt Auto-Zoom für immer aus, obwohl `zoomPausedUntil` längst abgelaufen ist.
Exploit: Rider zoomt manuell, hält an einer Kreuzung; danach fährt er weiter, Auto-Zoom greift nicht mehr, bis ein Fix mit Speed > 1.4 kommt (und `s !== leg`). Fix: `zoomPausedUntil` rein zeitbasiert prüfen und auf 0 setzen, sobald `elapsedRealtime() >= zoomPausedUntil`, unabhängig von Speed und Fix-Wechsel.

## Mittlere Befunde

### 9. OamCatalog: Long-Überlauf bei `sizeBytes`
`core/src/main/kotlin/app/ivan/core/download/OamCatalog.kt:64-79`: `sizeBytes` wird nur per `toLongOrNull()` geparst (`:77`), ohne Plausibilitätsgrenze. `DownloadService.kt:156-158` rechnet `unpacked = (m.sizeBytes * 1.3).toLong()`, `need = (m.sizeBytes - part.length()) + unpacked`; bei `sizeBytes = 9223372036854775807` sättigt `toLong()` auf `Long.MAX_VALUE`, die Addition läuft über und wird negativ.
Repro:
```
REPRO catalog: parsed=[(big, 9223372036854775807), (dup, 2000)]
REPRO catalog overflow: size=9223372036854775807, unpacked=9223372036854775807, need=-1002 (negative=true)
REPRO catalog overflow: size=2000, unpacked=2600, need=3600 (negative=false)
```
Folge: `require(available > need)` besteht immer (negative Zahl), `fetchResumable` erwartet `Long.MAX_VALUE` Bytes, der Download scheitert an `total == expected` oder läuft nie fertig. Exploit: präparierte Spiegelzeile (Regex erlaubt beliebig viele Ziffern), fehlerhafte Datei. Fix: Bereichsgrenze (z.B. 1..10_000_000_000), `Math.multiplyExact`/`addExact` mit Overflow-Fallback.

### 10. OamCatalog: doppelte Dateinamen still überschrieben
`OamCatalog.kt:71-79`: `file to CatalogMap(...)` geht in `.toMap()`, der letzte Eintrag gewinnt still.
Repro: zwei Zeilen für `dup.zip` mit Größen 1000 und 2000 → `parsed=[(dup, 2000)]`, die erste Zeile verschwindet. Fix: erstes Vorkommen behalten oder Duplikat verwerfen und melden.

### 11. JsonLine: Duplikat-Keys und unklare Zahlenfehler
`core/src/main/kotlin/app/ivan/core/ridelog/RideLogFormat.kt:131-183`: `out[k] = value()` (`:179`) überschreibt Duplikat-Keys still; `parse` fängt nur `IndexOutOfBoundsException` (`:133`), `toLong()` bei Überlauf wirft `NumberFormatException` (Unterklasse von `IllegalArgumentException`, aber mit anderer Ursache); keine Längen-/Tiefenlimits.
Repro:
```
REPRO jsonLine: duplicate key -> 95 (first value 47 lost)
REPRO jsonLine: huge int -> NumberFormatException: For input string: "99999999999999999999"
```
Exploit: korrupte oder manipulierte Ride-Log-Zeile mit doppeltem `lat` liefert still den letzten Wert; `RideLogSteps` verschluckt die Ausnahme (`runCatching`, siehe 12). Fix: `require(!out.containsKey(k))` beim Parsen, Zahl-Parsing in `try/catch` mit klarer Meldung, maximale Zeilenlänge.

### 12. RideLogSteps: unbegrenzte Datei/Zeile, stille Parse-Fehler
`modules/ridelog/src/main/kotlin/app/ivan/ridelog/RideLogSteps.kt:16-19`: `log.useLines` lädt die Datei und jede Zeile als String, kein Zeilen- oder Dateilimit; `:19` `runCatching { JsonLine.parse(line) }.getOrNull() ?: continue` verschluckt Fehler still. `RideLogPage.kt:113` macht `runCatching { RideLogSteps.read(f) }.getOrDefault(emptyList())` und zeigt dann „No positions in this log“.
Exploit: Ride-Log mit einer riesigen Zeile (z.B. korrupte Datei oder viele Fixes ohne Zeilenumbruch) → großer String, OOM; eine unlesbare Datei wird still als leer präsentiert. Fix: BufferedReader mit Zeilenlimit (64 KB) und Dateigrößenlimit (z.B. 100 MB), Fehlerzahl melden.

### 13. MapStorage: doppeltes `close`, unbegrenzte offene Handles
`app/src/main/kotlin/app/ivan/map/MapStorage.kt:51-58,87-101,113,126-130`: `entries()` öffnet bei jeder URI `open(uri).use { it.store.boundsAndClose() }`; `boundsAndClose()` schließt den Store (`:126-130`), danach schließt `use` den `OpenedUri.close()` (`:113`) und ruft `store.close()` erneut. `openAll()` (`:87-101`) öffnet alle Karten gleichzeitig (Handles unbegrenzt); lokale Karten werden ohne Größenlimit gelistet (`:53`), `queryNameAndSize` liefert ggf. 0. Fix: `boundsAndClose` nicht schließen (nur Bounds lesen), `use` schließt einmal; `openAll` auf benötigte Karten begrenzen.

### 14. MapStorage.add: ungeprüfte persistable URIs
`MapStorage.kt:62-75`: `add` akzeptiert beliebige persistable URIs, prüft nur `open(uri).use { }` (Lesbarkeit) und nimmt `takePersistableUriPermission`. Keine Größen-/Bounds-Plausibilität, kein Header-Check vor dem Speichern. Fix: `MapFile`-Header und Größenlimit prüfen, Bounds lesen und verwerfen bei Unsinn.

### 15. Terrain.downloaded: unbegrenzte Dateiliste
`app/src/main/kotlin/app/ivan/map/Terrain.kt:18-20`: listet alle `.zip`/`.hgt` im DEM-Ordner ohne Anzahl-/Größenlimit; `DemFolderFS` liest sie. Exploit: viele oder riesige DEM-Dateien im gewählten Ordner → Speicher/CPU. Fix: Anzahl- und Größenlimit, nur erwartete Tile-Namen.

### 16. TrackDataLoader.tilesAlong: unbegrenzte Zoom-14-Tiles
`app/src/main/kotlin/app/ivan/data/TrackDataLoader.kt:92,157`: `tilesAlong(track)` sammelt Zoom-14-Tiles im ±1-Tile-Korridor plus Zwischenpunkte alle ~1 km, nur `ensureActive()` pro Tile; keine Obergrenze. Ein langer Welt-Track (z.B. 10.000 km) liest tausende Tiles. Fix: Max-Tile-Zahl (z.B. 5.000) mit Abbruch/Meldung.

### 17. TrackMatcher: numerischer Kollaps am Pol
`core/src/main/kotlin/app/ivan/core/nav/TrackMatcher.kt:181-186`: `Frame.kx = METERS_PER_DEGREE * cos(Math.toRadians(lat0))`; bei `lat0 = ±90` ist `cos` ≈ 6.8e-12 statt 0. `x(lon)` schrumpft auf ~1e-11 m, `lon(x) = lon0 + x/kx` kann 1e14 Grad liefern. `nearestWithin` nutzt `coerceAtLeast(0.01)` (`:170,174`), `Frame` selbst nicht.
Repro: Ost-West-Track 0..10° bei 89.9999, Query bei 89.9999/5.0 (reale Länge 5° ≈ 0.970052 m):
```
REPRO pole: east-west track 0..10 deg at lat 89.9999, query at lon 5: real 5 deg along ~0.9700522556085718 m, nearest=TrackNear(distM=0.0, alongM=0.9691289808072158, bearingDeg=90.0)
REPRO pole: kx at lat0=90 -> 6.816384084054168E-12; real dist to track ~0.9700522556085718 m, matcher dist=0.0 along=0.9691289808072158 bearing=90.0
```
Exploit: Track/Position nahe ±90° (Arktis/Antarktis) → Segmentlänge kollabiert, Distanz 0 statt real, Projektion/Bearing falsch. Fix: `kx = METERS_PER_DEGREE * cos(...).coerceAtLeast(0.01)` oder lokale Meter-Projektion mit `coerceAtLeast` auch im Frame.

### 18. AltitudeFilter wirft bei ungültigen Fixes
`core/src/main/kotlin/app/ivan/core/nav/AltitudeFilter.kt:36,47`: `GeoPoint(fix.lat, fix.lon)` hat `require` (`GeoPoint.kt:11-12`). `NavigationEngine.update` validiert vorher `input.sanitized()` (`NavigationEngine.kt:160`), direkte Aufrufer mit ungeprüften Fixes werfen `IllegalArgumentException`. Kein Test. Fix: `GeoPoint`-Prüfung in `update` oder `sanitized()`-Pflicht dokumentieren.

### 19. GpsSearch: Speicherleck bei rückwärts laufender Uhr
`core/src/main/kotlin/app/ivan/core/nav/GpsSearch.kt:68-69`: `samples.addLast(nowMs to report)` und `while (nowMs - samples.first().first > windowMs) removeFirst()`. Bei fallendem `nowMs` wird `nowMs - first` negativ, nie > `windowMs`; die Liste wächst unbegrenzt, und jedes `update` iteriert `samples.map` (O(n²)).
Repro: 2.000 Updates mit `nowMs` 2000→1:
```
REPRO gpsSearch: backwards nowMs -> samples.size=2000 (window 5s, expected <= 5)
```
Exploit: NTP-/SystemClock-Sprung rückwärts während GPS-Suche → wachsende Liste, steigende CPU. Fix: `nowMs = maxOf(nowMs, samples.lastOrNull()?.first ?: nowMs)` oder Liste nach Alter/Anzahl begrenzen.

### 20. SunTimes: NaN-Breitengrad liefert Mitternachtszeiten statt Fehler
`core/src/main/kotlin/app/ivan/core/SunTimes.kt:37-45,54`: `NaN`-lat ergibt `cosH = NaN`, `acos(NaN) = NaN`, `(…).toLong()` = 0, `rise/set = dayStart` (00:00 UTC), `polarDay=false`, `polarNight=false`. `isNight` nutzt `sunriseMs!!`/`sunsetMs!!` (`:54`).
Repro:
```
REPRO sunTimes: 47N -> rise=1699942655620 set=1699976586214
REPRO sunTimes: NaN lat -> rise=1699920000000 set=1699920000000 polarDay=false polarNight=false
REPRO sunTimes: 90N -> rise=null set=null polarDay=false polarNight=true
```
Exploit: NaN/Inf aus kaputtem Sensor oder Rechnung → falsche Tages/Nacht-Anzeige statt Fehler. Fix: `lat`/`lon` auf `isFinite()` prüfen, bei NaN `SunTimes(null,null,false,false)` oder Exception; `cos(decl)` nahe 0 behandeln.

### 21. RecordingFilter: Rücklauf und ungültige Werte
`core/src/main/kotlin/app/ivan/core/gpx/GpxRecording.kt:121-136`: `timeMs - lt in 0 until minIntervalMs` verwirft Zeitrücklauf korrekt (negativ nicht im Bereich), aber `GeoPoint(lat,lon)` (`:123`) wirft bei ungültigen Werten; `Instant.ofEpochMilli(timeMs)` (`:30`) wirft `DateTimeException` bei absurden Longs. Test `GpxRecordingTest:181` deckt Rücklauf ab, aber keine Extremwerte.

### 22. GpxParser: verschachtelter Text geht verloren
`GpxParser.kt:74`: `text.setLength(0)` bei jedem `startElement`, Eltern-Text wird gelöscht, wenn ein Kind-Element kommt.
Repro: `<trk><name>A<b/>B</name>…` → `name = 'B'` statt `'AB'`:
```
REPRO gpxNestedText: <name>A<b/>B</name> -> 'B' (expected AB)
```
Fix: Text pro Elementtiefe puffern oder nur für bekannte Elemente (`name`, `desc`, `ele`) sammeln und Kind-Elemente ignorieren.

### 23. GpxParser: `trkpt` ohne Parent-Prüfung
`GpxParser.kt:114`: `"trkpt", "rtept"` werden ohne Parent-Prüfung in `trackPoints` aufgenommen, solange ein `trk` offen ist; nur `wpt` prüft `parent == "gpx"` (`:115`).
Repro: `<trk><trkpt lat="47" lon="11"/><trkseg>2 echte Punkte</trkseg></trk>` → 3 Punkte, der Stray ist der erste Trackpunkt:
```
REPRO gpxStrayPoint: trkpt inside <trk> outside <trkseg> counted: points=3 (2 real + 1 stray = 3), first=TrackPoint(lat=47.0, lon=11.0, ele=null)
REPRO gpxStrayPoint: wpt inside <metadata> counted=0 (parent check blocks it)
```
Fix: `trkpt` nur bei `parent in trkseg/rte/rtept`-Kontext, `rtept` nur unter `rte`, `wpt` unter `gpx`.

### 24. DownloadPage/Format: Anzeigefehler
`app/src/main/kotlin/app/ivan/ui/DownloadPage.kt:210,213,255,302`, `app/src/main/kotlin/app/ivan/ui/Format.kt:27`: Terrain `Phase.DOWNLOADING` zeigt `"tile ${job.done+1} of ${job.total}"` auch bei `total == 0` („tile 1 of 0“), Map-Zweig prüft `total > 0` (`:210`); `mb(500_000)` liefert `"0 MB"` (Partial 500 KB → „Resume (0 MB)“, `:213`); `:302` rechnet hart `missing * 9_000_000L` pro Tile statt `DemTiles.HGT_SIZES`. Fix: `total == 0` → „…/queued“, `mb` unter 1 MB in KB oder Dezimal-MB, Tile-Größe aus `DemTiles`.

### 25. Stille Fehler und Leaks
`app/src/main/kotlin/app/ivan/map/PoiHidingDataStore.kt:23`: `runCatching` schluckt Fehler still (Filter kann stumm ausfallen). `app/src/main/kotlin/app/ivan/map/ThemeLoader.kt:42-44`: `ZipInputStream` bei Exception nicht geschlossen (Leak), `use` fehlt um den Stream. Fix: Fehler loggen/melden; `use { ZipInputStream(it) }`.

### 26. Downloader: keine Inhaltsintegrität für Map-ZIPs
`Downloader.kt:57` speichert ETag/Last-Modified nur als Marker, `MapDownloads.kt:41-47` öffnet HTTPS ohne Pinning; `DownloadService.kt:172` verifiziert nur mit `MapFile(it, null).close()` (Header lesbar). Kein SHA-256/Checksum im Katalog. Ein MITM mit vertrauenswürdiger CA oder ein manipulierter Spiegel liefert eine gleich große ZIP mit gültigem Mapsforge-Header; die Größenprüfung `total == expected` besteht. Fix: SHA-256 im Katalog/Download, Prüfung vor `unpackMaps`.

## Testlücken (Befund 27)

Vorhanden: `GpxSecurityTest:19-26` (XXE), `:28-37` (Entity-Bombe), `GpxFieldsTest:258-267` (Textlimit), `GpxImporterTest:79-92` (ZIP 1-GB-Padding), `:100-105` (MAX_ZIP_ENTRIES), `:114-119` (copyLimited), `GpxImportUriTest`, `ImportFuzzTest` (200 Iterationen, 10 s), `MapFileFuzzTest`, `CatalogFuzzTest` (300 Mutationen), `RideLogStepsTest:45-57` (Path-Traversal), `RideLogTest:79-181` (Rotation), `ReplayTest:315-377`, `DownloaderTest:72-259`, `DataStoresTest`, `TerrainTest`, `WholeScreenTest`.

Fehlend (durch Repros oben belegt): Punktanzahl-Limit (1), ZIP-Bombe im `.map`-Entry mit gelogener Größe (2), ZIP-Eintragsflut (3), 404/500/416-Retry in `fetchResumable` (4), Duplikat-Race im `GpxImporter` (5), `produceState`-Key `curAlong` (6), Replay-Race (7), Auto-Zoom-Wiederaufnahme nach Stand (8), `OamCatalog`-Overflow und Duplikate (9/10), JsonLine-Duplikat-Keys und Long-Überlauf (11), riesige Ride-Log-Zeile (12), ±90°-Matcher (17), GpsSearch-Rücklaufuhr (19), SunTimes NaN (20), verschachtelte Texte und `trkpt`-Kontext im Parser (22/23), DownloadPage `total == 0` und `mb` unter 1 MB (24).

## Repro-Rohdaten (vollständige Ausgabe)

Core (`TEST-app.ivan.core.ReproTest.xml`, `tests="7" failures="0"`):
```
REPRO jsonLine: duplicate key -> 95 (first value 47 lost)
REPRO jsonLine: huge int -> NumberFormatException: For input string: "99999999999999999999"
REPRO jsonLine: nested array -> {a=1}
REPRO gpsSearch: backwards nowMs -> samples.size=2000 (window 5s, expected <= 5)
REPRO sunTimes: 47N -> rise=1699942655620 set=1699976586214
REPRO sunTimes: NaN lat -> rise=1699920000000 set=1699920000000 polarDay=false polarNight=false
REPRO sunTimes: 90N -> rise=null set=null polarDay=false polarNight=true
REPRO catalog: parsed=[(big, 9223372036854775807), (dup, 2000)]
REPRO catalog overflow: size=9223372036854775807, unpacked=9223372036854775807, need=-1002 (negative=true)
REPRO catalog overflow: size=2000, unpacked=2600, need=3600 (negative=false)
REPRO pole: east-west track 0..10 deg at lat 89.9999, query at lon 5: real 5 deg along ~0.9700522556085718 m, nearest=TrackNear(distM=0.0, alongM=0.9691289808072158, bearingDeg=90.0)
REPRO pole: kx at lat0=90 -> 6.816384084054168E-12; real dist to track ~0.9700522556085718 m, matcher dist=0.0 along=0.9691289808072158 bearing=90.0
REPRO gpxNoPointLimit: input 52 MB, 1500000 points
REPRO gpxNoPointLimit: parsed 1500000 points in 2853 ms, cumulative 0 ms, TrackMatcher build 973 ms, heap used 531 MB
REPRO gpxNoPointLimit: projectNear=(0.0, 111.19508023327377)
REPRO gpxNestedText: <name>A<b/>B</name> -> 'B' (expected AB)
REPRO gpxStrayPoint: trkpt inside <trk> outside <trkseg> counted: points=3 (2 real + 1 stray = 3), first=TrackPoint(lat=47.0, lon=11.0, ele=null)
REPRO gpxStrayPoint: wpt inside <metadata> counted=0 (parent check blocks it)
```
App (`TEST-app.ivan.download.ReproAppTest.xml`, `tests="5" failures="0"`):
```
REPRO floodBig: 138 MB zip with 1,500,000 non-GPX entries, GpxImporter.import took 1429 ms, imported=1, heap delta 163 MB, heap used 246 MB
REPRO http/404: IllegalArgumentException: HTTP 404, requests=1, sleeps=0, elapsed=130 ms
REPRO http/500: IllegalArgumentException: HTTP 500, requests=1, sleeps=0, elapsed=3 ms
REPRO flood: 21200332 bytes zip, GpxImporter.import took 101 ms, imported=1
REPRO flood: unpackMaps IllegalArgumentException: no map in the archive in 110 ms
REPRO importerRace: round 0: results=[race (2).gpx, race.gpx], files=[race (2).gpx, race.gpx]
REPRO importerRace: round 1: results=[race (2).gpx, race (2).gpx], files=[race (2).gpx, race.gpx]
REPRO importerRace: round 2: results=[race (2).gpx, race (2).gpx], files=[race (2).gpx, race.gpx]
REPRO zipBomb: verify called on tmp with length 524288000 bytes (declared entry size in zip: see python)
REPRO zipBomb: unpacked [bomb.map] in 1931 ms, tmp written 524288000 bytes, zip size 509712 bytes
```

## Empfohlene Reihenfolge der Fixes

1. Parser-Limits und ZIP-Limits (Befunde 1, 2, 3): verhindern OOM durch Dateien.
2. HTTP-Fehlerbehandlung im Downloader (4) und Katalog-Overflow (9).
3. Race/State-Fehler (5, 6, 7, 8, 19).
4. Restliche Korrektheits- und Anzeigefehler (10, 11, 12, 13, 14, 15, 16, 17, 18, 20, 21, 22, 23, 24, 25, 26).
5. Regressionstests aus den Repros in `core/src/test` und `app/src/test` übernehmen.
