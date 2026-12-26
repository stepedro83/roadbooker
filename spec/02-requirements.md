# 02 — Requirements

## Functional

- **FR-0 (normative, FIM 2020 + ASO 2022 — spec/13).** Render a high-sunlight color-on-white A5 roadbook in English: one header line + ≤5 instruction rows per page; single-border grid without redundant double borders; track line deep blue (`#003EB3`, solid on-road, broken off-track); blue distances; yellow sand; blue water; red important info/dangers (`!!!` red-framed around all three boxes + `WPS`); orange speed zones (`DZ` orange / `FZ` green); pink CPs; waypoints `M`/`C`/`S`/`N`/`V`/`E` in circles with color codes; English text only on roadbook notes/prints; pages numbered.
- **FR-1.** Parse GPX 1.0/1.1 files: `trk`/`trkseg` points (lat, lon, elevation, speed, course, time), `wpt` waypoints, `rte` routes. Tolerate UTF-8 BOM and missing XML namespaces; reject unsafe `<!DOCTYPE`/`<!ENTITY` declarations.
- **FR-2.** Report per-point and per-segment derived metrics: cumulative distance, relative distance, heading changes, elevation deltas.
- **FR-3.** Classify road segments (straight, curve left/right, hairpin, multi-branch junction, steep descent/climb, surface/hazard/landmark notes) from geometry + OSM tags, suppressing gentle non-junction bends (`simple_turn_threshold_deg`).
- **FR-4.** Emit a roadbook page sequence per input stage: header (page number, stage name, distance, `SS`), body rows (distance block, arrow/tulip diagram, description cell), footer with cumulative counter.
- **FR-5.** Support the FIM symbol set (spec/10) for curves, multi-branch junctions, hazards, surfaces, terrain landmarks, notes, and special events (`DSS`, `ASS`, `CP`, `DZ`, `FZ`).
- **FR-6.** CLI entrypoints:
  - `roadbooker`: `--gpx`, `--out`, `--osm`/`--no-osm`, `--osm-provider overpass|osmapi`, `--format svg|json`, `--auto-rally-zones`, `--pages-per-stage`, `--imagery`, `--imagery-source`, `--imagery-cache-dir`, `--ai-provider`, `--debug`, `--version`.
  - `roadbooker-sim`: `--gpx`, `--host`, `--port`, `--osm`/`--no-osm`, `--auto-rally-zones`/`--no-auto-rally-zones`, `--no-browser`, `--debug`.
- **FR-7.** Emit accurate numeric formatting: European decimal comma (e.g. `647,90`), distances in km.
- **FR-8 (OSM road graph & landmarks).** Enrich stages via Overpass API (default; `osmapi` optional) with multi-branch junction bearings for accurate tulips, `maxspeed` limits, 24 landmark categories (buildings, forests, trees, water/fords, bridges, gates, barriers, railways, powerlines, peaks, villages, etc.), and elastic road snapping (`osm_snap_radius_m = 120 m`, `osm_junction_radius_m = 50 m`).
- **FR-9 (Digital JSON & Web Simulator).** Export structured digital roadbook bundles (`roadbooker/digital.py`) and run a side-by-side live web simulator (`roadbooker-sim`) with real OSM map tiles, replay speed (`1×–10×`), ODO drift (`-5%..+5%`), Free Steer (`WASD`), Day/Night theme, and an `AA 16:9` head-unit preview.
- **FR-10 (Self-reliant Android Phone/Tablet app).** Provide a Jetpack Compose app (`ch.pedretti.roadbooker`) with Landscape FIM Roadbook Tower mode (enlarged CAP/ODO, full active-note visibility), interactive OpenTopoMap/OSM/Satellite slippy map (LRU + disk cache, pinch-zoom, pan, rider-follow, fit stage), persistent Keep Screen On (`FLAG_KEEP_SCREEN_ON`), direct `.gpx` open/share, and permanent per-track offline OSM caching with GPX-only fallback.
- **FR-11 (Android Auto cockpit & HUD sync).** Provide a native `CarAppService` (`NAVIGATION` category, `minCarApiLevel = 2`) rendering on `NavigationTemplate` with icon-only `MapActionStrip` (`-0,01`, `+0,01`, `SNAP`, `RST`), `ActionStrip` (`▲`, `▼`, `Map`, `Menu`), Live GPS only (no `SIM` mode on head unit), `SearchTemplate` auto-routing, and `NavigationManager.updateTrip(...)` turn-by-turn sync for windshield HUDs and digital instrument clusters.
- **FR-12 (On-device Auto-Routing).** Search destinations via Nominatim (or raw `lat, lon`) and compute routes from current GPS using Valhalla (`ENDURO_TRAIL`, `BACKROADS`, `FAST_ROAD`) with OSRM fallbacks and offline `DIRECT_CAP`, supporting intermediate waypoints and persisting the last chosen profile (`lastRouteProfile`).
- **FR-13 (External navigation import).** Accept shared Google Maps links (including `maps.app.goo.gl`, `goo.gl/maps`, `g.co`, EU `consent.google.*` redirects, exact `!3d/!4d` pins, and multi-stop `/maps/dir/` routes), `geo:` and `google.navigation:` URIs, OpenStreetMap/Apple Maps URLs, and Android Auto voice intents (`CarContext.ACTION_NAVIGATE`).
- **FR-14 (Hardware controls).** Support Bluetooth handlebar remotes (`KeyEvent` for roll up/down, ODO `±0,01`/`±0,10`, `SNAP`/`RST`, Map, Auto-scroll, consuming both `DOWN`/`UP`) and car steering-wheel `MediaSession` controls (`Next`/`Prev` for notes or ODO, `1× Play` toggle `NOTE ↔ ODO`, `2× Play` `SNAP`, hold `FF`/`RW` `±0,10`).
- **FR-15 (Localization).** Localize Android & Android Auto UI strings in 5 languages (`en`, `it`, `de`, `fr`, `es` via `locales_config.xml`), while keeping FIM roadbook notation/tokens and printable A5 SVGs in English.

## Non-functional

- **NFR-1 (Deterministic).** Same input → identical output (no random ordering, stable sort by `cum_km`, no wall-clock timestamps in SVGs).
- **NFR-2 (Testable).** Unit tests for geometry, parsing, OSM graph, analysis, layout, rendering, routing, link parsing, simulator engine, and Android Auto templates; golden-file SVG checks.
- **NFR-3 (Performance).** A 5,000-point track renders in seconds; Android slippy tiles use LRU + disk caching for smooth panning.
- **NFR-4 (Memory).** Hold the parsed track and OSM extract in memory; cache compiled stages and OSM responses on disk.
- **NFR-5 (Dual-runtime portability).** Pure Python 3.11+ engine (core runtime dep `gpxpy`; optional `osmapi`) paired with a pure-Kotlin `:core` module and Android API 26–36 app built reproducibly via Docker (`roadbooker/android-sdk:36`).
- **NFR-6 (Error handling & graceful degradation).** Clear, actionable errors for missing files, invalid GPX, unreachable OSM, or failed routing; offline fallback to GPX-only rendering.
- **NFR-7 (Privacy & security).** Zero ads, zero tracking, zero developer backend servers. Reject XML `<!DOCTYPE`/`<!ENTITY`; allowlist hosts when expanding shortened map URLs.

## Out of scope

- Live timing feeds from external rally organizers.
- Non-FIM rally series layouts.
- Background scraping of active Google Maps notifications (`NotificationListenerService`).
