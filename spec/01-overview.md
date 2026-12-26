# 01 — Overview

## Purpose

Roadbooker generates FIM Cross-Country Rally roadbooks (2015 / 2020 regulations + ASO/FIA 2022 guide) from GPX tracks, OpenStreetMap (OSM) data, and on-device routed destinations. It serves three surfaces from the same domain model:

1. **Printable A5 SVGs & Digital JSON (`roadbooker`)** — deterministic English-only A5 pages (`148 × 210 mm`) and structured JSON bundles.
2. **Live Web Simulator (`roadbooker-sim`)** — side-by-side browser evaluator pairing the scrolling FIM roadbook with real OSM terrain/map tiles, ODO drift simulation, and an Android Auto `16:9` preview frame.
3. **Self-Reliant Android & Android Auto App (`ch.pedretti.roadbooker`, v0.2.1)** — pure-Kotlin `:core` engine + Jetpack Compose phone/tablet cockpit (Landscape FIM Roadbook Tower & multi-layer trail map) + native Android Auto `CarAppService` (`NavigationTemplate` + HUD/cluster sync).

## Scope

- Parse GPX tracks, segments, points, waypoints, and routes (XML-safe, multi-stage, BOM-tolerant).
- Resolve external navigation destinations directly on-device via Google Maps Share (`maps.app.goo.gl`, EU consent redirects, `/maps/place/`, multi-stop `/maps/dir/`), `geo:` / `google.navigation:` URIs, OpenStreetMap/Apple Maps URLs, and Android Auto voice `ACTION_NAVIGATE`.
- Auto-route from live GPS using Valhalla (`Enduro / Dirt`, `Scenic Moto`, `Fast Road`), OSRM fallbacks, Nominatim geocoding, and offline `Direct CAP`.
- Enrich tracks with OpenStreetMap (Overpass API default; optional `osmapi`): road graph, multi-branch junction tulips, elastic road snapping, speed limits, and 24 landmark categories, cached permanently on disk for offline riding.
- Compute cumulative/relative distances, heading deltas, elevation grades, `DZ`/`FZ` speed zones, and FIM waypoints (`WPV`/`WPE`/`WPM`/`WPS`/`WPC`/`WPN`).
- Render high-sunlight, single-border A5 SVGs, digital JSON, live web views, and native Android/Android Auto surfaces with Bluetooth handlebar and steering-wheel `MediaSession` controls.

## Non-goals

- No proprietary cloud backend, account login, subscription, or analytics/ad tracking.
- No scraping of active Google Maps turn-by-turn notifications via `NotificationListenerService` (Android Auto cannot run two navigation apps concurrently, and notifications lack future tulips/geometry).
- No non-FIM rally series layouts.
- No track editor (GPX / routed geometry is input; roadbooks are derived documents).

## Inputs

- `test/test1.gpx` (sample fixture: 551 `<trkpt>` points, ~5,000 XML lines, 0 `<wpt>`, 0.96 km).
- User-imported `.gpx` files (CLI, web UI, Android file picker, or *Open With / Share*).
- Shared destinations (`maps.app.goo.gl`, `google.com/maps/...`, `geo:`, `google.navigation:`, `CarContext.ACTION_NAVIGATE`).
- OSM via **Overpass API** (default, cached offline) or optional `osmapi`.
- FIM spec reference PDF (`FIM Cross Country Rally Regs - 2015 - roadbook specifications.pdf`, optional local file).

## Outputs

- `./out/*.svg` — one deterministic A5 SVG per roadbook page (`roadbooker --format svg`).
- `./out/*.json` — digital roadbook bundle (`roadbooker --format json`).
- Interactive browser simulator (`roadbooker-sim`).
- Live Android Phone/Tablet & Android Auto cockpit (`ch.pedretti.roadbooker`).
