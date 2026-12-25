# roadbooker

Library and CLI to generate **FIM rally roadbooks** from a GPX track and OSM data.

## Overview

`roadbooker` parses GPX tracks, analyzes distance/turns/grades/waypoints, and renders
A5 portrait pages (148×210 mm) with a strict FIM-style layout: distance box, symbol
diagram box, description box, marginal numbering, and a footer — one SVG per page.

## Docs

- [spec/](spec/README.md) — specifications (Overview, Requirements, Domain model, Roadbook format, Rendering, OSM pipeline, Architecture & CLI, Testing)
- [plan.md](plan.md) — implementation plan (phases 0–4)

## Install

```sh
python3 -m venv .venv
.venv/bin/pip install -e '.[dev]'
```

Optional OSM enrichment (not required for basic rendering):

```sh
.venv/bin/pip install -e '.[osm]'
```

## Quick start

```sh
# Render all pages (uses OSM Overpass when available; gracefully degrades when offline)
.venv/bin/roadbooker --gpx test/test1.gpx --out out/

# Offline / deterministic: skip OSM
.venv/bin/roadbooker --gpx test/test1.gpx --out out/ --no-osm

# Export digital roadbook JSON (with synthetic FIM waypoints & DZ/FZ speed zone)
.venv/bin/roadbooker --gpx test/test1.gpx --out out/ --no-osm --format json --auto-rally-zones

# Launch the rolling FIM rally web simulator (Android Auto style split-screen cockpit)
.venv/bin/roadbooker-sim --gpx test/test1.gpx

# Cap pages per stage, deterministic golden output
.venv/bin/roadbooker --gpx test/test1.gpx --out out/ --no-osm --pages-per-stage 1
```

The root script works too: `.venv/bin/python roadbooker.py --gpx test/test1.gpx --out out/`

## CLI

```
roadbooker --gpx FILE --out DIR [--osm | --no-osm] [--osm-provider overpass|osmapi]
           [--format svg|json] [--auto-rally-zones] [--pages-per-stage N]
           [--imagery] [--imagery-source esri] [--imagery-cache-dir DIR]
           [--ai-provider none|auto] [--debug] [--version]
```

- `--gpx` (required) — input GPX track.
- `--out` — output directory; writes `page-1.svg`, `page-2.svg`, ... (or `roadbook.json` with `--format json`).
- `--osm` / `--no-osm` — enable/disable OSM enrichment (default `--osm`; unavailable
  gracefully falls back to geometry-only with a warning).
- `--osm-provider` — `overpass` (default; extracts multi-branch junction tulips, `tracktype`, `barrier=gate`, `ford`, `maxspeed`) or `osmapi`.
- `--format` — `svg` (A5 pages, default) or `json` (digital roadbook bundle).
- `--auto-rally-zones` — synthesize FIM waypoints (`WPV`/`WPM`/`WPC`/`WPS`) and a `DZ 30`/`FZ` speed zone when GPX has none.
- `--pages-per-stage N` — cap pages per stage at `N` (default: all pages).
- `--imagery` — optional non-FIM visual aid (Esri tile source; stubbed — degrades gracefully).
- `--debug` — verbose `DEBUG` logging.
- `--version` — print version and exit.

## Web Simulator Prototype (`roadbooker-sim`)

```
roadbooker-sim [--gpx FILE] [--host 127.0.0.1] [--port 8765]
               [--osm | --no-osm] [--auto-rally-zones | --no-auto-rally-zones]
               [--no-browser] [--debug]
```

Provides an Android-Auto-ready split-screen dashboard:
- **Left pane:** rotating CAP compass rose + open-waypoint arrow, European-comma ICO tripmeter (`-0,01`/`+0,01`/`SNAP`/`RST PART`), speed & DZ radar, stage timer & penalties, optional Cheat Map (off by default).
- **Right pane:** continuously scrolling FIM tulip roadbook with auto-scroll toggle and manual handlebar controls (`▲ PREV` / `▼ NEXT`).
- Supports GPX file upload, live OSM junction toggle, GPX Replay (`1×–10×`), ODO drift simulation (`-5%..+5%`), Free Steer mode (`WASD`), Day/Night theme, and an `AA 16:9` head-unit frame toggle.

Exit codes: `0` success · `1` usage error · `2` bad input (missing/invalid GPX) ·
`3` I/O or render failure. The roadbook is rendered fully in memory before any file is
written, so no partial/corrupted SVG is ever emitted.

## Library API

```python
import roadbooker

config = roadbooker.config.RoadbookConfig(use_osm=False)
pages = roadbooker.generate_roadbook("test/test1.gpx", config)
written = roadbooker.render_roadbook_to_dir("test/test1.gpx", "out/", config)
```

`roadbooker.generate_roadbook(...)` returns a list of `RoadbookPage`;
`roadbooker.render_roadbook_to_dir(...)` writes SVG files and returns their paths.

## Android & Android Auto App (`android/`)

A self-reliant Kotlin multi-module app (`ch.pedretti.roadbooker`) generates FIM roadbooks directly on-device from any imported or shared `.gpx` file:
- `:core` — pure Kotlin GPX parser, Overpass OSM corridor & landmark enricher, FIM analyzer, and rally simulation/tripmeter engine.
- `:app` — Jetpack Compose phone/tablet UI (including landscape FIM Roadbook Tower mode, OpenTopoMap/OSM/Satellite slippy tiles with pinch-zoom/pan, Bluetooth handlebar controls, and keep-screen-on toggle) plus Android Auto `CarAppService` (`NavigationTemplate` surface).

```sh
./android/build.sh test     # run pure-Kotlin :core unit tests in Docker
./android/build.sh debug    # assemble debug APK
./android/build.sh release  # build signed release AAB + APK (requires signing env vars)
```

## Tests

```sh
.venv/bin/python -m pytest -v
```

## Notes

- Deterministic output: no wall-clock/random/absolute paths in rendered SVG.
- Optional imagery (`--imagery`) is non-FIM and currently a stub that degrades gracefully.
