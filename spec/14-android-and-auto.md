# 14 — Android Phone/Tablet & Android Auto (`ch.pedretti.roadbooker`)

**Current release:** `v0.2.1` (`versionCode = 12`) · **SDK:** `minSdk = 26`, `compileSdk = 36`, `targetSdk = 36` · **Car API:** `minCarApiLevel = 2` (`androidx.car.app:app:1.4.0`).

---

## 1. Architecture & Components

- **`:core` (pure Kotlin, zero Android deps):**
  - `Models.kt`, `Geometry.kt`, `GpxParser.kt` (BOM-tolerant, namespace-agnostic, explicit `<!DOCTYPE`/`<!ENTITY` rejection).
  - `OverpassClient.kt`, `OsmGraph.kt` (road graph, `branch_bearings`, `maxspeed`, 24 landmark categories, elastic snapping).
  - `RoadbookAnalyzer.kt`, `RallySimEngine.kt` (replay + live-GPS stationary drift filter `< 2 km/h`, waypoints, `DZ`/`FZ` zones).
  - `RoutePlanner.kt` (Nominatim search, Valhalla / OSRM routing with intermediate waypoints, offline `DIRECT_CAP`, short-URL expansion).
  - `MapLinkParser.kt` (`geo:`, `google.navigation:`, Google Maps share/consent/place/directions, OSM, Apple Maps).
- **`:app` (Jetpack Compose + Foreground Service + Car App Library):**
  - `ui/MainActivity.kt` — Portrait cockpit, **Landscape FIM Roadbook Tower** (`BoxWithConstraints` ensuring full active-note visibility), interactive map, dialogs (`Library`, `AutoRoute`, `Settings`), edge-to-edge inset handling, `FLAG_KEEP_SCREEN_ON`, `KeyEvent` dispatch.
  - `auto/RoadbookCarAppService.kt` — `CarAppService` (`NAVIGATION`), `RoadbookCarScreen` (`NavigationTemplate` + `SurfaceCallback`), `CarHudTripBuilder` (`NavigationManager`), `CarMenuScreen`, `CarRouteSearchScreen` (`SearchTemplate`).
  - `service/RallySessionManager.kt` — central state holder (`StateFlow<RallyUiState>`), preferences (`keep_screen_on`, `wheel_controls_enabled`, `recent_destinations`, `last_route_profile`), coroutine ticker, compass `SensorEventListener`, audio cues.
  - `service/RallyLocationService.kt` — `START_STICKY` foreground service (`foregroundServiceType="location"`) streaming fused GNSS fixes.
  - `service/RallyMediaButtonController.kt` — `MediaSession` steering-wheel button capture with silent 100 ms PCM audio-focus kick and live `MediaMetadata`.
  - `canvas/TulipCanvasRenderer.kt` & `canvas/SlippyTileCache.kt` — 16:9 cockpit rendering + Web Mercator slippy tiles (`OpenTopoMap` / `OSM` / `Esri Satellite`) with LRU + disk cache.
  - `data/RoadbookRepository.kt` — private-storage library and permanent per-track OSM disk cache.

---

## 2. Intents & External Destination Import

Declared on `MainActivity` (`launchMode="singleTop"`):
- **GPX files:** `ACTION_VIEW` & `ACTION_SEND` for `.gpx` / `application/gpx+xml` / `application/xml` / `text/xml` / `application/octet-stream` / `text/plain`.
- **Navigation URIs:** `ACTION_VIEW` for `geo:` and `google.navigation:`.
- **Map URLs:** `ACTION_VIEW` for `https://` hosts `maps.app.goo.gl`, `goo.gl/maps`, `maps.google.com`, `www.google.com/maps`, `google.com/maps`.
- **Shared text/links:** `ACTION_SEND` (`text/plain`) extracts labels + URLs (or raw GPX XML if pasted).

Supported formats in `MapLinkParser`:
- `geo:lat,lon`, `geo:0,0?q=lat,lon(Label)`, `geo:0,0?q=Place+Name` (ignores `(0,0)`).
- `google.navigation:q=lat,lon` or place text.
- Short links (`maps.app.goo.gl`, `goo.gl/maps`, `g.co`) expanded via manual allowlisted redirect loop (max 8 hops) with EU `consent.google.*` `continue=` unwrapping and HTML fallback (`og:title`, `!3d!4d`, `center=`).
- `/maps/place/...` preferring exact pin `!3d<LAT>!4d<LON>` over `@<LAT>,<LON>`.
- `/maps/dir/` both API v1 (`?api=1&destination=&waypoints=`) and path-based (`!1d<LON>!2d<LAT>`), preserving intermediate waypoints.
- OpenStreetMap (`mlat`/`mlon`, `#map=`) and Apple Maps (`daddr`/`ll`/`q`).

Pending navigation links received before location permission is granted are queued (`pendingNavInput`) and executed automatically once permission is granted.

---

## 3. Auto-Routing (`RoutePlanner`)

| Profile | Label | Engine order | Notes |
| :--- | :--- | :--- | :--- |
| `ENDURO_TRAIL` | Enduro / Dirt | Valhalla (`use_trails=1, use_tracks=1, use_highways=0`) → OSRM Bike → OSRM Driving | Default |
| `BACKROADS` | Scenic Moto | Valhalla (`use_trails=0.3, use_tracks=0.3, use_highways=0`) → OSRM Driving | Avoids highways |
| `FAST_ROAD` | Fast Road | OSRM Driving → Valhalla (`auto`) | Fastest road route |
| `DIRECT_CAP` | Direct CAP | Offline great-circle interpolation | No internet, skips OSM |

The last chosen profile is persisted (`last_route_profile`) and reused by **Google Maps Share**, `geo:` intents, Android Auto `SearchTemplate`, and Android Auto voice `ACTION_NAVIGATE`.

---

## 4. Android Auto Head Unit Behavior

- **Live GPS only:** `RoadbookCarScreen.onStart` forces `DriveMode.LIVE_GPS` and starts `RallyLocationService` if permitted. There is no `SIM` mode on Android Auto.
- **Voice `ACTION_NAVIGATE`:** `Session.onCreateScreen` and `Session.onNewIntent` inspect `CarContext.ACTION_NAVIGATE` / `Intent.ACTION_VIEW`, pop back to root via `carContext.getCarService(ScreenManager::class.java)`, and invoke `RallySessionManager.importNavigationTarget(...)`.
- **`NavigationTemplate` strips:**
  - Top `ActionStrip`: `▲` scroll up · `▼` scroll down · `Map` toggle · `Menu` (`Route to Destination`, `Wheel Controls ON/OFF`, `Day/Night Theme`, up to 3 stages).
  - Bottom `MapActionStrip`: **icon-only** (`mMaxCustomTitles = 0`) — `-0,01`, `+0,01`, `SNAP`, `RST`.
- **HUD & Instrument Cluster Sync:** `CarHudTripBuilder.buildTrip(...)` maps the active tulip (`DSS`, `ASS`, taken branch angle, `symbolKey`) to `Maneuver.TYPE_*`, remaining distance, ETA, and CAP cue, pushing updates via `NavigationManager.updateTrip(...)` (throttled to tulip change or ≥1 s).
- **Safe surface insets:** `TulipCanvasRenderer` respects `SurfaceCallback.onVisibleAreaChanged` (fallback `onStableAreaChanged`).

---

## 5. Hardware Controls

- **Steering-wheel `MediaSession` controls** (toggleable in Phone Settings & AA Menu):
  - `Next` / `Prev`: active tulip `±1` in `NOTE` mode, or ODO `±0,01 km` in `ODO` mode.
  - `1× Play/Pause`: toggle `NOTE ↔ ODO` mode (with beep feedback).
  - `2× Play/Pause`: `SNAP` ODO to active tulip.
  - Hold `FF` / `RW`: ODO `±0,10 km`.
- **Bluetooth handlebar / HID remotes (`KeyEvent`):**
  - Roll UP / DOWN: `Vol +/−`, `D-Pad ↑/↓`, `F1/F2`, `W/S`, `PgUp/PgDn`, `Button Y/A`.
  - ODO `−/+`: `D-Pad ←/→`, `Prev/Next Track`, `F3/F4`, `A/D`, `−/+` (hold `±0,10`).
  - `SNAP` / `RST`: `Enter`, `D-Pad Center`, `Play/Pause`, `F5`, `C` (long-press `RST`), `R`.
  - Map: `M` / `F6` · Auto-scroll: `Space` / `F7`.

---

## 6. Localization & Release

- **5 locales** via `res/xml/locales_config.xml`: `en` (`values/`), `it` (`values-it/`), `de` (`values-de/`), `fr` (`values-fr/`), `es` (`values-es/`).
- **Build:** `./android/build.sh test|debug|release|play` using Docker image `roadbooker/android-sdk:36`.
- **Release:** Signed with upload keystore outside git (`~/.android/roadbooker-signing.env`), published to Google Play Internal Testing (`ch.pedretti.roadbooker`), `AD_ID` permission explicitly stripped (`tools:node="remove"`).
