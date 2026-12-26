# 12 — Technical decisions

High-level technical choices for Roadbooker, with rationale and rejected alternatives.

## Dual runtime: Python + pure-Kotlin `:core`

- **Python 3.11+** powers A5 SVG printing, digital JSON export, and the local browser simulator (`roadbooker-sim`).
- **Pure-Kotlin `:core`** mirrors the same FIM pipeline for the Android Phone/Tablet and Android Auto app (`ch.pedretti.roadbooker`), so mobile users need zero backend server, zero account, and zero cloud dependency.
- **Rejected:** Requiring a companion Python server for mobile/Android Auto (breaks offline trail riding and Play Store simplicity).

## Python dependencies

| Dependency | Status | Role | Reason |
|---|---|---|---|
| `gpxpy >= 1.6` | installed (runtime) | GPX parsing | Idiomatic, handles namespaces & malformed XML |
| `osmapi` | optional extra (`[osm]`) | Legacy OSM backend | Kept opt-in; Overpass API is default |
| `pytest`, `ruff` | installed (`[dev]`) | Testing / lint | De-facto standard for Python |
| `pymupdf` | dev-only | Spec PDF inspection | Not used at runtime |

## Android & Android Auto stack

- **Kotlin 2.0 + Jetpack Compose + Material 3**, `minSdk = 26`, `compileSdk = 36`, `targetSdk = 36`, `buildToolsVersion = "36.0.0"`.
- **Reproducible Docker builds:** `roadbooker/android-sdk:36` (`android/Dockerfile.builder`, `android/build.sh`) avoids local Android Studio drift.
- **`androidx.car.app:app:1.4.0`** (`NAVIGATION` category, `minCarApiLevel = 2`) with `NavigationTemplate` surface rendering (`TulipCanvasRenderer`).
- **Icon-only `MapActionStrip`:** `ACTIONS_CONSTRAINTS_MAP` enforces `mMaxCustomTitles = 0`; using vector drawables (`res/drawable/ic_car_*.xml`) prevents launch crashes on real head units and is locked in by `CarTemplateValidationTest`.
- **Live-GPS-only on Android Auto:** `SIM` mode is intentionally removed on head units so driving displays stay clean and always start `RallyLocationService` (`START_STICKY`).
- **Windshield HUD / cluster sync via `NavigationManager`:** Many vehicles hide active media info in the HUD/cluster, so `CarHudTripBuilder` pushes live `Trip`/`Maneuver`/`TravelEstimate` updates through `NavigationManager.updateTrip(...)`.
- **Steering-wheel `MediaSession` controls:** `RallyMediaButtonController` captures `Next`/`Prev`/`Play`/`FF`/`RW` steering-wheel buttons (using a brief silent PCM focus kick) so riders adjust notes or ODO without touching the screen.

## Geometry & roadbook readability

- **Haversine + forward azimuth bearing + iterative Ramer-Douglas-Peucker.** Accurate to ~1 m/point with minimal CPU overhead.
- **High-sunlight single-border overhaul:** Deep blue (`#003EB3`), dark muted text (`#222222`), bright yellow active highlight (`#FFF05A`), enlarged CAP/ODO typography, single-border grids, and suppressed gentle non-junction bends (`simple_turn_threshold_deg = 75°`).
- **Elastic road snapping (`osm_snap_radius_m = 120 m`):** prevents GPS jitter from falsely flagging `OFF_TRACK`.

## OSM enrichment

- **Overpass API (default)** fetches road-graph connectivity (`branch_bearings`), `maxspeed`, and 24 landmark categories in one corridor query; Android caches responses permanently on disk per track.
- **`osmapi` kept optional** (`--osm-provider osmapi`) for compatibility with small bounding boxes.
- **Graceful offline fallback:** on any network/API error, render geometry-only (`osm_available = False`) without crashing.

## On-device Auto-Routing & external link import

- **Auto-Routing (`RoutePlanner.kt`):** Nominatim geocoding + **Valhalla** (`valhalla1.openstreetmap.de`, motorcycle costing tuned for trails/tracks vs backroads vs auto) + **OSRM** fallbacks (`routing.openstreetmap.de` bike, `router.project-osrm.org` driving) + offline **`DIRECT_CAP`** bearing interpolation. Supports intermediate waypoints and persists the user's last selected `RouteProfile`.
- **Navigation link import (`MapLinkParser.kt`):** Pure-Kotlin parser supporting `geo:`, `google.navigation:`, Google Maps share links (`maps.app.goo.gl`, `goo.gl/maps`, `g.co`), EU `consent.google.*` unwrapping, `!3d/!4d` pin priority over `@` viewport, multi-stop `/maps/dir/` routes (`!1d=lon, !2d=lat` and API v1 `waypoints=`), OpenStreetMap, and Apple Maps, plus Android Auto voice `CarContext.ACTION_NAVIGATE`.
- **Security:** Short-URL expansion disables automatic redirects (`instanceFollowRedirects = false`), follows at most 8 hops, and checks `MapLinkParser.isAllowedRedirectHost(host)`.
- **Rejected:** Scraping Google Maps persistent notifications via `NotificationListenerService` (provides only the immediate next turn, no future tulips, and cannot run alongside Android Auto navigation).

## Rendering & GPX safety

- **Stdlib-only SVG emission** in Python (deterministic A5 `148 × 210 mm`, no native cairo/matplotlib deps).
- **Android GPX parser safety:** Expat does not support `disallow-doctype-decl`, so `GpxParser.kt` performs explicit `<!DOCTYPE`/`<!ENTITY` rejection, installs a no-op `EntityResolver`, strips UTF-8 BOM, and queries namespace-agnostic elements (`getElementsByTagNameNS("*", ...)`).

## Multi-language localization

- **5 Android/AA UI locales (`en`, `it`, `de`, `fr`, `es`)** declared via `android:localeConfig="@xml/locales_config"`.
- **Roadbook notation & printable A5 SVGs remain English-only** per normative FIM/FIA regulations (`spec/04`, `spec/13`).

## Packaging & distribution

- Python: PEP 621 `pyproject.toml`, flat `roadbooker/` package, `roadbooker` + `roadbooker-sim` console scripts.
- Android: Google Play Internal Testing (`ch.pedretti.roadbooker`, upload keystore outside git, automated upload via `play_release.py` and `android/build.sh play`).
- License: GNU GPL v3.0.
