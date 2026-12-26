<div align="center">

<img src="android/play-store/feature-graphic-1024x500.png" alt="Roadbooker FIM — Self-Reliant GPX to Tulip Roadbook for Android & Android Auto" width="100%" />

# Roadbooker FIM

**Turn any GPX track into a live FIM rally roadbook, ICO tripmeter, and Android Auto cockpit — 100% on-device.**

[![Android Auto](https://img.shields.io/badge/Android%20Auto-NavigationTemplate-0055cc?logo=androidauto&logoColor=white)](#android-auto--rally-cockpit-on-your-head-unit)
[![Android API 36](https://img.shields.io/badge/Android-API%2026--36-2e7d32?logo=android&logoColor=white)](#build-android--android-auto-app)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0%20%7C%20Compose-7f52ff?logo=kotlin&logoColor=white)](#how-it-works)
[![Python](https://img.shields.io/badge/Python-3.11%2B-3776ab?logo=python&logoColor=white)](#python-engine-web-simulator--a5-pdfsvg)
[![License: GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-f57c00)](LICENSE)

*No subscription. No cloud server. No ads. Load a `.gpx`, fetch real OpenStreetMap junctions & landmarks once, cache offline, and ride.*

</div>

---

## Android Auto — Rally Cockpit on Your Head Unit

Roadbooker ships as a native **`CarAppService`** (`NAVIGATION` category, `minCarApiLevel = 2`) rendering directly onto the Android Auto **`NavigationTemplate`** surface:

<p align="center">
  <img src="docs/images/android-auto-cockpit.svg" alt="Roadbooker FIM Android Auto 16:9 cockpit mockup" width="100%" />
</p>

- **Rolling 3-row FIM roadbook** on the right with marginal badges, blue total-km bands, short-distance green highlights & `↓` arrows, real multi-branch junction tulips, danger `!!!` frames, and directional landmark pictograms.
- **Rally instrument cluster** on the left with `CAP` compass heading, blue **ICO ODO**, partial distance, live speed & elevation, active **`DZ`** speed-limit radar sign, and green **`WP OPEN`** repeater pill (distance + bearing to waypoint).
- **Glove-friendly Android Auto strips:**
  - Top `ActionStrip`: `▲` / `▼` manual tulip scroll · `Map` (toggles live OpenTopoMap/OSM/Satellite tiles right inside the cockpit) · `Menu` (Live GPS / Replay Sim, Play/Pause, Day/Night theme, Stage switcher).
  - Bottom `MapActionStrip`: `-0,01` · `+0,01` · `SNAP` · `RST` ICO tripmeter calibration.
- **Native Play Store trust:** Distributed as `ch.pedretti.roadbooker` via Google Play Internal Testing so Android Auto recognizes and displays it cleanly without Developer Mode or *Unknown Sources*.
- **HUD & instrument cluster sync:** Pushes live turn-by-turn `Trip` / `Maneuver` updates through Android Auto's `NavigationManager` so windshield HUDs and digital clusters show the active tulip maneuver, CAP, and remaining distance.
- **Auto-Routing & Live GPS only:** Android Auto runs purely on live GNSS (no SIM clutter) with **`Route to Destination`** (`SearchTemplate` + Valhalla Enduro/Trail routing) and optional **Steering-Wheel Media Controls** (`Next/Prev` for notes or ODO, `1× Play` to toggle `NOTE ↔ ODO`, `2× Play` to `SNAP`).
- **Multi-language:** Full UI localization in **English, Italiano, Deutsch, Français, and Español** (`locales_config.xml`).

---

## Phone & Tablet — FIM Roadbook Tower & Trail Map

Mount your phone or tablet in landscape and Roadbooker switches to a **full-width FIM Roadbook Tower** — just like a physical rally scroll tower — with instant access to an interactive multi-layer trail map:

<p align="center">
  <img src="docs/images/phone-tower-and-map.svg" alt="Landscape FIM Roadbook Tower and Interactive OpenTopoMap Trail Map" width="100%" />
</p>

- **Landscape FIM Tower mode:** `148 dp` high-contrast tulip rows filling the screen, compact header telemetry (`CAP`, blue `ODO`, `PART`, `km/h`, `DZ`, `WP OPEN`), and a slim bottom control strip.
- **OpenTopoMap / OSM / Satellite trail map:** Smooth Web Mercator slippy tiles with persistent disk caching, 2-finger pinch-to-zoom, pan/scroll, rider-follow (`◎`), stage fit (`Fit`), night-mode dimming, and surface-coded GPX track (`ROAD` blue, `TRACK` orange, `OFF-TRACK` dashed purple).
- **Direct `.gpx` open & share:** Tap a `.gpx` in Files, Gmail, WhatsApp, Telegram, or Drive — or use **Share → Roadbooker FIM**.
- **Keep screen always on:** Persistent `FLAG_KEEP_SCREEN_ON` toggle in **⚙ Settings** (enabled by default).
- **Self-reliant offline cache:** Overpass OSM roads, intersections, speed limits, and terrain landmarks are cached permanently per track, with instant GPX-only fallback when offline.

### Bluetooth Handlebar Controls

Compatible with rally/moto remotes (DMD, BarButtons, Carpe Iter, F2R, HID keyboards, gamepads, and media buttons). Open **⚙ Settings** for a live **`Last key:`** tester.

| Action | Supported Keys |
| :--- | :--- |
| **Roll UP** (previous tulip) | `Vol +`, `D-Pad ↑`, `F1`, `W`, `PgUp`, `Button Y` |
| **Roll DOWN** (next tulip) | `Vol −`, `D-Pad ↓`, `F2`, `S`, `PgDn`, `Button A` |
| **ODO −0,01** *(hold: −0,10)* | `D-Pad ←`, `Prev Track`, `F3`, `A`, `−` |
| **ODO +0,01** *(hold: +0,10)* | `D-Pad →`, `Next Track`, `F4`, `D`, `+` / `=` |
| **SNAP ODO** *(long-press: RST)* | `Enter`, `D-Pad Center`, `Play/Pause`, `F5`, `C` |
| **RST Partial** | `R` *(or long-press SNAP)* |
| **Toggle Map** | `M`, `F6` |
| **Toggle Auto-scroll** | `Space`, `F7` |

*(Both `ACTION_DOWN` and `ACTION_UP` are consumed on mapped keys so Android's volume overlay does not block the roadbook.)*

---

## How It Works

```mermaid
flowchart LR
    GPX["GPX Track / Waypoints"] --> PARSE["GPX Parser<br/>(XML-safe, multi-stage)"]
    PARSE --> OSM["Overpass OSM Corridor<br/>(surface, junctions, speed, 24 landmarks)"]
    OSM --> CACHE[("Offline Disk Cache<br/>(GPX-only fallback)")]
    CACHE --> ANALYZE["Elastic Road Snapping &<br/>FIM Tulip Analyzer"]
    ANALYZE --> AA["Android Auto<br/>NavigationTemplate"]
    ANALYZE --> PHONE["Phone / Tablet<br/>FIM Tower + Topo Map"]
    ANALYZE --> WEB["Web Simulator<br/>(roadbooker-sim)"]
    ANALYZE --> SVG["Printable A5 SVGs<br/>(148×210 mm)"]
```

- **Pure Kotlin `:core`** powers Android & Android Auto independently of any server.
- **Python `roadbooker`** mirrors the same FIM pipeline for batch A5 SVG generation, JSON export, and the live browser evaluator.

---

## Build Android & Android Auto App

No local Android Studio or SDK required — [`android/build.sh`](android/build.sh) builds inside Docker (`roadbooker/android-sdk:36`, API 36):

```sh
./android/build.sh test     # Run pure-Kotlin :core unit tests
./android/build.sh debug    # Assemble debug APK
./android/build.sh release  # Build signed release AAB + APK (requires signing env vars)
```

For Google Play release setup (upload keystore, Play App Signing, Data Safety, and Android Auto checklist), see [`android/play-store/PLAY_RELEASE_CHECKLIST.md`](android/play-store/PLAY_RELEASE_CHECKLIST.md) and [`android/play-store/privacy-policy.md`](android/play-store/privacy-policy.md).

---

## Python Engine, Web Simulator & A5 SVG

### Install

```sh
python3 -m venv .venv
.venv/bin/pip install -e '.[dev]'
```

Optional OSM `osmapi` backend:

```sh
.venv/bin/pip install -e '.[osm]'
```

### Quick Start

```sh
# Render printable A5 portrait SVG pages (Overpass OSM enabled, offline fallback)
.venv/bin/roadbooker --gpx test/test1.gpx --out out/

# Offline / deterministic render
.venv/bin/roadbooker --gpx test/test1.gpx --out out/ --no-osm

# Export digital roadbook JSON (with synthetic FIM waypoints & DZ/FZ speed zone)
.venv/bin/roadbooker --gpx test/test1.gpx --out out/ --no-osm --format json --auto-rally-zones

# Launch the side-by-side live web simulator (real OSM terrain/map evaluator)
.venv/bin/roadbooker-sim --gpx test/test1.gpx
```

<details>
<summary><b>Preview generated A5 printable roadbook page (<code>test/golden/page-1.svg</code>)</b></summary>

<p align="center">
  <img src="test/golden/page-1.svg" alt="Generated A5 FIM rally roadbook SVG page" width="420" />
</p>

</details>

### CLI Reference

```text
roadbooker --gpx FILE --out DIR [--osm | --no-osm] [--osm-provider overpass|osmapi]
           [--format svg|json] [--auto-rally-zones] [--pages-per-stage N]
           [--imagery] [--imagery-source esri] [--imagery-cache-dir DIR]
           [--ai-provider none|auto] [--debug] [--version]

roadbooker-sim [--gpx FILE] [--host 127.0.0.1] [--port 8765]
               [--osm | --no-osm] [--auto-rally-zones | --no-auto-rally-zones]
               [--no-browser] [--debug]
```

- **Library API:** `roadbooker.generate_roadbook(gpx_path, config)` and `roadbooker.render_roadbook_to_dir(gpx_path, out_dir, config)`.
- **Web simulator:** Side-by-side scrolling FIM roadbook + real map evaluator with replay (`1×–10×`), ODO drift simulation (`-5%..+5%`), Free Steer (`WASD`), Day/Night theme, and an `AA 16:9` head-unit preview frame.

---

## Tests & Quality

```sh
.venv/bin/python -m pytest -q          # Python test suite (102 tests)
.venv/bin/ruff check roadbooker tests  # Linter
node --test tests/test_sim_engine.mjs  # Web sim engine tests (6 tests)
./android/build.sh test                # Pure-Kotlin :core unit tests
```

## Documentation & License

- [`spec/`](spec/README.md) — FIM roadbook format, rendering, symbol catalog, notation, and OSM pipeline specifications
- [`plan.md`](plan.md) — implementation roadmap
- **Privacy:** Zero ads, zero tracking, zero developer servers. See [`android/play-store/privacy-policy.md`](android/play-store/privacy-policy.md).
- **License:** [GNU General Public License v3.0](LICENSE)
